# Media Type and Extension

## What it does
Looks up file extensions and media types in the bundled Apache Tika registry, or guesses a media type from file content. It works offline.

## When to use it
Use it to find a suitable media type or extension, or to identify an unfamiliar file without sending it to a service.

## How to use it
1. For content detection, select or drop a file. The default action detects the content automatically when auto-run is enabled.
2. To look up an extension, choose Extension to media types and enter an extension such as `.pdf` or a filename such as `report.pdf`.
3. To look up extensions, choose Media type to extensions and enter a media type such as `image/jpeg`. Registered aliases and parameters are accepted.
4. Read the result in Output. Unknown lookup values are reported rather than silently assigned a type.

## Inputs
Content detection examines the input bytes. Lookup accepts one text value. File content and names are not transmitted.

## Options
### Action
Choose Detect file content, Extension to media types or Media type to extensions. Detect file content is the default.

## Output
Output lists the matching media types or extensions, or the detected media type. Preview presents the same values, Details records the action and result, and History holds manual runs.

## Using the output
Copy a result to use in your application or file naming workflow. Media type detection is not a security check.

## Examples
Look up the PDF extension. [Try this example](devutils:example/extension).

Look up JPEG extensions. [Try this example](devutils:example/type).

## Limits and errors
Extension lookups can return multiple media types; media types can have multiple or no known extensions. The results are based on the bundled registry, not a live lookup. Detection uses file content, not the selected filename, and examines only a bounded prefix. It cannot reliably distinguish ZIP-based document formats or every plain-text format. A generic `application/octet-stream` result means the content was not identified more specifically. Detection is a guess, not malware scanning or proof that a file is safe.

## Related utilities
- [File Checksum](devutils:open/checksum)
