# Base64 Encoder/Decoder

## What it does
Converts text or a file to Base64 and converts Base64 back to the original bytes. It supports the Standard, URL-safe, and MIME variants, optional line wrapping, and `data:` URIs.

## When to use it
Use it to embed binary data in JSON, XML, HTML, or CSS, to read a Base64 value found in a log or a header, or to prepare a value for a URL-safe context.

## How to use it
1. Choose the Mode: Encode to produce Base64, Decode to read Base64.
2. Paste the input into the Input editor or open a file with Open... above the input.
3. Pick the Variant that matches the system that will read the result.
4. Press Run, or turn on Auto-run to convert while you type.
5. Read the result in the Output tab.

## Inputs
Text typed or pasted into the Input editor, or the bytes of a file opened with Open... above the input. When decoding, the input is Base64 text; whitespace and line breaks are ignored.

## Options
### Mode
Values: Encode, Decode. Default: Encode. Shown: always.

Encode turns text or a file into Base64. Decode turns Base64 back into the original bytes.

### Variant
Values: Standard, Standard without padding, URL-safe, URL-safe without padding, MIME. Default: Standard. Shown: always.

Selects the alphabet and padding. URL-safe uses `-` and `_` instead of `+` and `/`. MIME wraps lines at 76 characters.

### Wrap lines
Values: on, off. Default: off. Shown: when Mode is Encode.

Splits the encoded output into lines of a fixed width.

### Line width
Values: a whole number of characters. Default: 76. Shown: when Wrap lines is on.

The number of characters on each line of the encoded output.

### Line separator
Values: CRLF (Windows), LF (Linux, macOS), CR (classic Mac OS). Default: CRLF. Shown: when Wrap lines is on.

The characters written between the lines of the encoded output.

### Input character set
Values: any installed character set. Default: UTF-8. Shown: when Mode is Encode.

The character set used to turn the input text into bytes before encoding.

### Output character set
Values: any installed character set. Default: UTF-8. Shown: when Mode is Decode.

The character set used to read the decoded bytes as text.

### Wrap as data URI
Values: on, off. Default: off. Shown: when Mode is Encode.

Writes the output as `data:<type>;base64,...` so it can be pasted into HTML or CSS. Line wrapping is not applied.

## Output
| Tab | Shows |
|---|---|
| Output | The Base64 text when encoding, or the decoded text when decoding. The output is text. |
| Preview | An image preview when the decoded bytes are an image. |
| Details | The mode and variant used for the run, the input bytes and output characters when encoding, the decoded bytes when decoding, and the MIME type and image size when the data is an image. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input moves the output into the Input editor so you can run the reverse operation. Send Output To passes the output to another utility such as URL Encoder and Decoder or Hash Generator, and a pipeline chains several steps. Save the options as a Preset to reuse them later.

## Examples
### Encode text
Input: `Hello, Dev Utils!` · Options: Mode = Encode, Variant = Standard

Output: `SGVsbG8sIERldiBVdGlscyE=`

[Try this example](devutils:example/encode-text)

### Decode Base64 text
Input: `SGVsbG8sIERldiBVdGlscyE=` · Options: Mode = Decode, Variant = Standard

Output: `Hello, Dev Utils!`

[Try this example](devutils:example/decode-text)

### URL-safe encoding without padding
Input: `subjects?_d=>>>~` · Options: Mode = Encode, Variant = URL-safe without padding

[Try this example](devutils:example/encode-url-safe)

## Limits and errors
Decoding reports an error when the input contains characters outside the chosen variant's alphabet or has invalid padding. Line width accepts 4 to 1024 characters. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [URL Encoder and Decoder](devutils:open/url)
- [Gzip Compressor](devutils:open/gzip)
- [Hash Generator](devutils:open/hash-generator)
