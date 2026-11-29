# Asymmetric Encryption

## What it does
Encrypts data with a public key so that only the matching private key can decrypt it. It supports RSA-OAEP, a hybrid scheme that encrypts the data with AES-256-GCM under a random key wrapped by RSA-OAEP, ECIES on elliptic curves, and the legacy RSA PKCS#1 v1.5.

## When to use it
Use it to protect a short secret for a recipient who holds the private key, or to decrypt such a message. For longer data, use the hybrid algorithm, or encrypt a random key here and the data with Symmetric Encryption.

## How to use it
1. Choose the Algorithm. RSA-OAEP is a good default.
2. Set Direction to Encrypt to use a public key, or Decrypt to use a private key.
3. Load or paste the Key. Use Load from File..., or Generate... to create an RSA or EC key pair. Set Key password if the private key is encrypted.
4. Type the text into the Input editor. When decrypting, Input encoding Automatic detects Base64 or Hex ciphertext.
5. For RSA-OAEP, set OAEP hash and MGF1 hash to match the other side.
6. Press Run and read the result in the Output tab.

## Inputs
The plaintext when encrypting, or the ciphertext when decrypting, as text or file bytes. The Key is a public key to encrypt or a private key to decrypt, in PEM, DER Base64, JWK, or another supported format. RSA keys must be at least 2048 bits. ECIES accepts P-256, P-384, P-521, and secp256k1 keys. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: RSA-OAEP (default), RSA-OAEP-HYBRID, ECIES, RSA-PKCS1. Default: RSA-OAEP. Shown: always.

RSA-OAEP-HYBRID is shown in the form by its id. RSA-PKCS1 encryption is insecure and exposed to padding-oracle attacks, so prefer OAEP.

### Direction
Values: Encrypt, Decrypt. Default: Encrypt. Shown: always.

Encrypt uses a public key. Decrypt uses the private key.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses Raw to encrypt and, to decrypt, detects Hex, Base64, or Base64 URL-safe ciphertext and falls back to Raw for binary input.
How the text in the Input editor becomes bytes. Use Raw for plaintext and Base64 for ciphertext.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. When encrypting, Automatic writes Base64. When decrypting, Automatic writes plain text if the bytes are printable text, and Base64 otherwise.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The public key to encrypt or the private key to decrypt. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with only the key types the algorithm accepts, RSA-2048, RSA-3072, and RSA-4096 for the RSA algorithms and the EC curves for ECIES. When Direction is Encrypt, Use Key fills the field with the public key, and Copy Private Key keeps the private half for decrypting. When Direction is Decrypt, it fills the private key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Keep Automatic for PEM, DER Base64, and JWK keys.

### Key password
Values: text, masked. Default: empty. Shown: always.

The password of an encrypted private key, for example an encrypted PKCS#8 PEM. Leave it empty for an unencrypted key. When a key is protected and the password is missing, the tool asks for it.

### Additional data
Values: text. Default: empty. Shown: always.

Associated data that RSA-OAEP-HYBRID authenticates with its AES-GCM layer. Use the same value to decrypt. The other algorithms ignore it.

### Additional data encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Raw. Shown: always.

How the Additional data text is read.

### OAEP hash
Values: SHA-1, SHA-256, SHA-384, SHA-512. Default: SHA-256. Shown: when Algorithm is RSA-OAEP or RSA-OAEP-HYBRID.

The digest that OAEP uses. The other side must use the same value.

### MGF1 hash
Values: SHA-1, SHA-256, SHA-384, SHA-512. Default: SHA-256. Shown: when Algorithm is RSA-OAEP or RSA-OAEP-HYBRID.

The digest of the mask generation function.

### OAEP label
Values: bytes written in the Byte parameter encoding. Default: empty. Shown: when Algorithm is RSA-OAEP or RSA-OAEP-HYBRID.

An optional label that both sides apply.

### Byte parameter encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Hex. Shown: when Algorithm is RSA-OAEP or RSA-OAEP-HYBRID.

How the OAEP label text is read.

## Output
| Tab | Shows |
|---|---|
| Output | The ciphertext when encrypting, or the recovered plaintext when decrypting, in the chosen output encoding. The output is text, or a file when the decrypted bytes are binary. |
| Preview | Nothing separate. Asymmetric Encryption has no preview. |
| Details | The algorithm id and the size of the output. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. OAEP, PKCS#1, and ECIES are randomized, so the same input gives a different ciphertext on every run. RSA-OAEP-HYBRID generates a random AES-256 key and a random 12-byte nonce for every encryption. Both are carried inside the output as the 4-byte length of the wrapped key, the wrapped key, the nonce, and the ciphertext with its tag, so there is nothing to enter when decrypting. Details do not list that nonce.

## Using the output
Copy Output copies the result. Save Output writes it to a file. Use as Input moves the output into the Input editor. To decrypt, press Use as Input, set Direction to Decrypt, and load the private key. A Key that holds both the private and the public key encrypts and decrypts, so one Preset can do both. Send Output To passes the result to another utility such as Base64 Encoder/Decoder, and a pipeline chains several steps. Save the algorithm and encodings as a Preset. A key saved in a Preset is encrypted when a Master Password is set.

## Examples
### Encrypt with RSA-OAEP
Input: `Secret message` · Options: Algorithm = RSA-OAEP, Direction = Encrypt, Key = the sample RSA public key, Key encoding = Automatic, OAEP hash = SHA-256, MGF1 hash = SHA-256, Output encoding = Base64

Output: Base64 text of one RSA block. It differs on every run.

[Try this example](devutils:example/rsa-oaep-encrypt)

## Limits and errors
RSA limits the plaintext size: RSA-OAEP accepts the modulus size minus twice the hash size minus 2 bytes, and RSA PKCS#1 v1.5 accepts the modulus size minus 11 bytes. A longer input is rejected, so use RSA-OAEP-HYBRID. ECIES and RSA keys of a wrong type, an RSA key below 2048 bits, a public key where a private key is needed, an invalid Base64 ciphertext, and a wrong key all fail with a message. Asymmetric Encryption has no verify operation, so a failed decryption is shown as an error, not as an Invalid banner. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Symmetric Encryption](devutils:open/crypto.symmetric)
- [Key Generator](devutils:open/crypto.keygen)
- [Digital Signatures](devutils:open/crypto.signature)
- [JWE](devutils:open/crypto.jwe)
