# YAML Validator

## What it does
Checks that YAML is well-formed, counts its documents, and validates each document against an optional JSON Schema.

## When to use it
Use it to find the line of a YAML syntax error before you commit a file, to confirm how many documents a multi-document file holds, or to check configuration against a schema.

## How to use it
1. Paste the YAML into the first editor, captioned YAML. Separate documents with a line of three dashes.
2. To check the content as well as the syntax, paste a JSON Schema into the second editor, captioned JSON Schema (optional).
3. Press Run, or turn on Auto-run to validate while you type.
4. Read the report in the Output tab.

## Inputs
Two editors. The first, captioned YAML, holds one or more YAML documents. The second, captioned JSON Schema (optional), holds a JSON Schema in JSON. When the second editor is empty, only the syntax is checked.

## Options
This utility has no options. The schema is the second editor, and every run checks the syntax and, when a schema is present, each document against it.

## Output
| Tab | Shows |
|---|---|
| Output | A report. It starts with `The YAML is well-formed. Documents: <n>`. With a schema, it adds one line for each document that says whether it is valid, lists every error with its line, column, and location in the document, and ends with a summary. The output is text. |
| Preview | Nothing for this utility. |
| Details | Whether the YAML is well-formed, the number of documents, and whether it is valid. With a schema, it adds the schema version, the number of invalid documents, and the number of errors. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the report to the clipboard. Save Output writes it to a file. Use as Input is not available for this utility, because the output is a report. Send Output To passes the report to another utility such as Text Compare, and a pipeline chains several steps. Save the setup as a Preset to reuse it later. Auto-run is on by default.

## Examples
### Validate with a schema
Input: a YAML mapping with `name: Dev Utils`, `version: 1`, and a `tags` list · Second editor: a schema that requires `name` as a string and reads `version` as an integer

Output: `The YAML is well-formed. Documents: 1`, then `Document 1 is valid against the schema.` and `Every document is valid against the schema.`

[Try this example](devutils:example/validate-with-schema)

### Check several documents
Input: three documents, `a: 1`, `b: 2`, and `c: [1, 2, 3]`, separated by `---` lines

Output: `The YAML is well-formed. Documents: 3`

[Try this example](devutils:example/multi-document)

## Limits and errors
A syntax error is reported with its line and column. Check the indentation, a missing colon or closing quote, and duplicate keys. A schema that is not valid JSON or cannot be used is reported before the run. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [JSON, YAML, TOML and XML Converter](devutils:open/json-yaml)
- [JSON Formatter and Validator](devutils:open/json-format)
- [XML Validator](devutils:open/xml-validate)
