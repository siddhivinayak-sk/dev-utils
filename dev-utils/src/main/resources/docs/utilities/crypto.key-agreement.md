# Key Agreement

## What it does
Lets two parties derive the same shared secret over an untrusted channel. Each side combines its own private key with the other side's public key. It supports ECDH on P-256, P-384, P-521, and secp256k1, and X25519 and X448. It can also run HKDF over the raw secret to produce a working key.

## When to use it
Use it to reproduce the shared secret of a key exchange for testing, to check a protocol implementation, or to derive a symmetric key from a key pair without writing code.

## How to use it
1. Choose the Algorithm.
2. Load or paste your private key into Key, or use Generate... to create one. Set Key password if the private key is encrypted.
3. Paste the other party's public key into Peer public key. Set Byte parameter encoding to Base64 when you paste the DER (Base64) form that the Key Generator writes.
4. To get a ready-to-use key, turn on Derive key with HKDF and set HKDF hash, HKDF salt, HKDF info, and Derived key length (bytes).
5. Press Run and copy the result from the Output tab.

## Inputs
Your private key in the Key field and the peer's public key in Peer public key, in SubjectPublicKeyInfo form. Both keys must use the same curve or group. The Input editor is not used. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: ECDH (default), X25519, X448. Default: ECDH. Shown: always.

Selects the key agreement scheme. For ECDH the curve comes from the keys.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the Input editor text would become bytes. Key Agreement does not use the input, so leave it unchanged.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes Hex.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

Your private key. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with only the key types the algorithm accepts: the EC curves for ECDH, X25519 for X25519, and X448 for X448. Use Copy Public Key to hand the public half to the other party.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Keep Automatic for PEM, DER Base64, and JWK keys.

### Key password
Values: text, masked. Default: empty. Shown: always.

The password of an encrypted private key. Leave it empty for an unencrypted key.

### Peer public key
Values: bytes of a SubjectPublicKeyInfo public key written in the Byte parameter encoding. Default: empty. Shown: always. Required.

The other party's public key. A PEM block is not accepted here. Paste the DER bytes as Base64 or Hex and set Byte parameter encoding to match.

### Derive key with HKDF
Values: on, off. Default: off. Shown: always.

Off returns the raw shared secret. On runs HKDF over it. The raw secret is not a uniform key, so derive the working key before you use it.

### HKDF hash
Values: SHA-256, SHA-384, SHA-512. Default: SHA-256. Shown: always. Used when Derive key with HKDF is on.

The digest of the HKDF step.

### HKDF salt
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: always. Used when Derive key with HKDF is on.

An optional salt for the HKDF step.

### HKDF info
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: always. Used when Derive key with HKDF is on.

Optional context that binds the derived key to its purpose.

### Derived key length (bytes)
Values: a whole number from 1 to 1024. Default: 32. Shown: always. Used when Derive key with HKDF is on.

The length of the key that HKDF produces.

### Byte parameter encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Hex. Shown: always.

How the Peer public key, HKDF salt, and HKDF info text are read.

## Output
| Tab | Shows |
|---|---|
| Output | The shared secret, or the HKDF-derived key, in the chosen output encoding. The output is text. |
| Preview | Nothing separate. Key Agreement has no preview. |
| Details | The algorithm id, the shared secret in hex with its size, and when HKDF is on the derived key in hex with its size. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. Key Agreement generates no IV, nonce, or salt. The HKDF salt is the one you enter, and an empty value means no salt.

## Using the output
Copy Output copies the secret. Save Output writes it to a file. Use as Input moves it into the Input editor. Send Output To passes it to Key Derivation or to Symmetric Encryption, where you paste it as a Key with the matching Key encoding. A pipeline chains several steps. Save the algorithm and HKDF options as a Preset. A private key saved in a Preset is encrypted when a Master Password is set.

## Examples
### X25519 shared secret
Options: Algorithm = X25519, Key = the sample X25519 private key, Peer public key = the sample peer key as DER Base64, Byte parameter encoding = Base64, Derive key with HKDF = off, Output encoding = Hex

Output: 64 hexadecimal digits, the 32-byte shared secret.

[Try this example](devutils:example/x25519-shared-secret)

### X25519 with HKDF
Options: the same as above with Derive key with HKDF = on, HKDF hash = SHA-256, Derived key length (bytes) = 32

Output: 64 hexadecimal digits, the 32-byte derived key.

[Try this example](devutils:example/x25519-derived-key)

## Limits and errors
Both keys must use the same curve or group, or the run fails. A missing Peer public key, a key of the wrong type, a key that is not valid in the chosen encoding, and an HKDF length outside 1 to 1024 are rejected with a message. Key Agreement has no verify operation, so it never shows the Valid or Invalid banner. Use a fresh key pair per session when you can.

## Related utilities
- [Key Derivation](devutils:open/crypto.kdf)
- [Key Generator](devutils:open/crypto.keygen)
- [Symmetric Encryption](devutils:open/crypto.symmetric)
- [Key Encapsulation](devutils:open/crypto.key-encapsulation)
