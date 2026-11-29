# Binary Encodings

## What it does
Converts data between binary-to-text encodings: UTF-8, Hex, Base64, Base64 MIME, Base64URL, Base64URL without padding, Base32, Base58, URL percent, HTML entities, Unicode escapes, Quoted-printable, and a binary string of 0 and 1 digits. It can encode, decode, run a chain of steps, and guess which encoding a text uses. Encoding is a reversible transform and provides no confidentiality.

## When to use it
Use it for encodings that Base64 Encoder/Decoder does not cover, such as Base32, Base58, Quoted-printable, or a binary string, to chain several conversions in one run, or to find out which encoding an unknown string uses.

## How to use it
1. Choose the Algorithm: convert, chain, or auto-detect.
2. For convert, set Encoding and Direction to Encode or Decode.
3. For chain, write the Steps, for example `encode:BASE64, decode:HEX`.
4. Paste the text into the Input editor, or open a file with Open... above the input.
5. Press Run and read the result in the Output tab.

## Inputs
Text typed or pasted into the Input editor, or the bytes of a file opened with Open... above the input. When encoding, the input is the data to encode. When decoding, the input is the encoded text. For auto-detect, the input is the string to identify.

## Options
### Algorithm
Values: convert (default), chain, auto-detect. Default: convert. Shown: always.

convert encodes or decodes with one Encoding. chain runs the Steps in order. auto-detect lists the encodings that could have produced the input, with the rule that matched.

### Direction
Values: Encode, Decode. Default: Encode. Shown: when Algorithm is convert.

Encode turns the input bytes into the encoded text. Decode turns encoded text back into bytes.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes before the operation. Keep Raw unless the input itself is Hex, Base64, or Base32 text that you want decoded first.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes the result as text when it is printable, and as Hex when it is binary, for example after a decode.

### Encoding
Values: UTF_8, HEX, BASE64 (default), BASE64_MIME, BASE64URL, BASE64URL_NO_PADDING, BASE32, BASE58, URL_PERCENT, HTML_ENTITIES, UNICODE_ESCAPE, QUOTED_PRINTABLE, BINARY_STRING. Default: BASE64. Shown: when Algorithm is convert.

The encoding to apply. The list shows the scheme ids.

### Steps
Values: text of the form `direction:encoding` items separated by commas, for example `encode:BASE64, decode:HEX`. Default: empty. Shown: when Algorithm is chain.

The steps run from left to right, and each step reads the output of the one before. At least one step is required. A step that fails stops the chain and Details name the failed step and the position of the first invalid character.

## Output
| Tab | Shows |
|---|---|
| Output | The encoded or decoded result, the result of the last chain step, or the numbered list of candidate encodings for auto-detect. The output is text, or a file when decoded bytes are binary. |
| Preview | Nothing separate. Binary Encodings has no preview. |
| Details | For convert, whether it encoded or decoded and the encoding name. For chain, the number of steps and each step with its result. For auto-detect, the number of matches and each candidate with its rule. When decoding fails, the position and the reason. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. This tool is about encodings, so it generates no IV, nonce, or salt and has no verify operation.

## Using the output
Copy Output copies the result. Save Output writes it to a file. Use as Input moves the output into the Input editor, so you can switch Direction to Decode and get the original back. Send Output To passes the result to Hash, Symmetric Encryption, or Magic Decoder. A pipeline chains several steps. Save the algorithm, encoding, and steps as a Preset.

## Examples
### Text to Base64
Input: `Hello, Dev Utils!` · Options: Algorithm = convert, Direction = Encode, Input encoding = Raw, Encoding = BASE64

Output: `SGVsbG8sIERldiBVdGlscyE=`

[Try this example](devutils:example/text-to-base64)

### Text to Hex
Input: `Hello, Dev Utils!` · Options: Algorithm = convert, Direction = Encode, Input encoding = Raw, Encoding = HEX

Output: the 17 bytes of the text as 34 hexadecimal digits, starting with `4865`.

[Try this example](devutils:example/text-to-hex)

### Detect an encoding
Input: `SGVsbG8sIERldiBVdGlscyE=` · Options: Algorithm = auto-detect

Output: a numbered list of the encodings that fit, with Base64 among them.

[Try this example](devutils:example/detect-encoding)

## Limits and errors
Decoding reports an error with the position of the first character that is not valid in the chosen encoding. A chain with a malformed step, an unknown encoding name, or no steps is rejected with the position of the problem. Auto-detect lists only candidates, so it can match more than one encoding for a short string. Base64 and Base64URL differ in their alphabet and padding, so choose the one the consumer expects.

## Related utilities
- [Base64 Encoder/Decoder](devutils:open/base64)
- [Magic Decoder](devutils:open/magic-decoder)
- [URL Encoder and Decoder](devutils:open/url)
- [Number Base Converter](devutils:open/base-convert)
- [Hash](devutils:open/crypto.hash)
