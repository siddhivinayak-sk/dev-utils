# UUID Generator

## What it does
Generates UUIDs of version 1, 3, 4, 5, 6, or 7. It can write them in uppercase, without hyphens, or in the `urn:uuid:` form.

## When to use it
Use it to create identifiers for records, files, or test data, to get time-ordered keys (version 7), or to derive a stable UUID from a name (versions 3 and 5).

## How to use it
1. Choose the Version.
2. Set Count to the number of UUIDs you need.
3. For version 3 or 5, choose a Namespace and enter a Name.
4. Choose the output form with Uppercase, Hyphens, and URN form (urn:uuid:).
5. Press Run. The Auto-run toggle is off for this utility, so each press makes new UUIDs.

## Inputs
This utility has no input editor. Everything is set with the options.

## Options
### Version
Values: 1 (time-based), 3 (name-based, MD5), 4 (random), 5 (name-based, SHA-1), 6 (reordered time), 7 (Unix time-ordered). Default: 4 (random). Shown: always.

Versions 1 and 6 use the time and a random node. Versions 3 and 5 hash a namespace and a name. Version 4 is random. Version 7 starts with the Unix time in milliseconds, so new values sort after older ones.

### Count
Values: a whole number from 1 to 1000. Default: 1. Shown: always.

How many UUIDs to generate, one per line. Name-based versions always give one UUID, because the same name gives the same UUID. A warning explains this when Count is above 1.

### Namespace
Values: DNS, URL, OID, X.500, Custom UUID. Default: DNS. Shown: when Version is 3 or 5.

The namespace that is hashed together with the name. Choose Custom UUID to enter your own namespace.

### Custom namespace UUID
Values: a UUID, with or without hyphens, for example `6ba7b810-9dad-11d1-80b4-00c04fd430c8`. Default: empty. Shown: when Version is 3 or 5 and Namespace is Custom UUID.

The namespace UUID to use. An entry that is not a UUID is reported with the expected format.

### Name
Values: any text. Default: empty. Shown: when Version is 3 or 5.

The text hashed with the namespace. The same namespace and name always give the same UUID.

### Uppercase
Values: on, off. Default: off. Shown: always.

Writes the hexadecimal digits in uppercase.

### Hyphens
Values: on, off. Default: on. Shown: always.

Groups the digits as 8-4-4-4-12 with hyphens. With URN form on, the hyphens are always written and a warning says the setting was not applied.

### URN form (urn:uuid:)
Values: on, off. Default: off. Shown: always.

Prefixes each UUID with `urn:uuid:`, as defined in RFC 9562.

## Output
| Tab | Shows |
|---|---|
| Output | The generated UUIDs, one per line. The output is text. |
| Preview | A table with the version, the number generated, and for version 3 or 5, the namespace and the name. |
| Details | Version, Count, and for version 3 or 5, Namespace and Name. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the UUIDs to the clipboard. Save Output writes them to a file. Send Output To passes them to another utility such as Hash Generator. Save the options as a Preset, for example one for uppercase version 7 values.

## Examples
### Three random UUIDs
Input: none · Options: Version = 4 (random), Count = 3, Uppercase = off, Hyphens = on, URN form (urn:uuid:) = off

Output: three version 4 UUIDs. They differ on every run.

[Try this example](devutils:example/random-v4)

### A name-based UUID
Input: none · Options: Version = 5 (name-based, SHA-1), Count = 1, Namespace = DNS, Name = `example.com`

Output: one UUID that is the same on every run.

[Try this example](devutils:example/name-based-v5)

### Time-ordered UUIDs
Input: none · Options: Version = 7 (Unix time-ordered), Count = 2

[Try this example](devutils:example/time-ordered-v7)

## Limits and errors
Count accepts 1 to 1000. A version 3 or 5 UUID needs a namespace, and a custom namespace must be a UUID of 32 hexadecimal digits. An invalid value is reported next to the option with the values that are accepted.

## Related utilities
- [Password Generator](devutils:open/password)
- [Hash Generator](devutils:open/hash-generator)
- [Lorem Ipsum Generator](devutils:open/lorem)
