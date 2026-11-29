package com.sk.devutils.util.format
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.ScalarStyle
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.CollectionEndEvent
import org.snakeyaml.engine.v2.events.CollectionStartEvent
import org.snakeyaml.engine.v2.events.Event
import org.snakeyaml.engine.v2.events.MappingStartEvent
import org.snakeyaml.engine.v2.events.NodeEvent
import org.snakeyaml.engine.v2.events.ScalarEvent
import org.snakeyaml.engine.v2.events.SequenceStartEvent
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.exc.StreamReadException
import tools.jackson.core.io.IOContext
import tools.jackson.core.util.BufferRecycler
import tools.jackson.dataformat.yaml.YAMLAnchorReplayingParser
import tools.jackson.dataformat.yaml.YAMLParser
import java.io.Reader
internal class MergeKeyYamlParser(
    readContext: ObjectReadContext,
    ioContext: IOContext,
    recycler: BufferRecycler,
    streamReadFeatures: Int,
    formatFeatures: Int,
    loadSettings: LoadSettings?,
    reader: Reader,
    ownsReader: Boolean
) : YAMLParser(readContext, ioContext, recycler, streamReadFeatures, formatFeatures, loadSettings, reader, ownsReader) {
    private enum class Role { NODE, MERGE_KEY, MERGE_VALUE, MERGE_ITEM }
    private class SourceFrame(val mapping: Boolean, val mergeSequence: Boolean) {
        var children: Int = 0
        var mergeValueNext: Boolean = false
    }
    private class Recording(val anchor: String, val depth: Int) {
        val events: MutableList<Event> = ArrayList()
    }
    private val sourceFrames = ArrayDeque<SourceFrame>()
    private val containers = ArrayDeque<Int>()
    private val recordings = ArrayDeque<Recording>()
    private val anchors = HashMap<String, List<Event>>()
    private val replay = ArrayDeque<Event>()
    override fun nextEvent(): Event? {
        while (true) {
            val replayed = replay.removeFirstOrNull()
            if (replayed != null) {
                if (shape(replayed, EMITTED, null)) return replayed
                continue
            }
            val event = super.nextEvent() ?: return null
            if (admit(event)) return event
        }
    }
    private fun admit(event: Event): Boolean {
        if (event is CollectionEndEvent) {
            closeSourceFrame()
            return shape(event, EMITTED, null)
        }
        if (event !is NodeEvent) return shape(event, EMITTED, null)
        val parent = sourceFrames.lastOrNull()
        val role = roleOf(parent, event)
        if (event !is CollectionStartEvent) parent?.let { it.children++ }
        return when (role) {
            Role.MERGE_KEY -> {
                parent?.mergeValueNext = true
                false
            }
            Role.MERGE_VALUE -> admitMergeSource(event, containers.size + 1, true)
            Role.MERGE_ITEM -> admitMergeSource(event, containers.size, false)
            Role.NODE -> admitNode(event)
        }
    }
    private fun roleOf(parent: SourceFrame?, event: NodeEvent): Role {
        if (parent == null) return Role.NODE
        if (parent.mergeValueNext) {
            parent.mergeValueNext = false
            return Role.MERGE_VALUE
        }
        if (parent.mergeSequence) return Role.MERGE_ITEM
        if (parent.mapping && parent.children % 2 == 0 && isMergeKey(event)) return Role.MERGE_KEY
        return Role.NODE
    }
    private fun admitNode(event: NodeEvent): Boolean {
        if (event is AliasEvent) {
            expand(event, null)
            return false
        }
        if (event is CollectionStartEvent) sourceFrames.addLast(SourceFrame(event is MappingStartEvent, false))
        return shape(event, EMITTED, anchorOf(event))
    }
    private fun admitMergeSource(event: NodeEvent, mergeRoot: Int, sequenceAllowed: Boolean): Boolean {
        when {
            event is AliasEvent -> expand(event, mergeRoot)
            event is MappingStartEvent -> {
                sourceFrames.addLast(SourceFrame(mapping = true, mergeSequence = false))
                shape(event, mergeRoot, anchorOf(event))
            }
            event is SequenceStartEvent && sequenceAllowed -> {
                sourceFrames.addLast(SourceFrame(mapping = false, mergeSequence = true))
                shape(event, mergeRoot, anchorOf(event))
            }
            else -> fail(MERGE_VALUE_PROBLEM, event)
        }
        return false
    }
    private fun expand(alias: AliasEvent, mergeRoot: Int?) {
        val name = alias.alias.value
        val events = anchors[name] ?: fail("invalid alias: *$name", alias)
        if (replay.size + events.size > MAX_EVENTS) {
            throw limitExceeded("too many events to replay", replay.size + events.size, MAX_EVENTS, alias)
        }
        if (mergeRoot == null) {
            replay.addAll(events)
            return
        }
        val first = events.first()
        if (first !is MappingStartEvent) fail(MERGE_VALUE_PROBLEM, alias)
        shape(first, mergeRoot, null)
        replay.addAll(events.subList(1, events.size))
    }
    private fun shape(event: Event, mergeRoot: Int, anchor: String?): Boolean {
        when (event) {
            is CollectionStartEvent -> {
                containers.addLast(mergeRoot)
                val depth = containers.size
                _streamReadConstraints.validateNestingDepth(depth)
                if (anchor != null) recordings.addLast(Recording(anchor, depth))
                record(event, mergeRoot)
            }
            is CollectionEndEvent -> {
                val depth = containers.size
                val root = containers.removeLast()
                record(event, root)
                val innermost = recordings.lastOrNull()
                if (innermost != null && innermost.depth == depth) {
                    recordings.removeLast()
                    remember(innermost.anchor, innermost.events, event)
                }
                return root == EMITTED
            }
            else -> {
                record(event, mergeRoot)
                if (anchor != null) remember(anchor, listOf(event), event)
            }
        }
        return mergeRoot == EMITTED
    }
    private fun record(event: Event, mergeRoot: Int) {
        for (recording in recordings) {
            if (recording.depth < mergeRoot) continue
            if (recording.events.size >= MAX_EVENTS) {
                throw limitExceeded("too many events to replay", recording.events.size + 1, MAX_EVENTS, event)
            }
            recording.events.add(event)
        }
    }
    private fun remember(anchor: String, events: List<Event>, event: Event) {
        if (anchors.size >= MAX_REFS) {
            throw limitExceeded("too many references in the document", anchors.size + 1, MAX_REFS, event)
        }
        anchors[anchor] = events
    }
    private fun closeSourceFrame() {
        sourceFrames.removeLastOrNull()
        sourceFrames.lastOrNull()?.let { it.children++ }
    }
    private fun isMergeKey(event: NodeEvent): Boolean =
        event is ScalarEvent &&
            event.value == MERGE_KEY &&
            event.scalarStyle == ScalarStyle.PLAIN &&
            event.tag.map { it == MERGE_TAG }.orElse(true)
    private fun anchorOf(event: NodeEvent): String? = event.anchor.orElse(null)?.value
    private fun fail(message: String, event: Event): Nothing =
        throw StreamReadException(this, message, _locationFor(event.startMark))
    private fun limitExceeded(problem: String, count: Int, limit: Int, event: Event): StreamConstraintsException =
        StreamConstraintsException(
            "$problem: $count exceeds the maximum allowed ($limit)",
            _locationFor(event.startMark)
        )
    companion object {
        const val MAX_EVENTS: Int = YAMLAnchorReplayingParser.MAX_EVENTS
        const val MAX_REFS: Int = YAMLAnchorReplayingParser.MAX_REFS
        const val MERGE_KEY: String = "<<"
        private const val MERGE_TAG = "tag:yaml.org,2002:merge"
        private const val EMITTED = 0
        private const val MERGE_VALUE_PROBLEM = "merge key '<<' needs a mapping or a sequence of mappings as its value"
    }
}
