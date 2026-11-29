# Key Derivation

## What it does
Derives key material of a chosen length from a secret or password with HKDF (SHA-256, SHA-384, or SHA-512) or PBKDF2 (HMAC-SHA1, HMAC-SHA256, or HMAC-SHA512). One secret can yield separate keys for separate uses.

## When to use it
Use HKDF to expand a strong secret, such as a key agreement result, into one or more keys. Use PBKDF2 to turn a password into a key, for example to reproduce a key that another system derived.

## How to use it
1. Choose the Algorithm.
2. Type the input secret or password into the Input editor.
3. Enter the Salt, or leave it empty to let PBKDF2 generate one. For HKDF, add Info if the protocol defines a context string.
4. Set Output length (bytes) and, for PBKDF2, Iterations.
5. Set Byte parameter encoding to match how you write the Salt and Info.
6. Press Run and copy the derived key from the Output tab.

## Inputs
The secret or password in the Input editor. It is Sensitive input, so it is never written to the saved session, the log, or error notices. This tool has no Key field and no direction.

## Options
### Algorithm
Values: HKDF-SHA256 (default), HKDF-SHA384, HKDF-SHA512, PBKDF2-HMAC-SHA1, PBKDF2-HMAC-SHA256, PBKDF2-HMAC-SHA512. Default: HKDF-SHA256. Shown: always.

Selects the function. PBKDF2 with SHA-1 is legacy.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Keep Raw for a typed password.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the derived bytes are written. Automatic writes Hex.

### Salt
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: always.

A non-secret random value. For PBKDF2, an empty Salt makes the tool generate 16 random bytes and report them in Details. For HKDF the salt is optional, and an empty Salt means no salt. Use a unique salt for every derivation, because reusing one links the derived keys.

### Info
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: when Algorithm is HKDF-SHA256, HKDF-SHA384, or HKDF-SHA512.

Optional context and application information that binds the derived key to its purpose.

### Iterations
Values: a whole number of 1 or more. Default: 600000. Shown: when Algorithm is PBKDF2-HMAC-SHA1, PBKDF2-HMAC-SHA256, or PBKDF2-HMAC-SHA512.

The number of hashing rounds. Use a high count for low-entropy passwords.

### Output length (bytes)
Values: a whole number. Default: 32. Shown: always.

The length of the derived key in bytes. PBKDF2 allows 1 to 1024 bytes. HKDF allows up to 255 times the digest size, for example 8160 bytes for SHA-256.

### Byte parameter encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Hex. Shown: always.

How the Salt and Info text are read.

## Output
| Tab | Shows |
|---|---|
| Output | The derived key in the chosen output encoding. The output is text. |
| Preview | Nothing separate. Key Derivation has no preview. |
| Details | The algorithm id, the output size, and for PBKDF2 or a supplied salt the Salt in hex. When the salt was generated, Details also lists it under Generated automatically. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. The output holds only the derived key. When PBKDF2 generates the salt, it appears only in Details, with the Output layout note "derived key only; the salt is shown in Details and is needed to derive the same key again". Copy the salt from Details and keep it, because you need it to derive the same key again.

## Using the output
Copy Output copies the derived key. Save Output writes it to a file. Send Output To passes it to a utility that uses a key, such as Symmetric Encryption, where you set Key encoding to match the output encoding. A pipeline chains several steps. Save the algorithm and parameters as a Preset, but do not save a real salt and secret together in a shared Preset.

## Examples
### HKDF-SHA256 with salt and info
Input: `input key material` · Options: Algorithm = HKDF-SHA256, Salt = `000102030405060708090a0b0c`, Info = `f0f1f2f3f4f5f6f7f8f9`, Byte parameter encoding = Hex, Output length (bytes) = 32, Output encoding = Hex

Output: 64 hexadecimal digits, the 32-byte derived key.

[Try this example](devutils:example/hkdf-sha256)

### PBKDF2-HMAC-SHA256 with a fixed salt
Input: `correct horse battery staple` · Options: Algorithm = PBKDF2-HMAC-SHA256, Salt = `73616c7473616c74`, Iterations = 1000, Output length (bytes) = 32, Byte parameter encoding = Hex, Output encoding = Hex

Output: 64 hexadecimal digits, the 32-byte derived key. The same inputs always give the same key.

[Try this example](devutils:example/pbkdf2-sha256)

## Limits and errors
Output length (bytes) above the limit of the function is rejected with a message that names the limit. A Salt or Info that is not valid in the chosen Byte parameter encoding is rejected on that option. Iterations below 1 are rejected. Key Derivation has no verify operation, so it never shows the Valid or Invalid banner. For storing passwords, use Password Hashing instead, because it adds a salt and the cost settings to the stored value.

## Related utilities
- [Password Hashing](devutils:open/crypto.password-hash)
- [Key Agreement](devutils:open/crypto.key-agreement)
- [Symmetric Encryption](devutils:open/crypto.symmetric)
- [Random Bytes and Keys](devutils:open/crypto.random)
