# RESX Translation Editor

## What it does
Extracts untyped RESX string resources into a JSON object, or applies user-supplied translations to them offline. It does not translate text automatically or contact a service.

## When to use it
Use it to prepare strings for manual translation and apply a reviewed translation map to a RESX document while retaining typed resources and other XML content.

## How to use it
1. Paste or open the source RESX in the first editor.
2. Select Extract strings and run to obtain a JSON object of names and source strings.
3. Translate the JSON values manually, retaining their keys and format placeholders.
4. Select Apply translations, paste the edited JSON in the second editor, and run.
5. Review the output and save it as a new RESX file.

## Inputs
The first editor contains a RESX XML document with an unqualified `root` element. The second contains a JSON object of resource names to translated strings for Apply translations; it is ignored during extraction. Only untyped `data` entries without a `type` or `mimetype` attribute are editable. Entries with typed or binary resources are not deserialized or changed.

## Options
### Action
Values: Extract strings, Apply translations. Default: Extract strings. Shown: always.

Extract strings returns the available source strings. Apply translations replaces matching values from a nonempty JSON object; keys omitted from the map remain unchanged. Auto-run is unavailable.

## Output
| Tab | Shows |
|---|---|
| Output | Extracted JSON or the RESX XML with translations applied. |
| Preview | Nothing for this utility. |
| Details | Action, string count, translated count and skipped typed-entry count. |
| History | Earlier runs. |

## Using the output
Copy or save the JSON map for translation. After applying it, save the RESX output under a new filename and review it in the target application. A translated entry receives `xml:space="preserve"` to retain whitespace. XML serialization may change lexical formatting, but other XML content is retained.

## Examples
### Apply a translation
Apply a French greeting supplied in the JSON editor to a sample RESX document.

[Try this example](devutils:example/apply)

## Limits and errors
Each input is limited to 1 MiB, XML to 10,000 nodes and 128 levels, JSON to 10,000 values and 128 levels, and output to 4 MiB. Duplicate or missing resource names, duplicate JSON keys, unknown or typed translation targets, non-string translations, invalid XML characters, and untyped entries without one plain-text value are rejected. DTDs and external entities are forbidden. Apply warns if recognized .NET composite-format argument indexes differ between source and translation; reordering and repetition are allowed. The first ten mismatched resource names are shown, followed by a count of the remainder. This is not a full RESX or format-string validator: it does not check format specifiers, other placeholder conventions or translation quality. Review translations manually. It does not overwrite files automatically.

## Related utilities
- [XML Formatter](devutils:open/xml-format)
- [JSON Formatter and Validator](devutils:open/json-format)
