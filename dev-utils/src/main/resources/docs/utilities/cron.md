# Cron Expression Builder

## What it does
Checks a cron expression, describes it in plain language, and lists its next run times in the time zone you choose and in UTC. It reads Unix expressions with 5 fields and Quartz expressions with 6 or 7 fields. It can also build an expression from separate field values.

## When to use it
Use it to confirm when a scheduled job will really run, to read an expression found in a config file, or to compose a new expression without remembering the field order.

## How to use it
1. Choose the Mode: Parse the input to read an expression, Build from fields to compose one.
2. To parse, type the expression into the Input editor, for example `*/15 9-17 * * 1-5`.
3. To build, fill the field options (Minute, Hour, and so on). Empty fields mean "every".
4. Leave Format on Detect from field count, or force Unix or Quartz.
5. Pick the Time zone and how many Next runs to list.
6. The tool runs as you type. Press Run if Auto-run is off. Read the result in the Output tab.

## Inputs
In Parse mode, one cron expression in the Input editor. Fields are separated by spaces. In Build mode the Input editor is ignored and the expression comes from the field options.

## Options
### Mode
Values: Parse the input, Build from fields. Default: Parse the input. Shown: always.

Parse reads the expression in the input. Build composes one from the field options.

### Format
Values: Detect from field count, Unix (5 fields), Quartz (6 or 7 fields). Default: Detect from field count. Shown: always.

Detect treats 5 fields as Unix and 6 or 7 fields as Quartz. Quartz adds a seconds field first and an optional year field last. In Build mode with Detect, filling in Second or Year builds a Quartz expression.

### Next runs
Values: a whole number from 1 to 100. Default: 10. Shown: always.

How many upcoming run times to list.

### Time zone
Values: any Java time zone id, such as `UTC` or `Europe/Berlin`. Default: your system time zone, or UTC if it is not in the list. Shown: always.

The zone used to compute and show the run times. Each run is also shown in UTC. Type to filter the list.

### Second
Values: a Quartz seconds expression. Default: empty, which means 0. Shown: when Mode is Build from fields and Format is not Unix (5 fields).

### Minute
Values: a minute expression, 0-59. Default: empty, which means every minute. Shown: when Mode is Build from fields.

### Hour
Values: an hour expression, 0-23. Default: empty, which means every hour. Shown: when Mode is Build from fields.

### Day of month
Values: a day expression, 1-31. Default: empty, which means every day. Shown: when Mode is Build from fields.

### Month
Values: 1-12 or JAN-DEC. Default: empty, which means every month. Shown: when Mode is Build from fields.

### Day of week
Values: numbers or SUN-SAT. Default: empty, which means every day. Shown: when Mode is Build from fields.

In Quartz, Day of month and Day of week cannot both be set. Use `?` in one of them.

### Year
Values: a Quartz year expression. Default: empty. Shown: when Mode is Build from fields and Format is not Unix (5 fields).

Each field accepts `*`, lists (`1,3`), ranges (`1-5`), and steps (`*/15`). Quartz also accepts `?`, `L`, `W`, and `#` where the field allows them. A field value must not contain spaces.

## Output
| Tab | Shows |
|---|---|
| Output | The normalized expression, the detected format, a plain-language description, and the next run times in the chosen zone and in UTC. The output is text. |
| Preview | A table with the expression, format, description, each field, the zone, and each run time. |
| Details | Expression, Format detected automatically, Fields, Description, Time zone, Runs listed, one entry per field (for example Minute field), and each run in local and UTC time. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the text. Save Output writes it to a file. Use as Input moves the output into the Input editor. Because Cron auto-runs, results update 400 ms after each change to the input or options. Send Output To passes the text to another utility, and a pipeline chains several steps. Save the options as a Preset to reuse a zone and run count.

## Examples
### Weekday business hours
Input: `*/15 9-17 * * 1-5` · Options: Mode = Parse the input, Format = Detect from field count, Next runs = 5, Time zone = UTC

Output: a Unix expression that runs every 15 minutes from 09:00 to 17:45 on weekdays, followed by the next five run times.

[Try this example](devutils:example/weekday-mornings)

### Quartz expression
Input: `0 30 8 ? * MON-FRI *` · Options: Mode = Parse the input, Format = Quartz (6 or 7 fields), Next runs = 5, Time zone = UTC

Output: a description of 08:30 on every weekday and the next five run times.

[Try this example](devutils:example/quartz-expression)

### Build a weekday 9:00 expression
Input: empty · Options: Mode = Build from fields, Format = Unix (5 fields), Minute = `0`, Hour = `9`, Day of month = `*`, Month = `*`, Day of week = `1-5`

Output: `0 9 * * 1-5` with its description and next runs.

[Try this example](devutils:example/build-weekday-nine)

## Limits and errors
An invalid field is reported with the field name, the offending value, and the allowed values, and the cursor moves to the field in the Input editor. A wrong field count is reported with the count found. An expression that never runs again shows a warning. At most 100 runs are listed.

## Related utilities
- [Timestamp Converter](devutils:open/timestamp)
- [Regex Tester](devutils:open/regex)
- [Glob Tester](devutils:open/glob)
