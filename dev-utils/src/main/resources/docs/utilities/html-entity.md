# HTML Entity Encoder/Decoder

## What it does
Encodes characters as HTML entity references (named, decimal, or hexadecimal) and decodes entity references back to characters.

## When to use it
Use it to put text that contains `<`, `>`, `&`, or quotes into an HTML page without it being read as markup, to write non-ASCII characters in ASCII-only files, or to read text full of `&amp;` and `&#233;` references.

## How to use it
1. Choose the Mode: Encode to write entities, Decode to read them.
2. Paste the input into the Input editor.
3. When encoding, pick the Entity set and the Characters to encode.
4. Check the Target charset, then press Run, or turn on Auto-run to convert while you type.
5. Read the result in the Output tab.

## Inputs
Text typed or pasted into the Input editor. When decoding, the input is text that contains entity references such as `&lt;`, `&#233;`, or `&#xE9;`.

## Options
### Mode
Values: Encode, Decode. Default: Encode. Shown: always.

Encode turns characters into entity references. Decode turns entity references back into characters. References that are not recognized stay unchanged and raise a warning.

### Entity set
Values: Named (`&amp;`), Decimal (`&#38;`), Hexadecimal (`&#x26;`). Default: Named. Shown: when Mode is Encode.

How an encoded character is written. Named uses the entity name where one exists and falls back to a numeric reference where none does. Decimal and Hexadecimal write every encoded character as a number.

### Characters to encode
Values: Reserved characters, Reserved and all non-ASCII characters. Default: Reserved characters. Shown: when Mode is Encode.

Reserved characters are `& < > " '`, and they are always encoded. Choosing Reserved and all non-ASCII characters also encodes every character above the ASCII range. Characters the Target charset cannot hold are encoded in both cases.

### Target charset
Values: any installed character set. Default: UTF-8. Shown: always.

The character set the result will be stored in. Encode turns characters it cannot hold into entities. Decode warns when a decoded character cannot be represented in it.

## Output
| Tab | Shows |
|---|---|
| Output | The encoded or decoded text, shown with HTML highlighting. The output is text. |
| Preview | Nothing for this utility. |
| Details | Mode, Entity set, Characters to encode, and Target charset. Encode adds the number of entities written and numeric fallbacks. Decode adds the number of entities resolved and unresolved. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input moves the output into the Input editor and switches Mode between Encode and Decode, so you can check a round trip. Send Output To passes the output to another utility such as URL Encoder and Decoder or Escape and Unescape, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Encode markup
Input: `<p class="note">Tom & Jerry's café</p>` · Options: Mode = Encode, Entity set = Named, Characters to encode = Reserved characters

Output: the markup characters `<`, `>`, `&`, `"`, and `'` are replaced by entity references, and `café` stays as written.

[Try this example](devutils:example/encode-markup)

### Decode entities
Input: `&lt;p&gt;Caf&eacute; &amp; cr&egrave;me&lt;/p&gt;` · Options: Mode = Decode

Output: `<p>Café & crème</p>`

[Try this example](devutils:example/decode-entities)

## Limits and errors
Unrecognized references such as `&nosuch;` are left unchanged and counted in a warning. When the input cannot be read in the editor charset, switch the charset to one that can represent every character, such as UTF-8, and run again. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [URL Encoder and Decoder](devutils:open/url)
- [Escape and Unescape](devutils:open/escape)
- [Base64 Encoder/Decoder](devutils:open/base64)
