# MAC

## What it does
Generates and verifies a Message Authentication Code (MAC), a keyed tag that proves a message came from someone who holds the shared key and was not altered. It supports HMAC with MD5, SHA-1, SHA-2, and SHA-3 digests, AES-CMAC, AES-GMAC, KMAC128, KMAC256, Poly1305, keyed BLAKE2b, keyed BLAKE3, and SipHash-2-4.

## When to use it
Use it to sign an API request or webhook body with a shared secret, to check a MAC you received, or to reproduce a MAC from another system to find a mismatch in key, encoding, or message bytes.

## How to use it
1. Choose the Algorithm.
2. Set Direction to Generate to compute a MAC, or Verify to check one.
3. Enter the Key, or use Load from File... or Generate... on the Key field. Set Key encoding to match how the key is written.
4. Type the message into the Input editor, or open a file with Open... above the input.
5. To verify, paste the MAC into Expected value and set Expected value encoding.
6. Press Run. Read the MAC in the Output tab, or the Valid or Invalid banner above the output when verifying.

## Inputs
The message, as text or file bytes. The Key, a secret that must have the length the algorithm needs (AES-CMAC and AES-GMAC take 128, 192, or 256 bits; Poly1305 and BLAKE3 take 256 bits; SipHash takes 128 bits). When verifying, the MAC to compare in Expected value. AES-GMAC also needs a Nonce.

Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: HmacSHA256 (default), HmacMD5, HmacSHA1, HmacSHA224, HmacSHA384, HmacSHA512, HmacSHA512/256, HmacSHA3-256, HmacSHA3-384, HmacSHA3-512, AES-CMAC, AES-GMAC, KMAC128, KMAC256, Poly1305, BLAKE2b-MAC, BLAKE3-MAC, SipHash-2-4. Default: HmacSHA256. Shown: always.

Selects the MAC function. HMAC with MD5 or SHA-1 is legacy, so prefer a SHA-2 or SHA-3 digest.

### Direction
Values: Generate, Verify. Default: Generate. Shown: always.

Generate computes the MAC of the input and writes it to the output. Verify recomputes the MAC and compares it with Expected value.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes message bytes. Raw uses the text as typed.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the MAC bytes are written. Automatic writes Hex when generating. Verify produces no output bytes.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The shared secret. Enter it as text, or load it from a file. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with only the key types the selected algorithm accepts, for example AES keys for AES-CMAC, and fills the field with the new secret key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Raw uses the typed text as the key bytes, for example `secret`. Hex and Base64 decode the text first. Automatic detects a key file format such as JWK.

### Expected value
Values: text. Default: empty. Shown: always. Used when Direction is Verify.

The MAC to compare with the recomputed one.

### Expected value encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Hex. Shown: always.

How the Expected value text is read.

### Nonce
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: when Algorithm is AES-GMAC.

The nonce for AES-GMAC. It is required, and 12 bytes is recommended. Use a unique nonce for every message under the same key. This tool does not generate it, so use Random Bytes and Keys to make one.

### Output length (bytes)
Values: a whole number. Default: 32. Shown: when Algorithm is KMAC128, KMAC256, or BLAKE2b-MAC.

The length of the MAC in bytes. KMAC accepts 1 to 512 bytes and BLAKE2b-MAC accepts 1 to 64 bytes.

### Customization
Values: text. Default: empty. Shown: when Algorithm is KMAC128 or KMAC256.

An optional customization string that separates the MAC from other uses of KMAC.

### Byte parameter encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Hex. Shown: when Algorithm is AES-GMAC.

How the Nonce text is read.

## Output
| Tab | Shows |
|---|---|
| Output | The MAC in the chosen encoding when generating. Empty when verifying. The output is text. |
| Preview | Nothing separate. When verifying, a green Valid or red Invalid banner appears above the output. |
| Details | The algorithm id, the output encoding, and for a verify run whether it was verified. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. MAC never generates an IV, nonce, or salt for you, so the Nonce you enter for AES-GMAC is the one that was used.

## Using the output
Copy Output copies the MAC. Save Output writes it to a file. Use as Input moves the MAC to the Input editor. Send Output To passes it to another utility such as Base64 Encoder/Decoder, and a pipeline chains several steps. Save the algorithm, encodings, and key as a Preset; the key is stored only in the Preset and is encrypted when a Master Password is set.

## Examples
### HMAC-SHA256 of a message
Input: `The quick brown fox` · Options: Algorithm = HmacSHA256, Direction = Generate, Key = `secret`, Key encoding = Raw, Output encoding = Hex

Output: `7a284e5025f32a846fa3e6957d10278eb5726dd4e0b04c8e0259defcd2cd0eb1`

[Try this example](devutils:example/hmac-sha256-sign)

### Verify an HMAC-SHA256
Input: `The quick brown fox` · Options: Algorithm = HmacSHA256, Direction = Verify, Key = `secret`, Key encoding = Raw, Expected value = the MAC above, Expected value encoding = Hex

Result: the green Valid banner. Change one character of the message or the Expected value and run again to see the red Invalid banner.

[Try this example](devutils:example/hmac-sha256-verify)

## Limits and errors
A MAC that does not match is a normal result. The tool shows the red Invalid banner with the reason "The computed MAC does not match the expected value", the output stays empty, and no error notice appears. Errors appear only when the run cannot happen, for example a missing Key, a key of the wrong length, a missing Nonce for AES-GMAC, or text that is not valid in the chosen encoding. Compare MACs in constant time and do not reveal how many bytes matched.

## Related utilities
- [Hash](devutils:open/crypto.hash)
- [Hash Generator](devutils:open/hash-generator)
- [Key Generator](devutils:open/crypto.keygen)
- [Random Bytes and Keys](devutils:open/crypto.random)
- [Key Derivation](devutils:open/crypto.kdf)
