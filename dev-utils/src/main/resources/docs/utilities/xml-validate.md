# XML Validator

## What it does
Checks that XML is well-formed, lists the namespaces it declares, and can validate it against an XSD schema or a DTD. Each error is reported with its line and column.

## When to use it
Use it to find a syntax error in an XML file, to check a document against the schema that a service publishes, or to list the namespace prefixes a document uses.

## How to use it
1. Paste the XML into the first editor, captioned XML.
2. Choose the Validation mode: Well-formedness only, XSD schema, or DTD.
3. For XSD schema or DTD, paste the schema or the DTD into the second editor, captioned XSD or DTD (optional).
4. Press Run, or turn on Auto-run to validate while you type.
5. Read the report in the Output tab and the lists in the Preview tab.

## Inputs
Two editors. The first, captioned XML, holds the document. The second, captioned XSD or DTD (optional), holds an XSD schema or DTD markup declarations, and is read only in XSD schema and DTD modes. XSD schema mode needs it. A DTD is used when the document has a `DOCTYPE` with a `SYSTEM` or `PUBLIC` identifier.

## Options
### Validation mode
Values: Well-formedness only, XSD schema, DTD. Default: Well-formedness only. Shown: always.

Well-formedness only checks the syntax and lists namespaces. XSD schema also validates the document against the XSD in the second editor. DTD validates it against the DTD in the second editor.

## Output
| Tab | Shows |
|---|---|
| Output | A report with the validation mode, whether the document is well-formed and valid, each error with its line and column, the declared namespaces, and any warnings. The output is text. |
| Preview | Three lists: Errors, Namespaces, and Warnings. |
| Details | Mode, whether the document is well-formed and valid, and the number of errors, warnings, namespaces, and elements. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the report to the clipboard. Save Output writes it to a file. Use as Input is not available for this utility, because the output is a report. Send Output To passes the report to another utility such as Text Compare, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Well-formed check
Input: `<orders><order id="1"><item>Pen</item><qty>2</qty></order><order id="2"><item>Ink</item><qty>1</qty></order></orders>` · Options: Validation mode = Well-formedness only

Output: a report with `The document is well-formed.`, `No schema or DTD validation was requested.`, and `No namespaces are declared.`

[Try this example](devutils:example/well-formed)

### Validate against an XSD
Input: the same `orders` document · Second editor: an XSD that declares `orders` with `order` elements that hold `item` (a string) and `qty` (an integer) and an integer `id` attribute · Options: Validation mode = XSD schema

Output: a report with `The document is valid against the XSD schema.`

[Try this example](devutils:example/against-xsd)

## Limits and errors
A syntax error is reported with its line and column. Schema and DTD errors are listed with their positions, and errors inside the supplied DTD are marked as such. External schema documents (`xs:import`, `xs:include`, `xs:redefine`), external DTDs, and external entities are never loaded from the network or the file system. Put every declaration into the schema or DTD you supply. A schema that is missing or not valid in XSD schema mode is reported before the run. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [XML Formatter](devutils:open/xml-format)
- [YAML Validator](devutils:open/yaml-validate)
- [JSON Formatter and Validator](devutils:open/json-format)
