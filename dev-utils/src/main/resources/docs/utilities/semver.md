# Semantic Version Calculator

## What it does
Inspects, compares and increments Semantic Versioning 2.0 versions.

## When to use it
Use it to check version precedence or calculate the next numeric version.

## How to use it
1. Enter a SemVer version.
2. Select an action and provide any requested options.
3. Run and inspect or copy the output.

## Inputs
Enter a complete `major.minor.patch` version, optionally with prerelease and build identifiers, such as `1.2.3-rc.1+build.5`.

## Options
### Action
Choose Inspect, Compare, Increment or Release. Release removes prerelease and build metadata without incrementing.

### Compare with version
Enter a second complete version for Compare. Build metadata does not affect precedence.

### Increment component
Choose Major, Minor or Patch for Increment. The selected numeric component always increases, lower components reset to zero, and prerelease and build metadata are removed.

## Output
The Output tab contains version fields, a comparison or the calculated version. Preview summarizes the result, Details contains machine-readable values, and History holds earlier runs.

## Using the output
Copy a calculated version or use the comparison to understand precedence. Equal precedence does not mean build metadata is identical.

## Examples
Inspect a prerelease version.

[Try this example](devutils:example/inspect)

Compare a prerelease with its final release.

[Try this example](devutils:example/compare)

## Limits and errors
Versions are limited to 256 characters and must follow SemVer 2.0 syntax. Leading zeroes in core numeric components and numeric prerelease identifiers are invalid. Incomplete versions, prefixes such as `v`, and npm-style version ranges are not accepted.

## Related utilities
- [ULID Generator](devutils:open/ulid)
