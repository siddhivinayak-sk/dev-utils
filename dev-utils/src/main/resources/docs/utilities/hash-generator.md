# Hash Generator

## What it does
Computes several message digests, extendable-output values (such as SHAKE128 and SHAKE256), and HMACs of text or a file at once and shows them side by side.

## When to use it
Use it to compare digests of the same input, to produce a keyed HMAC for an API signature, or to check a hash value you were given. To verify a download against a published checksum, use File Checksum.

## How to use it
1. Paste text into the Input editor, or open a file with Open... above the input.
2. In Algorithms, select one or more algorithms. SHA-256 is selected by default.
3. To compute an HMAC, turn on HMAC, enter the HMAC key, and choose its HMAC key encoding.
4. Choose the Representation.
5. Press Run. This utility does not auto-run.
6. Read one result per algorithm in the Output tab.

## Inputs
Text typed into the Input editor, or the bytes of a file opened with Open... above the input.

## Options
### Algorithms
Values: any of the listed hash algorithms. You can select several. Default: SHA-256. Shown: always.

Each selected algorithm produces one result line. With one algorithm the output is the bare value. With several, each line starts with the algorithm name.

### XOF output length (bytes)
Values: a whole number of bytes. Default: set by the algorithm list. Shown: when an extendable-output algorithm such as SHAKE128 or SHAKE256 is selected and HMAC is off.

Number of output bytes for extendable-output functions.

### HMAC
Values: on, off. Default: off. Shown: always.

Computes a keyed HMAC with each selected algorithm instead of a plain digest. Algorithms without an HMAC variant are skipped and listed in a warning. If none of the selected algorithms has one, the run fails.

### HMAC key
Values: the secret key text. Default: empty. Shown: when HMAC is on.

The key is not saved with the session. An empty key produces a warning.

### HMAC key encoding
Values: UTF-8 text, Hexadecimal, Base64, Base64URL, Base32. Default: UTF-8 text. Shown: when HMAC is on.

How the key text is turned into bytes. A key that is not valid in the chosen encoding is read in the first encoding it is valid in (hexadecimal, Base64URL, Base64, Base32, or else as text), and a warning names the encoding used.

### Representation
Values: Hex (lowercase), Hex (uppercase), Base64. Default: Hex (lowercase). Shown: always.

How the hash bytes are written in the output.

## Output
| Tab | Shows |
|---|---|
| Output | The hash value, or one line per algorithm as `<algorithm>  <value>`. The output is text. |
| Preview | A table of algorithm and value. |
| Details | Mode (digest or HMAC), Algorithms, Output representation, Input size, Processed as a stream, Streaming threshold, Output length (bytes) for extendable-output algorithms, Skipped algorithms, and one Result entry per algorithm. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the values. Save Output writes them to a file. Use as Input moves the output into the Input editor. Send Output To passes the values to another utility such as Hash Identifier or Base64 Encoder/Decoder, and a pipeline chains several steps. Save the algorithm selection and HMAC settings as a Preset; the HMAC key is a secret and is stored per Master Password. Large inputs are processed as a stream and show progress.

## Examples
### SHA-256 and SHA-512
Input: `hello world` · Options: Algorithms = SHA-256, SHA-512, HMAC = off, Representation = Hex (lowercase)

Output: two lines, one for SHA-256 and one for SHA-512.

[Try this example](devutils:example/sha-family)

### HMAC-SHA256
Input: `The quick brown fox` · Options: Algorithms = SHA-256, HMAC = on, HMAC key = `secret`, HMAC key encoding = UTF-8 text, Representation = Hex (lowercase)

Output: the HMAC-SHA256 value as lowercase hex.

[Try this example](devutils:example/hmac-sha256)

## Limits and errors
At least one algorithm must be selected, and every name must be a known algorithm. XOF output length must be within the range shown for the option. A key that is invalid for its encoding is reported on HMAC key. A run can be cancelled while it works on a large input.

## Related utilities
- [File Checksum](devutils:open/checksum)
- [Hash Identifier](devutils:open/hash-identifier)
- [Base64 Encoder/Decoder](devutils:open/base64)
