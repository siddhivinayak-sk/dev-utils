# XML Formatter

## What it does
Pretty-prints or minifies XML with a configurable indent. It also evaluates XPath 1.0 expressions, generates copyable absolute element paths, and infers an initial XSD from a sample.

## When to use it
Use it to read XML that arrives on one line, to compact an XML file, or to make a document with many attributes easier to compare.

## How to use it
1. Paste the XML into the Input editor.
2. Choose the Action: Format (pretty print), Minify, Evaluate XPath, Generate element paths, or Generate XSD from sample.
3. For Format, set the indent; for Evaluate XPath, enter an expression, optional namespace mappings and a result type.
4. Press Run. Format and Minify also support Auto-run.
5. Read the result in the Output tab.

## Inputs
A complete, well-formed XML document with a single root element, typed or pasted into the Input editor.

## Options
### Action
Values: Format (pretty print), Minify, Evaluate XPath, Generate element paths, Generate XSD from sample. Default: Format (pretty print). Shown: always.

Format adds line breaks and indentation. Minify removes the whitespace between elements.

### XPath expression
Shown for Evaluate XPath. Enter a JDK XPath 1.0 expression; the default is `//*`.

### Namespace prefixes
Shown for Evaluate XPath. Enter one `prefix=URI` mapping per line. Prefixes use ASCII letters, digits, `_`, `-` and `.` and must start with a letter or `_`; `xml` and `xmlns` are reserved. XPath 1.0 does not apply the document's default namespace to unprefixed element names: assign a prefix to that URI and use it in the expression.

### XPath result type
Shown for Evaluate XPath. Choose Node set, String, Number, or Boolean. An expression that cannot produce the chosen type is reported as an error.

### Indent with
Values: Spaces, Tabs. Default: Spaces. Shown: when Action is Format (pretty print).

Indents nested elements with spaces or with tab characters.

### Indent width (spaces)
Values: a whole number from 0 to 16. Default: 2. Shown: when Action is Format (pretty print) and Indent with is Spaces.

The number of spaces for each nesting level.

### Put each attribute on its own line
Values: on, off. Default: off. Shown: when Action is Format (pretty print).

Writes each attribute on its own line for elements with many attributes.

### Attribute count before each attribute gets its own line
Values: a whole number from 0 to 64. Default: 3. Shown: when Action is Format (pretty print) and Put each attribute on its own line is on.

Attributes go on separate lines only when an element has more attributes than this number.

## Output
| Tab | Shows |
|---|---|
| Output | Formatted or minified XML, an inferred XSD, or a JSON report containing XPath results or generated element paths and any truncation warnings. |
| Preview | XPath result type, when applicable. |
| Details | For formatting, action and document sizes; for XPath, result type. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input is not available for this utility. Send Output To passes the output to another utility such as XML Validator or Text Compare, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Format a document
Input: `<orders><order id="1"><item>Pen</item><qty>2</qty></order><order id="2"><item>Ink</item><qty>1</qty></order></orders>` · Options: Action = Format (pretty print), Indent with = Spaces, Indent width (spaces) = 2

Output: each element on its own line, indented by two spaces for each nesting level.

[Try this example](devutils:example/format-orders)

### Minify a document
Input: an `orders` document with an indented `order` element · Options: Action = Minify

Output: the same document on one line, without the whitespace between elements.

[Try this example](devutils:example/minify-orders)

### Evaluate XPath
Select the item elements in an orders document.

[Try this example](devutils:example/xpath-orders)

### Generate element paths
Generate absolute, namespace-aware XPath expressions for the document's elements.

[Try this example](devutils:example/element-paths)

### Generate an initial XSD
Infer a permissive schema from the sample orders document.

[Try this example](devutils:example/generate-xsd)

## Limits and errors
A document that is not well-formed is reported with its line and column. Close every tag in order, quote every attribute value, and keep a single root element. Inputs above the size limit of the tab are rejected with a message that names the limit.

XPath modes accept at most 1 MiB of XML and 10,000 nodes including attributes, and reject DTD declarations and external resources. Nesting is limited to 128 elements, expressions and generated paths to 2,048 characters, and output to 200 nodes or paths. Node and string values are limited to 1,024 UTF-16 code units; the report warns when output is truncated. Paths are generated for elements only, and use namespace URI, local name and same-name sibling positions. For numbers, NaN and infinity are represented as strings. XPath evaluation uses the JDK's XPath 1.0 implementation, not XPath 2.0 or 3.0. Evaluation may not stop immediately on cancellation.

XSD generation uses the same XML input, node and nesting limits and rejects DTDs and external resources. If names use only the root namespace or are unqualified, it returns one XSD. Additional namespaces produce a ZIP containing `schema-0.xsd` for the root and imported `schema-N.xsd` files; keep them together. Up to 16 namespaces and 4 MiB of schema text are supported. The built-in XML Validator accepts one schema only and cannot directly consume this bundle. The generated XSD 1.0 is a starting point, not a complete inferred contract: it uses string values, allows mixed text and any number or order of observed child names, and requires attributes only when present on every observed occurrence. In a bundle, elements with the same expanded name are merged across contexts. It does not infer numeric types, ordering, occurrence limits or semantic constraints. The generated schemas are compiled and checked against the sample using only in-memory imports before output. Review them before using them to validate other documents.

## Related utilities
- [XML Validator](devutils:open/xml-validate)
- [JSON Formatter and Validator](devutils:open/json-format)
- [Text Compare](devutils:open/text-compare)
