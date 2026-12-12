# ULID Generator

## What it does
Generates canonical uppercase ULIDs with a millisecond timestamp and 80 bits of secure randomness.

## When to use it
Use it to create compact identifiers that sort by creation timestamp.

## How to use it
1. Choose Count.
2. Press Run to generate identifiers.
3. Copy or save the output.

## Inputs
No input is required. Each identifier uses the system clock and fresh secure random bytes.

## Options
### Count
Values: a whole number from 1 to 1000. Default: 1. Shown: always.

The number of identifiers to generate.

## Output
Output contains one ULID per line. Preview and Details show the count; History holds earlier runs.

## Using the output
Copy or save the identifiers for use in your application.

## Examples
Generate three identifiers by setting Count to 3.

[Try this example](devutils:example/batch)

## Limits and errors
ULIDs reveal their creation time. They sort by timestamp, but not necessarily within the same millisecond or when the clock moves backwards. The clock must be within the 48-bit Unix millisecond range. ULIDs are identifiers, not authorization tokens.

## Related utilities
- [UUID Generator](devutils:open/uuid)
