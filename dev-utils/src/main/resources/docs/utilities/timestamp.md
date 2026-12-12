# Unix Timestamp Converter

## What it does
Converts a Unix timestamp in seconds, milliseconds, microseconds, or nanoseconds to a date and time in one or more time zones you choose and in UTC. It also converts a date and time back to a timestamp, and shows ISO 8601 values and a relative description such as 3 hours ago.

## When to use it
Use it to read a timestamp from a log or a database row, to build a timestamp for a query or a token, or to check what a local time is in UTC.

## How to use it
1. Type or paste a timestamp such as `1700000000`, or a date and time such as `2024-01-15T10:30:00Z`, into the Input editor.
2. Leave Direction on Detect from the input, or choose the direction yourself.
3. Choose the Unit if the timestamp is not in seconds, and choose the Time zone.
4. Read the result in the Output tab. Auto-run is on by default for this utility, so the result updates while you type. Press Run if you turn it off.
5. Optionally select additional time zones to show the same instant in each. Type in the filter above the list to find zone IDs. In Preview, move any local-time slider to adjust all zones together.

## Inputs
A single value. A timestamp contains an optional sign, digits, and an optional decimal fraction. A date and time can be ISO 8601 (`2024-01-15T10:30:00Z`, `2024-01-15 10:30:00`, `2024-01-15T10:30:00+01:00[Europe/Paris]`, or `2024-01-15`) or RFC 1123 (`Mon, 15 Jan 2024 10:30:00 GMT`). A date and time without an offset is read in the selected Time zone. The input is ignored when Direction is Current time.

## Options
### Direction
Values: Detect from the input, Timestamp to date and time, Date and time to timestamp, Current time. Default: Detect from the input. Shown: always.

Detect from the input reads a number as a timestamp and anything else as a date and time. Current time ignores the input and converts the present moment.

### Unit
Values: Detect from digit count, Seconds, Milliseconds, Microseconds, Nanoseconds. Default: Detect from digit count. Shown: always.

The unit of the timestamp. When detecting, the number of digits picks the unit, and the Details tab reports that the unit was detected. When a date and time is converted, Detect from digit count writes seconds.

### Time zone
Values: any IANA time zone ID, for example UTC, Europe/Paris, or America/New_York. Type to filter the list. Default: the time zone of this computer, or UTC when that zone is not in the list. Shown: always.

The zone for the converted date and time, and for dates entered without an offset. A date and time that falls in a daylight saving gap is moved forward and one that occurs twice uses the earlier offset. A warning reports both cases.

### Additional time zones
Select up to 16 additional zone IDs. Type into the filter to narrow the list; selections remain checked when hidden. The primary Time zone still determines how local input without an offset is interpreted. Results are derived from the same instant using the JVM's bundled time-zone rules. A zone selected both here and as the primary zone is shown only once. With another distinct zone selected, Preview provides synchronized local-time sliders.

## Output
| Tab | Shows |
|---|---|
| Output | One line per value: the timestamp in the detected or chosen unit, the time in the chosen zone, the UTC time, ISO 8601 values, Unix seconds, milliseconds, microseconds, nanoseconds, the relative description, and any additional selected zones. The output is text. |
| Preview | The same values as a table, with a row for the kind of input. With additional distinct zones, synchronized sliders appear above the original table. |
| Details | Input, Unit, Unit detected from the digit count, Time zone, Timestamp, Time in the chosen zone, UTC, ISO 8601, ISO 8601 (UTC), Unix seconds, Unix milliseconds, Unix microseconds, Unix nanoseconds, and Relative. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies all lines to the clipboard, and Save Output writes them to a file. Copy a single value from the Details tab with Copy as Text. Use as Input moves the output text into the Input editor. Send Output To passes the output to another utility. Save the options as a Preset, for example one for your usual time zone.

The sliders adjust a shared instant in one-minute steps on the currently displayed local date. Seconds and fractions are retained. The selectable fields show the resulting date, time and offset; Reset preview restores the original instant. Moving a slider changes only the preview, not Output, Details, history or input. Enter a different date in the input to change the starting date. Daylight-saving gaps move forward and overlaps retain the current offset when possible; the preview reports either case.

## Examples
### Convert a timestamp in seconds
Input: `1700000000` · Options: Direction = Timestamp to date and time, Unit = Seconds, Time zone = UTC

Output: 2023-11-14 22:13:20 in UTC.

[Try this example](devutils:example/epoch-seconds)

### Convert a date and time to a timestamp
Input: `2024-03-15T10:30:00Z` · Options: Direction = Date and time to timestamp, Unit = Seconds, Time zone = UTC

Output: `1710498600` as the timestamp in seconds.

[Try this example](devutils:example/date-to-epoch)

### Read a millisecond timestamp in New York
Input: `1700000000000` · Options: Direction = Detect from the input, Unit = Milliseconds, Time zone = America/New_York

[Try this example](devutils:example/epoch-milliseconds)

## Limits and errors
The supported range is -999999999-01-01T18:00:00Z to +999999999-12-31T05:59:59.999999999Z. A character that cannot appear in a timestamp, an incomplete number, a text that is not a recognized date and time, or an unknown time zone is reported with its line and column. If a timestamp is out of range, choose the unit it is really expressed in, for example Milliseconds instead of Seconds.

## Related utilities
- [Cron Expression Builder](devutils:open/cron)
- [JWT Builder and Decoder](devutils:open/jwt)
- [Base64 Encoder/Decoder](devutils:open/base64)
