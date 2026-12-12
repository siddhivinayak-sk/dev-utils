# JSON, YAML, TOML and XML Converter

## What it does
Converts JSON and YAML in both directions, converts JSON or YAML to and from TOML, and converts all three to and from typed or conventional XML. JSON/YAML conversion keeps the order of keys and converts every document of a multi-document YAML input.

## When to use it
Use it to move a configuration between a JSON-based tool and a YAML-based tool, to read a YAML file as JSON, or to write a JSON sample as YAML for a manifest.

## How to use it
1. Choose the source and output formats under Direction.
2. Paste the input into the Input editor or open a file with Open... above the input.
3. Adjust the options for the direction you chose.
4. Press Run, or turn on Auto-run to convert while you type.
5. Read the result in the Output tab.

## Inputs
Text typed or pasted into the Input editor, or the contents of a file opened with Open... above the input. For JSON to YAML, one JSON value. For YAML to JSON, one YAML document or several documents separated by lines of three dashes. TOML conversions require a root object or mapping and exactly one YAML document.

## Options
### Direction
Values: JSON to YAML, YAML to JSON, JSON to TOML, TOML to JSON, YAML to TOML, TOML to YAML, JSON to XML, XML to JSON, YAML to XML, XML to YAML, TOML to XML, XML to TOML. Default: JSON to YAML. Shown: always.

Selects the input and output formats.

### XML mapping
Values: Typed, Conventional. Default: Typed. Shown for XML conversions.

Typed preserves JSON value types in the XPath Functions vocabulary. Conventional maps ordinary XML elements to properties, attributes to `@name`, text to strings or `#text`, and consecutive repeated child elements to arrays. The root must be a single property. Qualified names and `@xmlns` declarations are supported; attributes must be scalar. For example, `<book id="1"><title>A</title><title>B</title></book>` maps to `{"book":{"@id":"1","title":["A","B"]}}`.

### Preserve XML comments
Values: on, off. Default: off. Shown: for conventional XML input.

Preserves XML comments as ordered entries in the converted data. See the conventional XML mapping details below.

### Preserve XML CDATA sections
Values: on, off. Default: off. Shown: for conventional XML input.

Preserves CDATA sections as ordered entries in the converted data.

### JSON indent (0 for compact)
Values: a whole number from 0 to 8. Default: 2. Shown: when the output is JSON.

The number of spaces for each nesting level in the JSON output. 0 writes compact JSON.

### Multi-document YAML (top-level array as documents)
Values: on, off. Default: off. Shown: for JSON/YAML conversion.

JSON to YAML writes each item of a top-level array as its own YAML document. For YAML to JSON, a single document is written as it is, and several documents are always written as a JSON array; turning this option on also wraps a single document in an array.

### Write YAML document start marker (---)
Values: on, off. Default: off. Shown: when Direction is JSON to YAML.

Starts every YAML document with a `---` line.

## Output
| Tab | Shows |
|---|---|
| Output | The converted text. JSON, YAML and XML use matching highlighting; TOML is plain text. |
| Preview | Nothing for this utility. |
| Details | Direction and the number of documents. YAML to JSON adds the JSON indent. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input moves the output into the Input editor and switches to the reverse Direction. Send Output To passes the output to another utility such as JSON Formatter and Validator or YAML Validator, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### JSON to YAML
Input: `{"service":"api","replicas":3,"ports":[80,443],"env":{"MODE":"prod"}}` · Options: Direction = JSON to YAML

Output: a YAML mapping with the keys `service`, `replicas`, `ports`, and `env` in that order.

[Try this example](devutils:example/json-to-yaml)

### YAML to JSON
Input: a YAML mapping with `service: api`, `replicas: 3`, a `ports` list of 80 and 443, and an `env` mapping with `MODE: prod` · Options: Direction = YAML to JSON, JSON indent (0 for compact) = 2

Output: a JSON object with the same keys in the same order, indented by two spaces.

[Try this example](devutils:example/yaml-to-json)

### JSON to TOML
Input: `{"service":"api","ports":[80,443],"settings":{"enabled":true}}`.

[Try this example](devutils:example/json-to-toml)

