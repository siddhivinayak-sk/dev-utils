# Digital Signatures

## What it does
Signs input with a private key to prove origin and integrity, and verifies a signature with the matching public key. It supports RSA PKCS#1 v1.5, RSASSA-PSS, ECDSA, Ed25519, Ed448, the post-quantum ML-DSA-44, ML-DSA-65, and ML-DSA-87, and the hash-based SLH-DSA parameter sets.

## When to use it
Use it to sign a file or message for a recipient, to check a signature you received, or to find out why a signature from another system does not verify.

## How to use it
1. Choose the Algorithm.
2. Set Direction to Sign or Verify.
3. For Sign, load the private key into Key. Use Generate... to create a key pair of the right type. For Verify, load the public key. Use Copy Public Key in the Generate dialog to keep the public half.
4. Type the message into the Input editor, or open a file with Open... above the input.
5. To verify, paste the signature into Expected value and set Expected value encoding.
6. Press Run. Copy the signature from the Output tab, or read the Valid or Invalid banner above the output when verifying.

## Inputs
The message, as text or file bytes. The Key is the private key to sign or the public key to verify. When verifying, the signature goes in Expected value. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: SHA256withRSA (default), SHA384withRSA, SHA512withRSA, SHA1withRSA, RSASSA-PSS-SHA256, RSASSA-PSS-SHA384, RSASSA-PSS-SHA512, SHA256withECDSA, SHA384withECDSA, SHA512withECDSA, SHA1withECDSA, Ed25519, Ed448, ML-DSA-44, ML-DSA-65, ML-DSA-87, and the twelve SLH-DSA-SHA2 and SLH-DSA-SHAKE sets. Default: SHA256withRSA. Shown: always.

Selects the scheme and the digest. RSA PKCS#1 v1.5, SHA-1 signatures, and ECDSA with SHA-1 are legacy. Prefer RSASSA-PSS, ECDSA, or Ed25519 for new work.

### Direction
Values: Sign, Verify. Default: Sign. Shown: always.

Sign makes a signature with a private key. Verify checks a signature with a public key.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes message bytes. Raw uses the text as typed.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the signature bytes are written. Automatic writes Base64 when signing. Verify produces no output bytes.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The private key to sign or the public key to verify. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with only the key types the algorithm accepts: RSA sizes for the RSA algorithms, the EC curves for ECDSA, Ed25519 or Ed448 for EdDSA, and ML-DSA-65 for ML-DSA-65. When Direction is Sign, Use Key fills the field with the private key, and Copy Public Key gives you the key for verifiers. When Direction is Verify, it fills the public key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Keep Automatic for PEM, DER Base64, and JWK keys.

### Key password
Values: text, masked. Default: empty. Shown: always.

The password of an encrypted private key, for example an encrypted PKCS#8 PEM. Leave it empty for an unencrypted key. When a key is protected and the password is missing, the tool asks for it.

### Expected value
Values: text. Default: empty. Shown: always. Used when Direction is Verify.

The signature to check.

### Expected value encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Base64. Shown: always.

How the Expected value text is read.

### Salt length (bytes)
Values: a whole number from 0 to 512. Default: 32. Shown: when Algorithm is RSASSA-PSS-SHA256, RSASSA-PSS-SHA384, or RSASSA-PSS-SHA512.

The length of the PSS salt. The salt is random per signature and is embedded in the signature, so it is not listed in Details. The usual value is the digest size: 32, 48, or 64 bytes.

### Signature encoding
Values: DER, P1363. Default: DER. Shown: when Algorithm is an ECDSA algorithm.

DER writes the signature as an ASN.1 sequence. P1363 writes the fixed-width R and S values one after the other, which JWS and some APIs use.

## Output
| Tab | Shows |
|---|---|
| Output | The signature in the chosen output encoding when signing. Empty when verifying. The output is text. |
| Preview | Nothing separate. When verifying, a green Valid or red Invalid banner appears above the output. |
| Details | The algorithm id, the signature size when signing, and the result when verifying. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. Digital Signatures asks for no IV or nonce. RSASSA-PSS, ECDSA, and ML-DSA use fresh randomness for each signature, so signing the same message twice can give different signatures. Ed25519 and Ed448 are deterministic.

## Using the output
Copy Output copies the signature. Save Output writes it to a file. To verify later, run the tool with Direction set to Verify, paste the signature into Expected value, and load the public key. Send Output To passes the signature to Base64 Encoder/Decoder or to JWS, and a pipeline chains several steps. Save the algorithm and encodings as a Preset. A key saved in a Preset is encrypted when a Master Password is set.

## Examples
### Sign with Ed25519
Input: `Sign this message` · Options: Algorithm = Ed25519, Direction = Sign, Key = the sample Ed25519 private key, Key encoding = Automatic, Output encoding = Base64

Output: the Base64 signature, 88 characters for 64 bytes. Ed25519 always gives the same signature for the same key and message.

[Try this example](devutils:example/ed25519-sign)

### Verify an Ed25519 signature
Input: `Sign this message` · Options: Algorithm = Ed25519, Direction = Verify, Key = the sample Ed25519 public key, Expected value = the sample signature, Expected value encoding = Base64

Result: the green Valid banner. Change one character of the message and run again to see the red Invalid banner.

[Try this example](devutils:example/ed25519-verify)

## Limits and errors
A signature that does not match is a normal result. The tool shows the red Invalid banner with the reason "The signature does not match the input and the public key", the output stays empty, and no error notice appears. Errors appear only when the run cannot happen: a missing Key, a private key where a public key is needed (or the other way round), a key of the wrong type for the algorithm, or text that is not valid in the chosen encoding. A signature from another system often fails to verify because of a different Signature encoding, a different digest, or message bytes that differ by a line ending.

## Related utilities
- [JWS](devutils:open/crypto.jws)
- [Key Generator](devutils:open/crypto.keygen)
- [Asymmetric Encryption](devutils:open/crypto.asymmetric)
- [Hash](devutils:open/crypto.hash)
- [Certificate Decoder](devutils:open/certificate-decoder)
