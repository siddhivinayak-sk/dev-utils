# Hash

## What it does
Computes one cryptographic digest or checksum of text or a file with any supported hash algorithm. A hash maps any input to a fixed-size value that is practical to recompute and verify but infeasible to reverse. The algorithm list covers the SHA-1, SHA-2, SHA-3, Keccak, BLAKE2, BLAKE3, RIPEMD, Whirlpool, Tiger, SM3, Streebog and GOST digests, the extendable-output functions SHAKE128, SHAKE256 and BLAKE3, and the checksums CRC-16, CRC-32, CRC-32C and Adler-32.

## When to use it
Use it when you need one digest from the full algorithm list, with a choice of input and output encodings. Use Hash Generator to compute several digests of the same input at once, and File Checksum to compare a file against a published checksum.

## How to use it
1. Choose the Algorithm.
2. Type or paste the message into the Input editor, or open a file with Open... above the input.
3. Set Input encoding if the input is Hex, Base64, or Base32 text instead of plain text.
4. For SHAKE128, SHAKE256, or BLAKE3, set Output length (bytes).
5. Choose the Output encoding, or leave it on Automatic to get Hex.
6. Press Run and copy the digest from the Output tab.

## Inputs
Text typed or pasted into the Input editor, or the bytes of a file opened with Open... above the input. The text is converted to bytes as the Input encoding says. This tool has no key, no direction, and no IV, nonce, or salt: the same input always gives the same digest.

## Options
### Algorithm
Values: SHA-256 (default), SHA-1, SHA-224, SHA-384, SHA-512, SHA3-256, SHA3-512, and the other digests, extendable-output functions, and checksums named under What it does. Default: SHA-256. Shown: always.

Selects the hash function. The list shows the algorithm ids, for example `SHA-256` or `BLAKE2B-512`. MD2, MD4, MD5, SHA-1, and RIPEMD-128 are insecure, and the checksums are for error detection only, so none of them should protect against tampering.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Raw uses the text as typed. The other values decode the text first, so choose Hex when the input is a hexadecimal string.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the digest bytes are written. Automatic writes Hex. Raw writes the bytes without encoding, which is rarely readable for a digest.

### Output length (bytes)
Values: a whole number from 1 to 1024. Default: 32. Shown: when Algorithm is SHAKE128, SHAKE256, or BLAKE3.

The number of digest bytes an extendable-output function produces. A longer output is not stronger than the function's security level.

## Output
| Tab | Shows |
|---|---|
| Output | The digest in the chosen output encoding. The output is text. |
| Preview | Nothing separate. Hash has no preview. |
| Details | The algorithm id and the output encoding used for the run. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. Hash has no generated IV, nonce, or salt.

## Using the output
Copy Output copies the digest to the clipboard. Save Output writes it to a file. Use as Input moves the digest into the Input editor. Send Output To passes it to another utility such as Hash Identifier or Base64 Encoder/Decoder, and a pipeline chains several steps. Save the options as a Preset to reuse the algorithm and encodings.

## Examples
### SHA-256 of a short text
Input: `hello world` · Options: Algorithm = SHA-256, Input encoding = Raw, Output encoding = Hex

Output: `b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9`

[Try this example](devutils:example/sha256-text)

### SHAKE128 with a 16-byte output
Input: `hello world` · Options: Algorithm = SHAKE128, Output length (bytes) = 16, Output encoding = Hex

Output: 32 hexadecimal digits, the first 16 bytes of the SHAKE128 stream.

[Try this example](devutils:example/shake128-16-bytes)

## Limits and errors
Output length (bytes) accepts 1 to 1024 and the run fails with a message that names the limit when the value is outside that range. An input that is not valid in the chosen Input encoding is rejected with a message on the Input editor. Hash has no verify operation, so it never shows the Valid or Invalid banner. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Hash Generator](devutils:open/hash-generator)
- [File Checksum](devutils:open/checksum)
- [Hash Identifier](devutils:open/hash-identifier)
- [MAC](devutils:open/crypto.mac)