### TOML to YAML
Input: a TOML document containing a `service`, a `ports` array and a `settings` table.

[Try this example](devutils:example/toml-to-yaml)

### JSON to typed XML
Input: `{"service":"api","ports":[80,443]}`. The output uses `map`, `array`, `string` and `number` elements in the XPath Functions namespace.

[Try this example](devutils:example/json-to-xml)

## Limits and errors
Invalid input is rejected. Switch Direction when the input is in the other format. YAML merge keys (`<<`) are resolved in the output. Inputs are limited to 10 Mi code points; TOML conversions also limit nesting to 64.

TOML has no null value and requires a table at the root. Converting to TOML rejects nulls, non-object roots, multiple YAML documents, integers outside the signed 64-bit range, non-finite floats and decimal values that change when converted to a 64-bit float and back to its shortest decimal representation. Other unsupported values and unpaired Unicode surrogates are rejected. TOML output is checked by parsing it back before it is returned.

TOML dates and times become strings when converted to JSON or YAML; converting them back does not restore their TOML type. Floating-point negative zero may lose its sign. YAML keys are represented as strings and anchors are expanded. Comments, formatting and YAML tags are not retained. These conversions do not preserve source structure or guarantee a lossless textual round trip.

Typed XML conversion is limited to 1 MiB input and output, 64 levels and 5,000 values, with the XML parser's 10,000-node limit. It uses elements `map`, `array`, `string`, `number`, `boolean` and `null` in `http://www.w3.org/2005/xpath-functions`; entries of a map have a `key` attribute. The `escaped` and `escaped-key` attributes preserve JSON escapes when values or keys cannot be represented directly in XML. Arbitrary XML requires the conventional mapping. XML DTDs and external resources, duplicate keys, invalid escapes and unpaired surrogates are rejected. YAML input must contain exactly one document. TOML dates and times become strings, and TOML's normal root and value restrictions still apply. The selected character encoding must represent the output.

Conventional XML has the same size, depth and node limits. For mixed text and elements or non-contiguous repetitions such as `<a/><b/><a/>`, an element uses `#content`: an ordered array of single-property objects, each containing `#text` or an element name and its value. For example, `<p>Hello <b>world</b>!</p>` maps to `{"p":{"#content":[{"#text":"Hello "},{"b":"world"},{"#text":"!"}]}}`. Whitespace inside an ordered sequence is retained. Do not combine `#content` with `#text` or ordinary child properties in the same element.

Processing instructions use `{"#pi":{"target":"name","data":"value"}}` inside `#content`. If an instruction occurs before or after the root, `#document` contains an ordered array with exactly one root-element object and any surrounding `#pi` entries. Instruction data with carriage returns or leading XML whitespace is rejected rather than normalized. Instructions are not executed here, but other programs may process them when opening the exported XML.

For conventional XML input, enable **Preserve XML comments** to represent comments as `{"#comment":"text"}` entries in `#content` or `#document`, preserving their position. Data-to-XML conversion accepts these entries regardless of the option. Comment data must not contain `--` or carriage returns or end with `-`. The option is off by default; comments native to JSON, YAML and TOML are not preserved.

Enable **Preserve XML CDATA sections** to represent each CDATA section as `{"#cdata":"text"}` within `#content`. Data-to-XML conversion accepts these entries regardless of the option. CDATA data must not contain `]]>` or carriage returns; XML normalizes literal line endings when parsing. The option is off by default.

Conventional XML rejects nulls, empty or nested arrays, invalid or undeclared names, invalid processing instructions or comments, and attributes containing tabs or line breaks. XML scalar values become strings; numeric and boolean types, singleton arrays, empty objects, formatting, indentation whitespace outside ordered sequences and other lexical distinctions are not retained. XML comments and CDATA boundaries are discarded unless explicitly enabled. Empty elements are represented as empty strings when they have no attributes. These conversions do not guarantee round trips. Namespace prefixes must have corresponding namespace declarations in scope.

## Related utilities
- [JSON Formatter and Validator](devutils:open/json-format)
- [YAML Validator](devutils:open/yaml-validate)
- [Text Compare](devutils:open/text-compare)
