# Symmetric Encryption

## What it does
Encrypts and decrypts data with a symmetric cipher, where one key both protects and recovers the message. It supports AES (GCM, GCM-SIV, CCM, CBC, CTR, CFB, OFB, ECB, and the AES-KW and AES-KWP key wraps), ChaCha20, ChaCha20-Poly1305, XChaCha20-Poly1305, Camellia, ARIA, SM4, Twofish, and Serpent in GCM, CBC, or CTR mode, and the legacy ciphers DES, 3DES, Blowfish, and RC4. Authenticated modes also detect tampering.

## When to use it
Use it to encrypt a short secret or a file with a key you control, to decrypt data from another system, or to check how a provider lays out the IV and tag so you can match it in your own code.

## How to use it
1. Choose the Algorithm. AES/GCM is a good default.
2. Set Direction to Encrypt or Decrypt.
3. Enter the Key, or choose Generate... on the Key field to create one of the right size. Set Key encoding to match how the key is written.
4. Type the text into the Input editor, or open a file with Open... above the input. When decrypting, Input encoding Automatic detects Base64 or Hex ciphertext.
5. Leave IV or nonce empty to have a random one generated, or enter your own.
6. Press Run. Read the result in the Output tab, and the IV and layout in Details.

## Inputs
The plaintext when encrypting, or the ciphertext when decrypting, as text or file bytes. The Key is a secret of a size the algorithm accepts, for example 128, 192, or 256 bits for AES. Key is a secret option. It is masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: AES/GCM (default), AES/GCM-SIV, AES/CCM, AES/CBC, AES/CTR, AES/CFB, AES/OFB, AES/ECB, AES/KW, AES/KWP, ChaCha20, ChaCha20-Poly1305, XChaCha20-Poly1305, Camellia/GCM, Camellia/CBC, Camellia/CTR, ARIA/GCM, ARIA/CBC, ARIA/CTR, SM4/GCM, SM4/CBC, SM4/CTR, Twofish/GCM, Twofish/CBC, Twofish/CTR, Serpent/GCM, Serpent/CBC, Serpent/CTR, DES/CBC, DES/ECB, DESede/CBC, DESede/ECB, Blowfish/CBC, Blowfish/ECB, RC4. Default: AES/GCM. Shown: always.

The ids name the cipher and the mode. ECB leaks patterns in the plaintext. DES, 3DES, Blowfish, and RC4 are legacy or insecure and are kept for compatibility.

### Direction
Values: Encrypt, Decrypt. Default: Encrypt. Shown: always.

Encrypt turns plaintext into ciphertext. Decrypt reverses it.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses Raw to encrypt and, to decrypt, detects Hex, Base64, or Base64 URL-safe ciphertext and falls back to Raw for binary input.
How the text in the Input editor becomes bytes. Use Raw for plaintext. Use Base64 or Hex for ciphertext that was written in that encoding.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. When encrypting, Automatic writes Base64. When decrypting, Automatic writes plain text if the bytes are printable text, and Base64 otherwise.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The secret key. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with only the key types the selected algorithm accepts, for example AES-128 and AES-256 for AES/GCM, or ChaCha20 for ChaCha20-Poly1305, and fills the field with the new secret key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Hex and Base64 decode the text into key bytes, for example 64 hex digits for a 256-bit key. Automatic detects a key written as JWK or another key file format.

### Additional data
Values: text. Default: empty. Shown: always. Used by authenticated algorithms.

Associated data that is authenticated but not encrypted. Use the same value to decrypt. When both this option and Additional authenticated data are set, this option is used.

### Additional data encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Raw. Shown: always.

How the Additional data text is read.

### IV or nonce
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: when Algorithm needs an IV or nonce, which is every algorithm except the ECB modes, AES/KW, AES/KWP, and RC4.

The initialization vector or nonce. Its length is fixed by the algorithm, for example 12 bytes for GCM and ChaCha20 and 16 bytes for CBC. Leave it empty when encrypting and the tool generates a random one. Never reuse a nonce with the same key in GCM, CCM, CTR, or ChaCha20, because it can destroy confidentiality and integrity.

### Output layout
Values: prepend, separate. Default: prepend. Shown: when Algorithm needs an IV or nonce.

prepend writes the IV in front of the ciphertext, so the output is self-contained. separate writes only the ciphertext and reports the IV in Details, so you must supply the IV again when decrypting.

### Padding
Values: PKCS7, ISO10126, ISO7816-4, ZeroByte, NoPadding. Default: PKCS7. Shown: when Algorithm is a padded block mode: the CBC and ECB algorithms.

The block padding scheme. With NoPadding the input length must be a multiple of the block size.

