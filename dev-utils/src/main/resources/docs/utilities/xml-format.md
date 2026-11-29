# XML Formatter

## What it does
Pretty-prints or minifies XML with a configurable indent. It keeps attribute order, comments, CDATA sections, and processing instructions.

## When to use it
Use it to read XML that arrives on one line, to compact an XML file, or to make a document with many attributes easier to compare.

## How to use it
1. Paste the XML into the Input editor.
2. Choose the Action: Format (pretty print) or Minify.
3. For Format, set the indent and decide how attributes are laid out.
4. Press Run, or turn on Auto-run to format while you type.
5. Read the result in the Output tab.

## Inputs
A complete, well-formed XML document with a single root element, typed or pasted into the Input editor.

## Options
### Action
Values: Format (pretty print), Minify. Default: Format (pretty print). Shown: always.

Format adds line breaks and indentation. Minify removes the whitespace between elements.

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
| Output | The formatted or minified XML, shown with XML highlighting. The output is text. |
| Preview | Nothing for this utility. |
| Details | Action, the number of elements, the input length, and the output length in characters. |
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

## Limits and errors
A document that is not well-formed is reported with its line and column. Close every tag in order, quote every attribute value, and keep a single root element. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [XML Validator](devutils:open/xml-validate)
- [JSON Formatter and Validator](devutils:open/json-format)
- [Text Compare](devutils:open/text-compare)
