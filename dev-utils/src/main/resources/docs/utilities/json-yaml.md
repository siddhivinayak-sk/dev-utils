# JSON to YAML Converter

## What it does
Converts JSON to YAML and YAML to JSON. It keeps the order of keys and converts every document of a multi-document YAML input.

## When to use it
Use it to move a configuration between a JSON-based tool and a YAML-based tool, to read a YAML file as JSON, or to write a JSON sample as YAML for a manifest.

## How to use it
1. Choose the Direction: JSON to YAML or YAML to JSON.
2. Paste the input into the Input editor or open a file with Open... above the input.
3. Adjust the options for the direction you chose.
4. Press Run, or turn on Auto-run to convert while you type.
5. Read the result in the Output tab.

## Inputs
Text typed or pasted into the Input editor, or the contents of a file opened with Open... above the input. For JSON to YAML, one JSON value. For YAML to JSON, one YAML document or several documents separated by lines of three dashes.

## Options
### Direction
Values: JSON to YAML, YAML to JSON. Default: JSON to YAML. Shown: always.

Converts JSON input to YAML, or YAML input to JSON.

### JSON indent (0 for compact)
Values: a whole number from 0 to 8. Default: 2. Shown: when Direction is YAML to JSON.

The number of spaces for each nesting level in the JSON output. 0 writes compact JSON.

### Multi-document YAML (top-level array as documents)
Values: on, off. Default: off. Shown: always.

JSON to YAML writes each item of a top-level array as its own YAML document. For YAML to JSON, a single document is written as it is, and several documents are always written as a JSON array; turning this option on also wraps a single document in an array.

### Write YAML document start marker (---)
Values: on, off. Default: off. Shown: when Direction is JSON to YAML.

Starts every YAML document with a `---` line.

## Output
| Tab | Shows |
|---|---|
| Output | The YAML or the JSON, shown with the matching highlighting. The output is text. |
| Preview | Nothing for this utility. |
| Details | Direction and the number of documents. YAML to JSON adds the JSON indent. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input moves the output into the Input editor and switches Direction between JSON to YAML and YAML to JSON, so you can check a round trip. Send Output To passes the output to another utility such as JSON Formatter and Validator or YAML Validator, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### JSON to YAML
Input: `{"service":"api","replicas":3,"ports":[80,443],"env":{"MODE":"prod"}}` · Options: Direction = JSON to YAML

Output: a YAML mapping with the keys `service`, `replicas`, `ports`, and `env` in that order.

[Try this example](devutils:example/json-to-yaml)

### YAML to JSON
Input: a YAML mapping with `service: api`, `replicas: 3`, a `ports` list of 80 and 443, and an `env` mapping with `MODE: prod` · Options: Direction = YAML to JSON, JSON indent (0 for compact) = 2

Output: a JSON object with the same keys in the same order, indented by two spaces.

[Try this example](devutils:example/yaml-to-json)

## Limits and errors
Invalid JSON or YAML is reported with its line and column. Switch Direction when the input is in the other format. YAML merge keys (`<<`) are resolved in the output. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [JSON Formatter and Validator](devutils:open/json-format)
- [YAML Validator](devutils:open/yaml-validate)
- [Text Compare](devutils:open/text-compare)