### Tag length (bits)
Values: 128, 120, 112, 104, 96. Default: 128. Shown: when Algorithm is AES/GCM, AES/CCM, or the GCM mode of Camellia, ARIA, SM4, Twofish, or Serpent.

The length of the authentication tag. Shorter tags give weaker integrity.

### Additional authenticated data
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: when Algorithm is an authenticated mode (GCM, GCM-SIV, CCM, ChaCha20-Poly1305, XChaCha20-Poly1305).

Another way to give associated data, written in the Byte parameter encoding. Prefer Additional data.

### Password key derivation
Values: PBKDF2, Argon2id. Default: PBKDF2. Shown: always.

The function that turns a password into a key. It applies when the key is a password. The Key field of this tool supplies a raw key, so this option has no effect on a normal run.

### Password salt
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: always.

A fixed salt for password-based key derivation. It has no effect when the Key field supplies a raw key.

### PBKDF2 iterations
Values: a whole number of 1 or more. Default: 600000. Shown: always.

The iteration count for password-based key derivation with PBKDF2. It has no effect when the Key field supplies a raw key.

### Derived key length (bits)
Values: a whole number allowed for the algorithm, for example 128 to 256 for AES. Default: 256. Shown: always.

The key length derived from a password. It has no effect when the Key field supplies a raw key.

### Byte parameter encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Hex. Shown: always.

How the IV or nonce, Additional authenticated data, and Password salt text are read.

## Output
| Tab | Shows |
|---|---|
| Output | The ciphertext when encrypting, or the recovered plaintext when decrypting, in the chosen output encoding. The output is text, or a file when the decrypted bytes are binary. |
| Preview | Nothing separate. Symmetric Encryption has no preview. |
| Details | The algorithm id, the key size, the tag length for authenticated modes, and when encrypting the IV or nonce in hex, a note on whether it was Generated automatically, and the Output layout. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. When IV or nonce is empty, the tool generates it, lists it in Details as the Initialization vector (IV), marks it as Generated automatically, and states how it is carried in the Output layout, for example "IV || ciphertext || tag" for prepend, or "ciphertext || tag; the IV is shown in Details and not included in the output" for separate. Decrypting with prepend reads the IV from the start of the input, so you do not enter it.

## Using the output
Copy Output copies the result. Save Output writes it to a file. Use as Input moves the output into the Input editor. To decrypt, press Use as Input and set Direction to Decrypt. Input encoding Automatic reads the Base64 or Hex output, so one Preset can both encrypt and decrypt. Send Output To passes the result to another utility such as Base64 Encoder/Decoder, and a pipeline chains several steps. Save the algorithm, encodings, and key as a Preset. The key is stored only in the Preset, encrypted when a Master Password is set.

## Examples
### Encrypt with AES-GCM
Input: `Meet me at noon.` · Options: Algorithm = AES/GCM, Direction = Encrypt, Key = `000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f`, Key encoding = Hex, IV or nonce = `000102030405060708090a0b`, Byte parameter encoding = Hex, Output layout = prepend, Tag length (bits) = 128, Output encoding = Base64

Output: 60 Base64 characters that start with `AAECAwQFBgcICQoL`, which is the IV, followed by the ciphertext and the 16-byte tag.

[Try this example](devutils:example/aes-gcm-encrypt)

### Encrypt with AES-CBC
Input: `Meet me at noon.` · Options: Algorithm = AES/CBC, Direction = Encrypt, Key = the same key, Key encoding = Hex, IV or nonce = `000102030405060708090a0b0c0d0e0f`, Padding = PKCS7, Output encoding = Base64

Output: 64 Base64 characters, which encode the 16-byte IV followed by 32 bytes of ciphertext (the padding adds a full block).

[Try this example](devutils:example/aes-cbc-encrypt)

## Limits and errors
The key must have a size the algorithm accepts, and an IV or nonce must have the length the algorithm fixes. Wrong lengths, missing keys, and text that is not valid in the chosen encoding are rejected with a message on the option. Decrypting with the wrong key, a wrong IV, or altered data in an authenticated mode fails with an authentication error. Symmetric Encryption has no verify operation, so that failure is shown as an error, not as an Invalid banner. A wrong key in an unauthenticated mode such as CBC usually fails with a padding error or returns unreadable bytes. AES/KW and AES/KWP wrap keys and need input of the right size. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Asymmetric Encryption](devutils:open/crypto.asymmetric)
- [Key Generator](devutils:open/crypto.keygen)
- [Key Derivation](devutils:open/crypto.kdf)
- [Random Bytes and Keys](devutils:open/crypto.random)
- [Base64 Encoder/Decoder](devutils:open/base64)
