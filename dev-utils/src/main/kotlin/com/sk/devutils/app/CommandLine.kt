package com.sk.devutils.app

sealed interface LaunchCommand {
    data object RunGui : LaunchCommand

    data object PrintVersion : LaunchCommand

    data object SmokeTest : LaunchCommand

    data class Invalid(val message: String) : LaunchCommand
}

object CommandLine {

    const val VERSION_OPTION = "--version"
    const val SMOKE_TEST_OPTION = "--smoke-test"
    const val USAGE = "Usage: dev-utils [$VERSION_OPTION | $SMOKE_TEST_OPTION]"

    fun parse(args: Array<String>): LaunchCommand =
        when {
            args.isEmpty() -> LaunchCommand.RunGui
            args.size > 1 -> invalid("Expected at most one option but got ${args.size}: ${describe(args)}")
            args[0] == VERSION_OPTION -> LaunchCommand.PrintVersion
            args[0] == SMOKE_TEST_OPTION -> LaunchCommand.SmokeTest
            else -> invalid("Unknown option: ${describe(args)}")
        }

    private fun invalid(problem: String): LaunchCommand.Invalid =
        LaunchCommand.Invalid(problem + System.lineSeparator() + USAGE)

    private fun describe(args: Array<String>): String =
        args.joinToString(" ") { "'" + VersionLine.singleLine(it) + "'" }
}
