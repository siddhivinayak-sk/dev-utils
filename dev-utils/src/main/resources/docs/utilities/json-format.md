# JSON Formatter and Validator

## What it does
Pretty-prints or minifies JSON, queries it with a JSONPath expression, and validates it against a JSON Schema. Invalid JSON is reported with its line and column.

## When to use it
Use it to read a minified API response, to shrink a JSON file, to pull a few values out of a large document, or to check a document against a schema before you send it.

## How to use it
1. Paste the JSON into the first editor, captioned JSON, or open a `.json` file.
2. Choose the Mode: Pretty print, Minify, JSONPath query, or Validate against JSON Schema.
3. Set the indent and key order for Pretty print, enter the JSONPath expression for JSONPath query, or paste a JSON Schema into the second editor for Validate against JSON Schema.
4. Press Run, or turn on Auto-run to format while you type.
5. Read the result in the Output tab.

## Inputs
Two editors. The first, captioned JSON, holds a single JSON value. The second, captioned JSON Schema (optional), holds a JSON Schema and is read only in Validate against JSON Schema mode. The other modes ignore it.

## Options
### Mode
Values: Pretty print, Minify, JSONPath query, Validate against JSON Schema. Default: Pretty print. Shown: always.

Pretty print adds line breaks and indentation. Minify removes all optional whitespace. JSONPath query writes the values selected by the expression. Validate against JSON Schema checks the document against the schema in the second editor.

### Indent with
Values: Spaces, Tabs. Default: Spaces. Shown: when Mode is Pretty print or JSONPath query.

Indents nested values with spaces or with tab characters.

### Indent width (spaces)
Values: a whole number from 1 to 8. Default: 2. Shown: when Mode is Pretty print or JSONPath query and Indent with is Spaces.

The number of spaces for each nesting level.

### Sort keys
Values: on, off. Default: off. Shown: when Mode is Pretty print, Minify, or JSONPath query.

Writes the properties of every object in alphabetical order.

### JSONPath expression
Values: a JSONPath expression. Default: `$`. Shown: when Mode is JSONPath query.

The expression that selects values from the input, for example `$.store.book[*].title`. The expression is required.

## Output
| Tab | Shows |
|---|---|
| Output | The formatted or minified JSON, the selected values as JSON, or the schema validation report. The output is text. |
| Preview | Nothing for this utility. |
| Details | Mode, Sort keys, the input length and the output length in characters. JSONPath query adds the expression, whether it is definite, and the number of matches. Validate against JSON Schema adds the schema version, whether the document is valid, and the number of errors. |
| History | The earlier runs of this tab, each restorable. |

A JSONPath expression that matches nothing writes an empty output with a warning. A document that does not match the schema lists each error with its line, column, and location in the document.

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input is not available for this utility. Send Output To passes the output to another utility such as JSON to YAML Converter or Text Compare, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Pretty print
Input: `{"name":"Dev Utils","version":"1.0","tags":["json","format"],"nested":{"b":2,"a":1}}` · Options: Mode = Pretty print, Indent with = Spaces, Indent width (spaces) = 2, Sort keys = off

Output: the same object with one property on each line, nested values indented by two spaces, and the keys in their original order.

[Try this example](devutils:example/pretty-print)

### Query with JSONPath
Input: a `store` object that holds a `book` array with the titles `Dune` and `Emma` · Options: Mode = JSONPath query, JSONPath expression = `$.store.book[*].title`

Output: a JSON array with `"Dune"` and `"Emma"`.

[Try this example](devutils:example/jsonpath-titles)

### Validate against a schema
Input: `{"name":"Ada","age":36}` · Second editor: a schema that requires `name` (a string) and `age` (an integer of at least 0) · Options: Mode = Validate against JSON Schema

Output: `The document is valid against the schema.`

[Try this example](devutils:example/validate-against-schema)

### Minify
Input: a three-line object with `"a": 1` and `"b": [1, 2, 3]` · Options: Mode = Minify

Output: `{"a":1,"b":[1,2,3]}`

[Try this example](devutils:example/minify)

## Limits and errors
Invalid JSON is reported with its line and column, for example for a missing comma, quote, colon, or closing bracket. An empty input is rejected. An invalid JSONPath expression, an empty or invalid schema, or a missing schema in Validate against JSON Schema mode is reported before the run. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [JSON to YAML Converter](devutils:open/json-yaml)
- [YAML Validator](devutils:open/yaml-validate)
- [Text Compare](devutils:open/text-compare)
