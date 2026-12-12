# Chronometer

## What it does
Measures elapsed time with start, pause, resume, lap and reset controls. Each open tab has its own stopwatch.

## When to use it
Use it to time a task or compare lap intervals without using the system clock.

## How to use it
1. Press Start to begin measuring.
2. Press Lap while running to record a split and the total elapsed time.
3. Press Pause and Resume to stop and restart measurement.
4. Press Reset to stop the stopwatch and clear its elapsed time and laps.

## Inputs
The desktop stopwatch uses its buttons. When invoked as a callable utility, its text input is a nonnegative whole number of milliseconds to format; it does not control the desktop stopwatch.

## Options
The desktop stopwatch has no configurable options.

## Output
The desktop panel shows elapsed time and a table of lap splits and totals in hours, minutes, seconds and milliseconds. Callable Output is the formatted duration with milliseconds in Details. The desktop stopwatch does not use Preview or History.

## Using the output
Read the elapsed time or lap table directly. The callable formatted duration can be copied.

## Examples
The callable utility formats 123456 milliseconds as `00:02:03.456`. [Try this example](devutils:example/duration).

## Limits and errors
At most 1000 laps can be recorded before resetting. Measurements use a monotonic clock, while screen refreshes can be delayed by other work. Whether suspended computer time is counted depends on the platform. State is not saved across application restarts. The callable utility accepts values up to 9223372036854775807 milliseconds.

## Related utilities
- [Timestamp Converter](devutils:open/timestamp)
