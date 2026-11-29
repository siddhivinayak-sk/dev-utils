# Key Encapsulation

## What it does
Establishes a shared secret with a key encapsulation mechanism (KEM). The sender encapsulates a fresh secret to the recipient's public key and gets a ciphertext, called the encapsulation. The recipient decapsulates it with the private key and recovers the same secret. It supports the post-quantum ML-KEM-512, ML-KEM-768, and ML-KEM-1024 (FIPS 203).

## When to use it
Use it to try post-quantum key establishment, to test an ML-KEM implementation, or to recover the secret from an encapsulation you received.

## How to use it
1. Choose the Algorithm, for example ML-KEM-768.
2. To encapsulate, set Direction to Encapsulate. Paste the recipient's ML-KEM public key into Key, or use Generate... to create an ML-KEM-768 key pair and Copy Private Key to keep the private half.
3. Press Run. The Output tab shows the encapsulation, and Details show the shared secret.
4. To decapsulate, set Direction to Decapsulate. Load the private key into Key, and paste the encapsulation into the Input editor. Input encoding Automatic detects its Base64 or Hex encoding.
5. Press Run. The Output tab shows the recovered shared secret.

## Inputs
When encapsulating, only the recipient's public key in Key. When decapsulating, the private key in Key and the encapsulation in the Input editor. The parameter set of the key must match the Algorithm, or the secret will differ. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: ML-KEM-512 (default), ML-KEM-768, ML-KEM-1024. Default: ML-KEM-512. Shown: always.

Selects the ML-KEM parameter set. The Key Generator offers ML-KEM-768 keys.

### Direction
Values: Encapsulate, Decapsulate. Default: Encapsulate. Shown: always.

Encapsulate needs a public key and makes a new secret and encapsulation. Decapsulate needs the private key and an encapsulation.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses Raw to encapsulate and, to decapsulate, detects a Hex, Base64, or Base64 URL-safe encapsulation and falls back to Raw for binary input.
How the Input editor text becomes bytes. When decapsulating, choose the encoding of the pasted encapsulation, usually Base64. Encapsulating does not use the input.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes Base64 when encapsulating. When decapsulating, Automatic writes Base64 unless the secret bytes happen to be printable text.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The recipient public key to encapsulate, or the private key to decapsulate. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator. For ML-KEM-768 it offers only the ML-KEM-768 key type. The Key Generator makes no ML-KEM-512 or ML-KEM-1024 keys, so for those algorithms the dialog lists every key type. When Direction is Encapsulate, Use Key fills the field with the public key, and Copy Private Key keeps the private half for decapsulating. When Direction is Decapsulate, it fills the private key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Keep Automatic for PEM and DER Base64 keys.

### Key password
Values: text, masked. Default: empty. Shown: always.

The password of an encrypted private key. Leave it empty for an unencrypted key.

## Output
| Tab | Shows |
|---|---|
| Output | The encapsulation when encapsulating, or the recovered shared secret when decapsulating, in the chosen output encoding. The output is text. |
| Preview | Nothing separate. Key Encapsulation has no preview. |
| Details | The algorithm id. When encapsulating, the encapsulation in hex with its size and the shared secret in hex with its size. When decapsulating, the shared secret in hex with its size. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. Key Encapsulation takes no IV, nonce, or salt from you. The randomness is inside the ML-KEM operation, so every encapsulation differs. Only the encapsulation is safe to send. The shared secret must stay private.

## Using the output
Copy Output copies the encapsulation or the secret. Save Output writes it to a file. Use as Input moves the output into the Input editor, so you can switch Direction to Decapsulate. Input encoding Automatic detects the Base64 encapsulation. Send Output To passes the secret to Key Derivation or to Symmetric Encryption. A pipeline chains several steps. Save the algorithm and encodings as a Preset. A key saved in a Preset is encrypted when a Master Password is set.

## Examples
### Encapsulate with ML-KEM-768
Options: Algorithm = ML-KEM-768, Direction = Encapsulate, Key = the sample ML-KEM-768 public key, Key encoding = Automatic, Output encoding = Automatic

Output: the Base64 encapsulation, 1088 bytes for ML-KEM-768. Details show the 32-byte shared secret.

[Try this example](devutils:example/ml-kem-768-encapsulate)

## Limits and errors
Encapsulating needs a public key, and decapsulating needs a private key and a non-empty input. A key of another type or parameter set, and an encapsulation of the wrong length, are rejected with a message. ML-KEM decapsulation does not report a wrong key: it returns a different secret. Compare the secrets on both sides to confirm they agree. Key Encapsulation has no verify operation, so it never shows the Valid or Invalid banner.

## Related utilities
- [Key Agreement](devutils:open/crypto.key-agreement)
- [Key Generator](devutils:open/crypto.keygen)
- [Key Derivation](devutils:open/crypto.kdf)
- [Symmetric Encryption](devutils:open/crypto.symmetric)
