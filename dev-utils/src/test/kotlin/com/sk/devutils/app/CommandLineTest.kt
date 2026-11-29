package com.sk.devutils.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Unit tests for [CommandLine.parse] (Requirements 7.2, 7.4). */
class CommandLineTest {

    @Test
    fun `empty arguments start the GUI`() {
        assertEquals(LaunchCommand.RunGui, CommandLine.parse(emptyArray()))
    }

    @Test
    fun `version flag prints the version`() {
        assertEquals(LaunchCommand.PrintVersion, CommandLine.parse(arrayOf("--version")))
    }

    @Test
    fun `smoke test flag runs the smoke test`() {
        assertEquals(LaunchCommand.SmokeTest, CommandLine.parse(arrayOf("--smoke-test")))
    }

    @Test
    fun `unknown flag is invalid and names the flag with usage`() {
        val result = assertIs<LaunchCommand.Invalid>(CommandLine.parse(arrayOf("--help")))

        assertTrue(result.message.startsWith("Unknown option: '--help'"), result.message)
        assertTrue(result.message.endsWith(System.lineSeparator() + CommandLine.USAGE), result.message)
    }

    @Test
    fun `flag matching is exact and case sensitive`() {
        listOf("--VERSION", "-version", "--version=1", " --smoke-test", "").forEach { arg ->
            assertIs<LaunchCommand.Invalid>(CommandLine.parse(arrayOf(arg)), "argument '$arg'")
        }
    }

    @Test
    fun `two flags together are invalid and name both arguments with usage`() {
        val result = assertIs<LaunchCommand.Invalid>(
            CommandLine.parse(arrayOf("--version", "--smoke-test"))
        )

        assertTrue(
            result.message.startsWith("Expected at most one option but got 2: '--version' '--smoke-test'"),
            result.message
        )
        assertTrue(result.message.endsWith(System.lineSeparator() + CommandLine.USAGE), result.message)
    }

    @Test
    fun `argument with line breaks cannot add lines to the message`() {
        val result = assertIs<LaunchCommand.Invalid>(CommandLine.parse(arrayOf("--x\nforged")))

        assertEquals(
            listOf("Unknown option: '--x forged'", CommandLine.USAGE),
            result.message.lines()
        )
    }
}
