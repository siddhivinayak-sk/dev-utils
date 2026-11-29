# Random Bytes and Keys

## What it does
Generates cryptographically secure random values from the system secure random source: raw random bytes in several encodings, version 4 and version 7 UUIDs, and passwords built from the character classes you choose. You can generate many values in one run.

## When to use it
Use it to make a nonce, IV, salt, or secret for the other crypto tools, a token or an API secret, a batch of UUIDs, or a password. For a proper key pair or a key in a standard format, use the Key Generator instead.

## How to use it
1. Choose the Algorithm: random-bytes, uuid-v4, uuid-v7, or password.
2. For random-bytes, set Length (bytes) and the Output encoding that fits where you will paste the value, for example Hex for an IV field.
3. For a password, set Length (bytes), which counts characters for a password, and turn the character classes on or off.
4. Set Number of values to get several results, one per line.
5. Press Run and copy the result. Press Run again for fresh values.

## Inputs
There is no input. Random Bytes and Keys has no Input editor, no key, and no direction.

## Options
### Algorithm
Values: random-bytes (default), uuid-v4, uuid-v7, password. Default: random-bytes. Shown: always.

random-bytes writes raw random bytes. uuid-v4 writes random UUIDs. uuid-v7 writes time-ordered UUIDs. password writes random passwords.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32 for the tool option, and HEX, BASE64, BASE64URL, BASE32, BASE58, BINARY_STRING for the random-bytes option. Defaults: Automatic for the tool option, HEX for the random-bytes option. Shown: the tool option always, and the random-bytes option when Algorithm is random-bytes.

Two options carry this label. The one for random-bytes sets how each random value is written, and its default is HEX. The tool option re-encodes the finished text, so keep it on Automatic, which writes the text as it is.

### Length (bytes)
Values: a whole number. Default: 32. Shown: when Algorithm is random-bytes or password.

For random-bytes, the number of bytes in each value, from 1 to 65536. For password, the number of characters in each password, from 8 to 256, even though the label says bytes.

### Number of values
Values: a whole number from 1 to 1000. Default: 1. Shown: always.

How many values one run produces.

### Lowercase letters
Values: on, off. Default: on. Shown: when Algorithm is password.

Includes a to z in the password.

### Uppercase letters
Values: on, off. Default: on. Shown: when Algorithm is password.

Includes A to Z in the password.

### Digits
Values: on, off. Default: on. Shown: when Algorithm is password.

Includes 0 to 9 in the password.

### Symbols
Values: on, off. Default: on. Shown: when Algorithm is password.

Includes punctuation characters in the password.

## Output
| Tab | Shows |
|---|---|
| Output | The generated values, one per line, in the chosen encoding. The output is text. |
| Preview | Nothing separate. Random Bytes and Keys has no preview. |
| Details | The number of values and the algorithm id. For random-bytes, the bytes per value, the encoding, and the total bytes. For UUIDs, the version. For a password, the length, the size of the character pool, the entropy in bits, and the character classes used. |
| History | The earlier runs of this tab, each restorable. Treat the history of this tab as secret, because it holds generated values. |

Output encoding values for the random-bytes option are Hex, Base64, Base64 URL-safe, Base32, Base58, and a binary string. Random Bytes and Keys does not use an IV, nonce, or salt itself. Its output is how you make one: generate bytes of the length the other tool needs, for example 12 bytes for an AES-GCM nonce or 16 bytes for a salt, and paste the Hex or Base64 text into that tool with the matching Byte parameter encoding. Most tools generate an empty IV, nonce, or salt for you, so you only need this for a fixed value.

## Using the output
Copy Output copies the values. Save Output writes them to a file. Send Output To passes the value to Symmetric Encryption, Key Derivation, or MAC as a key or parameter, and a pipeline chains several steps. Save the algorithm and lengths as a Preset to repeat a recipe. Copy a value that you need before you press Run again, because each run makes new values.

## Examples
### 32 random bytes as Hex
Options: Algorithm = random-bytes, Length (bytes) = 32, Output encoding = HEX

Output: 64 hexadecimal digits that differ on every run.

[Try this example](devutils:example/random-bytes-hex)

### Three version 4 UUIDs
Options: Algorithm = uuid-v4, Number of values = 3

Output: three UUIDs, one per line, in the form `xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx`.

[Try this example](devutils:example/uuid-v4)

### A 24-character password
Options: Algorithm = password, Length (bytes) = 24, Lowercase letters, Uppercase letters, Digits, and Symbols all on

Output: one password of 24 characters.

[Try this example](devutils:example/password)

## Limits and errors
Length accepts 1 to 65536 for random-bytes and 8 to 256 for password, and Number of values accepts 1 to 1000. A value outside the range is rejected with a message that names the limit. A password needs at least one character class turned on, and a length at least as large as the number of classes. Values come from a secure random source, so do not replace them with counters or timestamps. Treat generated keys and passwords as secrets and store them safely.

## Related utilities
- [Key Generator](devutils:open/crypto.keygen)
- [Password Generator](devutils:open/password)
- [UUID Generator](devutils:open/uuid)
- [Symmetric Encryption](devutils:open/crypto.symmetric)
- [Key Derivation](devutils:open/crypto.kdf)
