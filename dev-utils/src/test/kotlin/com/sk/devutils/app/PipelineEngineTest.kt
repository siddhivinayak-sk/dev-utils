package com.sk.devutils.app

import com.sk.devutils.persist.PipelineStep
import com.sk.devutils.ui.error.FailureKind
import com.sk.devutils.util.UtilityRegistry
import com.sk.devutils.util.inspect.CertificateDecoderTool
import com.sk.devutils.util.spi.InputKind
import com.sk.devutils.util.spi.SyntaxStyle
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityCategory
import com.sk.devutils.util.spi.UtilityDescriptor
import com.sk.devutils.util.spi.UtilityFinding
import com.sk.devutils.util.spi.UtilityOption
import com.sk.devutils.util.spi.UtilityRequest
import com.sk.devutils.util.spi.UtilityResult
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PipelineEngineTest {

    private class StepUtility(
        id: String,
        name: String,
        options: List<UtilityOption> = emptyList(),
        private val action: (UtilityRequest) -> ByteArray
    ) : Utility {
        val runs = AtomicInteger()
        override val descriptor = UtilityDescriptor(
            id = id,
            displayName = name,
            category = UtilityCategory.CONVERSION,
            summary = "pipeline test $name",
            inputKind = InputKind.TEXT,
            options = options,
            syntaxStyle = SyntaxStyle.NONE,
            isSecurityTool = false
        )
        override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
        override fun run(request: UtilityRequest): UtilityResult {
            runs.incrementAndGet()
            return UtilityResult(action(request), SyntaxStyle.NONE, emptyMap(), emptyList(), null)
        }
        override fun supportsStreaming(): Boolean = false
    }

    private class RecordingListener : PipelineListener {
        val events: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun stepStarted(index: Int, total: Int, descriptor: UtilityDescriptor) {
            events += "start:$index/$total:${descriptor.id}"
        }
        override fun stepFinished(result: PipelineStepResult) {
            events += "done:${result.index}:${result.utilityId}"
        }
    }

    private val upper = StepUtility("upper", "Upper Case") { String(it.input, it.charset).uppercase().toByteArray(it.charset) }
    private val reverse = StepUtility("reverse", "Reverse") { it.input.reversedArray() }
    private val binary = StepUtility("binary", "Binary Emitter") { BINARY_BYTES.copyOf() }
    private val echo = StepUtility("echo", "Echo") { it.input }
    private val suffix = StepUtility(
        "suffix",
        "Suffix",
        listOf(UtilityOption.Choice("mark", "Mark", listOf("!", "?"), "!"))
    ) { it.input + it.options.getValue("mark").toByteArray(it.charset) }
    private val broken = StepUtility("broken", "Broken Step") { throw IllegalArgumentException("bad data") }

    private fun step(utility: Utility, options: Map<String, String> = emptyMap()) =
        PipelineStep(utility.descriptor.id, options)

    private fun withEngine(vararg utilities: Utility, block: (PipelineEngine) -> Unit) {
        UtilityExecutor(workerCount = 1).use { executor ->
            block(PipelineEngine(UtilityRegistry(utilities.toList()), executor))
        }
    }

    @Test
    fun `steps run in order passing each output to the next`() = withEngine(upper, reverse, suffix) { engine ->
        val listener = RecordingListener()
        val outcome = engine.run(
            listOf(step(upper), step(reverse), step(suffix, mapOf("mark" to "?"))),
            "abc".toByteArray(),
            listener = listener
        )
        val completed = assertIs<PipelineOutcome.Completed>(outcome)
        assertEquals("CBA?", String(completed.output))
        assertEquals(listOf("upper", "reverse", "suffix"), completed.steps.map { it.utilityId })
        assertEquals("CBA", String(completed.steps[1].result.output))
        assertEquals(
            listOf(
                "start:0/3:upper", "done:0:upper",
                "start:1/3:reverse", "done:1:reverse",
                "start:2/3:suffix", "done:2:suffix"
            ),
            listener.events
        )
    }

    @Test
    fun `missing options fall back to declared defaults`() = withEngine(echo, suffix) { engine ->
        val outcome = assertIs<PipelineOutcome.Completed>(engine.run(listOf(step(echo), step(suffix)), "x".toByteArray()))
        assertEquals("x!", String(outcome.output))
    }

    @Test
    fun `binary output passes to the next step unchanged`() = withEngine(binary, echo) { engine ->
        val outcome = assertIs<PipelineOutcome.Completed>(engine.run(listOf(step(binary), step(echo)), "seed".toByteArray()))
        assertContentEquals(BINARY_BYTES, outcome.output)
    }

    @Test
    fun `a failing step stops the pipeline and names the step`() = withEngine(upper, broken, reverse) { engine ->
        val outcome = engine.run(listOf(step(upper), step(broken), step(reverse)), "abc".toByteArray())
        val failed = assertIs<PipelineOutcome.StepFailed>(outcome)
        val failure = failed.failure
        assertEquals(1, failure.index)
        assertEquals(2, failure.stepNumber)
        assertEquals("broken", failure.utilityId)
        assertEquals("Broken Step", failure.displayName)
        assertTrue(failure.notice.message.contains("Step 2"), failure.notice.message)
        assertTrue(failure.notice.message.contains("Broken Step"), failure.notice.message)
        assertTrue(failure.notice.remediation.isNotBlank())
        assertEquals(FailureKind.VALIDATION, failure.notice.kind)
        assertTrue(failure.logLine.startsWith("pipeline step=2 utility=broken"), failure.logLine)
        assertEquals(listOf("upper"), failed.steps.map { it.utilityId })
        assertEquals(0, reverse.runs.get())
    }

    @Test
    fun `an invalid step option fails that step with findings`() = withEngine(echo, suffix) { engine ->
        val outcome = engine.run(listOf(step(echo), step(suffix, mapOf("mark" to "#"))), "x".toByteArray())
        val failure = assertIs<PipelineOutcome.StepFailed>(outcome).failure
        assertEquals(1, failure.index)
        assertEquals(listOf("mark"), failure.findings.map { it.optionKey })
        assertEquals(0, suffix.runs.get())
    }

    @Test
    fun `recorded CA mutations are rejected before execution but inspection remains available`() {
        val runs = AtomicInteger()
        val certificate = object : Utility {
            override val descriptor = CertificateDecoderTool().descriptor
            override fun validate(request: UtilityRequest): List<UtilityFinding> = emptyList()
            override fun run(request: UtilityRequest): UtilityResult {
                runs.incrementAndGet()
                return UtilityResult(request.input, SyntaxStyle.NONE, emptyMap(), emptyList(), null)
            }
            override fun supportsStreaming(): Boolean = false
        }
        withEngine(certificate, echo) { engine ->
            for (mode in listOf(CertificateDecoderTool.SIGN_CSR_RECORDED, CertificateDecoderTool.CA_REVOKE, CertificateDecoderTool.CA_CRL_CREATE)) {
                val options = mapOf(
                    CertificateDecoderTool.DOCUMENT_TYPE to mode,
                    CertificateDecoderTool.CA_CONFIRM_RECORDING to "true",
                    CertificateDecoderTool.CA_CONFIRM_REVOCATION to "true"
                )
                val failed = assertIs<PipelineOutcome.StepFailed>(engine.run(listOf(step(certificate, options), step(echo)), "input".toByteArray()))
                assertTrue(failed.failure.findings.single().reason.contains("cannot run in a pipeline"))
                assertEquals(0, runs.get())
                assertEquals(0, echo.runs.get())
            }
            assertIs<PipelineOutcome.Completed>(engine.run(listOf(step(certificate)), "input".toByteArray()))
            assertEquals(1, runs.get())
        }
    }

    @Test
    fun `an unknown utility id fails the step that names it`() = withEngine(upper, reverse) { engine ->
        val steps = listOf(step(upper), PipelineStep("not-installed", emptyMap()), step(reverse))
        val failed = assertIs<PipelineOutcome.StepFailed>(engine.run(steps, "abc".toByteArray()))
        assertEquals(1, failed.failure.index)
        assertEquals("not-installed", failed.failure.utilityId)
        assertTrue(failed.failure.notice.message.contains("not-installed"), failed.failure.notice.message)
        assertTrue(failed.failure.notice.message.contains("2"), failed.failure.notice.message)
        assertEquals(1, failed.steps.size)
        assertEquals(0, reverse.runs.get())
    }

    @Test
    fun `cancel stops the running step and skips the rest`() {
        val started = CountDownLatch(1)
        val polling = StepUtility("poll", "Polling") { request ->
            started.countDown()
            while (!request.cancellation.cancelled) LockSupport.parkNanos(POLL_NANOS)
            ByteArray(0)
        }
        withEngine(polling, echo) { engine ->
            val control = PipelineControl()
            val pending = CompletableFuture.supplyAsync {
                engine.run(listOf(step(polling), step(echo)), "abc".toByteArray(), control = control)
            }
            assertTrue(started.await(WAIT_SECONDS, TimeUnit.SECONDS))
            control.cancel()
            val cancelled = assertIs<PipelineOutcome.Cancelled>(pending.get(WAIT_SECONDS, TimeUnit.SECONDS))
            assertEquals(0, cancelled.index)
            assertTrue(cancelled.steps.isEmpty())
            assertEquals(0, echo.runs.get())
        }
    }

    @Test
    fun `a pre-cancelled control runs nothing`() = withEngine(upper) { engine ->
        val control = PipelineControl().apply { cancel() }
        val outcome = engine.run(listOf(step(upper)), "abc".toByteArray(), control = control)
        assertEquals(0, assertIs<PipelineOutcome.Cancelled>(outcome).index)
        assertEquals(0, upper.runs.get())
    }

    @Test
    fun `an oversized step input asks before running`() {
        val policy = UtilityLimitPolicy().withOverride("echo", UtilityLimits(2, null))
        UtilityExecutor(policy, 1).use { executor ->
            val engine = PipelineEngine(UtilityRegistry(listOf(upper, echo)), executor)
            val steps = listOf(step(upper), step(echo))
            val asked = ArrayList<PipelineLargeInput>()
            val declined = engine.run(steps, "abc".toByteArray(), largeInput = { asked += it; false })
            assertEquals(1, assertIs<PipelineOutcome.Cancelled>(declined).index)
            assertEquals(listOf(PipelineLargeInput(1, "Echo", 3L, 2L)), asked)
            val accepted = engine.run(steps, "abc".toByteArray(), largeInput = LargeInputConfirmer.ACCEPT)
            assertEquals("ABC", String(assertIs<PipelineOutcome.Completed>(accepted).output))
        }
    }

    @Test
    fun `each step receives its own options`() = withEngine(suffix, upper) { engine ->
        val steps = listOf(step(suffix, mapOf("mark" to "?")), step(upper), step(suffix, mapOf("mark" to "!")))
        val completed = assertIs<PipelineOutcome.Completed>(engine.run(steps, "ab".toByteArray()))
        assertEquals(listOf("ab?", "AB?", "AB?!"), completed.steps.map { String(it.result.output) })
        assertEquals(listOf(0, 1, 2), completed.steps.map { it.index })
        assertEquals("AB?!", String(completed.output))
        assertEquals(2, suffix.runs.get())
    }

    @Test
    fun `a failure at the first step runs no later step`() = withEngine(broken, upper, reverse) { engine ->
        val listener = RecordingListener()
        val outcome = engine.run(listOf(step(broken), step(upper), step(reverse)), "abc".toByteArray(), listener = listener)
        val failed = assertIs<PipelineOutcome.StepFailed>(outcome)
        assertEquals(0, failed.failure.index)
        assertEquals(1, failed.failure.stepNumber)
        assertTrue(failed.failure.notice.message.contains("Step 1"), failed.failure.notice.message)
        assertTrue(failed.steps.isEmpty())
        assertEquals(listOf("start:0/3:broken"), listener.events)
        assertEquals(0, upper.runs.get())
        assertEquals(0, reverse.runs.get())
    }

    @Test
    fun `a failure at the last step keeps the earlier results`() = withEngine(upper, reverse, broken) { engine ->
        val listener = RecordingListener()
        val outcome = engine.run(listOf(step(upper), step(reverse), step(broken)), "abc".toByteArray(), listener = listener)
        val failed = assertIs<PipelineOutcome.StepFailed>(outcome)
        assertEquals(2, failed.failure.index)
        assertEquals("Broken Step", failed.failure.displayName)
        assertTrue(failed.failure.notice.message.contains("Step 3"), failed.failure.notice.message)
        assertEquals(listOf("upper", "reverse"), failed.steps.map { it.utilityId })
        assertEquals(listOf("ABC", "CBA"), failed.steps.map { String(it.result.output) })
        assertEquals(
            listOf("start:0/3:upper", "done:0:upper", "start:1/3:reverse", "done:1:reverse", "start:2/3:broken"),
            listener.events
        )
    }

    @Test
    fun `an empty pipeline is rejected`() = withEngine(upper) { engine ->
        assertFailsWith<IllegalArgumentException> { engine.run(emptyList(), ByteArray(0)) }
    }

    private companion object {
        val BINARY_BYTES = byteArrayOf(0x00, 0xFF.toByte(), 0xC3.toByte(), 0x28, 0x80.toByte())
        const val WAIT_SECONDS = 5L
        const val POLL_NANOS = 1_000_000L
    }
}
