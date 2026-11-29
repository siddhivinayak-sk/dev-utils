# Gzip Compress / Decompress

## What it does
Compresses data with gzip, zlib, or raw deflate and writes it as Base64 text. It also decompresses data in any of the three formats and reports the original size, the compressed size, and the compression ratio.

## When to use it
Use it to check how well a payload compresses, to produce a compressed value that can be pasted into JSON or a header, or to read a value that was compressed and then Base64-encoded or written in hexadecimal.

## How to use it
1. Choose the Direction: Compress or Decompress.
2. Choose the Algorithm that matches the data: gzip, zlib, or Raw deflate.
3. Paste the input into the Input editor or open a file with Open... above the input.
4. When compressing, set the Compression level. When decompressing, set the Compressed input encoding.
5. Press Run and read the result in the Output tab. Auto-run is off by default for this utility.

## Inputs
Text typed or pasted into the Input editor, or the bytes of a file opened with Open... above the input, such as a `.gz` file. When compressing, the input is the data to compress. When decompressing, the input is the compressed data written as Base64 text, hexadecimal text, or raw bytes.

## Options
### Direction
Values: Compress, Decompress. Default: Compress. Shown: always.

Compress turns the input into Base64 text of compressed data. Decompress restores data that was compressed earlier.

### Algorithm
Values: gzip, zlib, Raw deflate. Default: gzip. Shown: always.

The container format. gzip adds a header and a checksum, zlib adds a short header, and Raw deflate has no header.

### Compression level
Values: a whole number from 0 to 9. Default: 6. Shown: when Direction is Compress.

0 stores the data without compression. 9 compresses the most and is the slowest.

### Compressed input encoding
Values: Base64, Hexadecimal, Raw bytes. Default: Base64. Shown: when Direction is Decompress.

How the compressed data is written in the input: Base64 text, hexadecimal text, or raw bytes such as a loaded `.gz` file.

## Output
| Tab | Shows |
|---|---|
| Output | When compressing, the compressed data as Base64 text. When decompressing, the original data; the output is text when the bytes are readable text and a file otherwise. |
| Preview | Nothing for this utility. |
| Details | Algorithm, Compression level (compress only), the original size, the compressed size, and the compression ratio. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file, which is the way to keep decompressed binary data. Use as Input moves the output into the Input editor and switches Direction between Compress and Decompress; the default Compressed input encoding of Base64 matches what Compress writes. Send Output To passes the output to another utility such as Base64 Encoder/Decoder or Hash Generator, and a pipeline chains several steps. Save the options as a Preset to reuse them later.

## Examples
### Compress text
Input: `Dev Utils compresses text. Dev Utils compresses text. Dev Utils compresses text.` · Options: Direction = Compress, Algorithm = gzip, Compression level = 6

Output: Base64 text that starts with `H4sI`, which is the Base64 form of a gzip header. The Details tab shows the original size, the compressed size, and the ratio.

[Try this example](devutils:example/compress-text)

### Decompress Base64 data
Input: `H4sIAAAAAAAEAHNJLVMILcnMKVZIzs8tKEotLk4tVihJrSjRU3AhRwoAWUxOzlAAAAA=` · Options: Direction = Decompress, Algorithm = gzip, Compressed input encoding = Base64

Output: the original text that was compressed.

[Try this example](devutils:example/decompress-base64)

## Limits and errors
When the input is not valid for the chosen Algorithm, the error names the algorithm and suggests another one that can read the data. Invalid Base64 or hexadecimal input is reported with its position. Decompressed data above the output limit is rejected, which protects against decompression bombs; decompress a smaller payload. The ratio shows "not applicable" for empty input. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Base64 Encoder/Decoder](devutils:open/base64)
- [Hash Generator](devutils:open/hash-generator)
- [URL Encoder and Decoder](devutils:open/url)
