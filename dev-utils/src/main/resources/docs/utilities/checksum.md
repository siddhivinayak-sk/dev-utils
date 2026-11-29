# File Checksum

## What it does
Computes CRC-32, CRC-32C, MD5, SHA-1, SHA-224, SHA-256, SHA-384, and SHA-512 checksums of text or a file, and compares them with a checksum you paste from a download page.

## When to use it
Use it to verify a downloaded file against a published checksum, or to get one or more checksums of a file or text. For several digests, extendable-output functions, or HMACs, use Hash Generator instead.

## How to use it
1. Open the file with Open... above the input, or paste text into the Input editor.
2. Select the algorithms to compute. SHA-256 is selected by default.
3. Choose the Representation that matches the published value.
4. To verify a download, paste the published value into Expected checksum.
5. Press Run. This utility does not auto-run, so large files are only read when you ask.
6. Read the checksums and the MATCH or MISMATCH line in the Output tab.

## Inputs
Text typed into the Input editor, or the bytes of a file opened with Open... above the input. Text is hashed as the bytes of the editor's character set.

## Options
### CRC-32
Values: on, off. Default: off. Shown: always.

Computes the CRC-32 checksum (4 bytes).

### CRC-32C
Values: on, off. Default: off. Shown: always.

Computes the CRC-32C (Castagnoli) checksum (4 bytes).

### MD5
Values: on, off. Default: off. Shown: always.

Computes the MD5 digest (16 bytes). MD5 is not safe against deliberate tampering.

### SHA-1
Values: on, off. Default: off. Shown: always.

Computes the SHA-1 digest (20 bytes). SHA-1 is not safe against deliberate tampering.

### SHA-224
Values: on, off. Default: off. Shown: always.

Computes the SHA-224 digest (28 bytes).

### SHA-256
Values: on, off. Default: on. Shown: always.

Computes the SHA-256 digest (32 bytes).

### SHA-384
Values: on, off. Default: off. Shown: always.

Computes the SHA-384 digest (48 bytes).

### SHA-512
Values: on, off. Default: off. Shown: always.

Computes the SHA-512 digest (64 bytes).

### Representation
Values: Hex (lowercase), Hex (uppercase), Base64. Default: Hex (lowercase). Shown: always.

How the checksum bytes are written in the output.

### Expected checksum
Values: hexadecimal digits or padded Base64 text. Default: empty. Shown: always.

The published value to compare with. Hex is compared without regard to case; Base64 is compared exactly. The value is checked against every selected algorithm, so the Representation option does not affect the comparison.

## Output
| Tab | Shows |
|---|---|
| Output | One line per selected algorithm, `<algorithm>: <checksum>`, and when Expected checksum is filled in, a final line `Expected value: MATCH (<algorithms>)` or `Expected value: MISMATCH`. The output is text. |
| Preview | A table with the input size, representation, each checksum, each comparison, and the overall verification. |
| Details | Input size, Representation, Algorithms, one entry per algorithm, and with an expected value: Expected checksum, Verification, Matching algorithms, Algorithms matching the expected length, and one verification entry per algorithm. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the checksum lines. Save Output writes them to a file, for example a `.sha256` file. Use as Input moves the output into the Input editor. Send Output To passes it to another utility, and a pipeline chains several steps. Save the algorithm selection as a Preset to reuse it. Large inputs show progress while they are read.

## Examples
### Several checksums of a text
Input: `hello world` · Options: SHA-256 = on, MD5 = on, CRC-32 = on, Representation = Hex (lowercase)

Output: one line each for CRC-32, MD5, and SHA-256. The SHA-256 line is `b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9`.

[Try this example](devutils:example/text-digests)

### Verify a SHA-256 checksum
Input: `hello world` · Options: SHA-256 = on, Representation = Hex (lowercase), Expected checksum = `b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9`

Output: the SHA-256 line followed by `Expected value: MATCH (SHA-256)`.

[Try this example](devutils:example/verify-sha256)

## Limits and errors
At least one algorithm must be selected. Expected checksum must be hexadecimal or padded Base64, otherwise it is reported as invalid. On a mismatch a warning is shown, and when the expected value has the length of an algorithm you did not select, the warning names that algorithm. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Hash Generator](devutils:open/hash-generator)
- [Hash Identifier](devutils:open/hash-identifier)
- [Base64 Encoder/Decoder](devutils:open/base64)
