# URL Encoder and Decoder

## What it does
Encodes text with percent escapes, decodes percent escapes back to text, splits a query string into name and value pairs, and builds a query string from `name=value` lines.

## When to use it
Use it to make a value safe for a URL, to read an escaped value found in a log or a redirect, to inspect the parameters of a long link, or to assemble a query string without escaping each value by hand.

## How to use it
1. Choose the Mode: Encode, Decode, Parse query string, or Build query string from pairs.
2. Paste the input into the Input editor. For Build query string from pairs, type one `name=value` per line.
3. When encoding, choose the Encoding scope. Keep the Character set that matches the system that will read the result.
4. Press Run, or turn on Auto-run to convert while you type.
5. Read the result in the Output tab. Parse and build modes also fill the Preview tab.

## Inputs
Text typed or pasted into the Input editor. For Encode, the text to escape. For Decode, text that contains percent escapes. For Parse query string, a full URL or a bare query string; only the part after `?` and before `#` is read, and a URL without a query yields no pairs. For Build query string from pairs, one `name=value` per line; blank lines are skipped and a line without `=` becomes a name with an empty value.

## Options
### Mode
Values: Encode, Decode, Parse query string, Build query string from pairs. Default: Encode. Shown: always.

Encode turns characters into percent escapes. Decode turns percent escapes back into characters and reads `+` as a space. Parse query string splits the query into decoded name and value pairs, one `name=value` per line. Build query string from pairs encodes each name and value and joins the pairs with `&`.

### Encoding scope
Values: URL component, Full URL. Default: URL component. Shown: when Mode is Encode.

URL component escapes every reserved character. Full URL keeps the characters that give a URL its structure (`: / ? # [ ] @ ! $ & ' ( ) * + , ; =`) and escapes the rest. Decoding ignores the scope, so the option is hidden for the other modes.

### Character set
Values: any installed character set. Default: UTF-8. Shown: always.

The character set that turns characters into bytes for the percent escapes, and bytes back into characters. Select the one the receiving system used when you decode text escaped elsewhere.

## Output
| Tab | Shows |
|---|---|
| Output | The encoded text, the decoded text, the `name=value` lines of the parsed pairs, or the built query string. The output is text. |
| Preview | A table of name and value pairs in Parse query string and Build query string from pairs modes. Empty in the other modes. |
| Details | Mode, Encoding scope (Encode only), Character set, and Name and value pairs (the number of pairs, in parse and build modes). |
| History | The earlier runs of this tab, each restorable. |

Parse query string reports a warning when the input holds no query parameters.

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input moves the output into the Input editor and switches Mode between Encode and Decode, so you can check a round trip; it has no reverse for the parse and build modes. Send Output To passes the output to another utility such as Base64 Encoder/Decoder or JSON Formatter and Validator, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Encode a URL component
Input: `name=Jane Doe&city=São Paulo` · Options: Mode = Encode, Encoding scope = URL component

Output: `name%3DJane%20Doe%26city%3DS%C3%A3o%20Paulo`

[Try this example](devutils:example/encode-component)

### Decode a URL component
Input: `name%3DJane%20Doe%26city%3DS%C3%A3o%20Paulo` · Options: Mode = Decode

Output: `name=Jane Doe&city=São Paulo`

[Try this example](devutils:example/decode-component)

### Parse a URL
Input: `https://example.com:8443/search?q=dev+utils&page=2#results` · Options: Mode = Parse query string

Output: two lines, `q=dev utils` and `page=2`. The Preview tab shows the same pairs as a table.

[Try this example](devutils:example/parse-url)

## Limits and errors
An incomplete percent escape, or a character that is not a hexadecimal digit after `%`, is reported with its line and column. Write a literal percent sign as `%25`. If the input contains characters the chosen Character set cannot hold, the run fails and asks for a character set that can represent them. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Base64 Encoder/Decoder](devutils:open/base64)
- [HTML Entity Encoder/Decoder](devutils:open/html-entity)
- [Escape and Unescape](devutils:open/escape)
