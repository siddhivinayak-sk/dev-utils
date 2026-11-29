# Magic Decoder

## What it does
Guesses how a piece of text is encoded, ranks the possible decodings by confidence, applies one, and can keep peeling nested layers. It recognizes Base64, Base64URL, Base32, Hexadecimal, URL percent-encoding, HTML entities, and Unicode escapes. Input that looks like plain text is returned unchanged with a note.

This is a security tool. See the authorized-use notice below.

## When to use it
Use it when you meet an unknown or layered blob in a log, a phishing sample, a payload, or a config value and want to read it without trying each decoder by hand.

## How to use it
1. Paste the text into the Input editor.
2. Leave Decoding to apply on Best candidate, or pick a specific decoding.
3. Turn on Peel nested layers if the text is encoded more than once.
4. Press Run. Auto-run is on by default, so the result updates as you type.
5. Read the decoded text in the Output tab and the ranked guesses in the Preview tab.

Authorized-use notice: because this is a security tool, a banner at the top of the tab reads "Use this tool only on systems and data you are authorized to test." It asks you to work only on data you have permission to analyze. Dismiss hides the banner for this tool. The choice is remembered in later sessions.

## Inputs
Text typed or pasted into the Input editor. The tool reads it with the editor character set.

## Options
### Decoding to apply
Values: Best candidate, Base64, Base64URL, Base32, Hexadecimal, URL percent-encoding, HTML entities, Unicode escapes. Default: Best candidate. Shown: always.

Best candidate uses the decoding with the highest confidence. Choosing a specific decoding forces it, and the run fails with a message if the input cannot be decoded that way.

### Peel nested layers
Values: on, off. Default: off. Shown: always.

Keeps decoding while the result still looks encoded, for example Base64 inside URL encoding. Peeling stops when no confident candidate is left, when a layer repeats an earlier one, when the layer limit is reached, or when the result is binary.

### Maximum layers to peel
Values: a whole number from 1 to 10. Default: 10. Shown: when Peel nested layers is on.

Stops peeling after this many decoding layers. A warning appears when the limit ends the run.

## Output
| Tab | Shows |
|---|---|
| Output | The decoded result of the last layer. It is text, or a file when the decoded bytes are not text. |
| Preview | Two lists: Candidate decodings with their confidence and a short sample, and Applied layers in order. |
| Details | The best candidate, its confidence, the number of candidates and layers, the layers applied, the reason the run stopped, the next candidate if the output still looks encoded, the output kind (text or binary), and the decoded byte count. |
| History | The earlier runs of this tab, each restorable. |

When the decoded data is binary, the output area shows the Binary output panel instead of text. It offers Save As..., Copy as Base64, Copy as Data URI, and Show as Hex for a hex dump of the start of the data. Warnings explain low confidence, a reached layer limit, a repeated layer, or output that still looks encoded.

## Using the output
Copy Output copies decoded text. Save Output writes it to a file, and for binary output use Save As... in the Binary output panel. Use as Input moves the output into the Input editor so you can decode another layer by hand. Send Output To passes the result to a tool such as Hash Generator or Regex Tester, and a pipeline chains several steps. Save the options as a Preset to reuse them.

## Examples
### Decode a Base64 greeting
Input: `SGVsbG8gV29ybGQh` · Options: Decoding to apply = Best candidate, Peel nested layers = off

Output: `Hello World!`

[Try this example](devutils:example/base64-greeting)

### Peel Base64 over hex
Input: `NDg2NTZjNmM2ZjIwNTc2ZjcyNmM2NA==` · Options: Decoding to apply = Best candidate, Peel nested layers = on, Maximum layers to peel = 5

Output: `Hello World` after two layers (Base64, then Hexadecimal).

[Try this example](devutils:example/layered-base64-hex)

## Limits and errors
Confidence is a guess. A result below the minimum confidence carries a low-confidence warning. Short or ambiguous text can match several decodings, so check the Preview tab. Maximum layers to peel accepts 1 to 10. A forced decoding that does not fit the input reports an error that names the decoding.

## Related utilities
- [Base64 Encoder/Decoder](devutils:open/base64)
- [URL Encoder and Decoder](devutils:open/url)
- [Hash Identifier](devutils:open/hash-identifier)
- [Defang and Refang](devutils:open/defang)
