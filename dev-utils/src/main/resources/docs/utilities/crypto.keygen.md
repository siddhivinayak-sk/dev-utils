# Key Generator

## What it does
Generates a new key and writes it in a standard format. It makes symmetric keys (AES, ChaCha20, and HMAC) and key pairs (RSA, legacy DSA, EC, Ed25519, Ed448, X25519, X448, ML-KEM-768, and ML-DSA-65). Symmetric keys are written as Hex, Base64, or a JWK. Key pairs are written as PEM (PKCS#8 private key and SubjectPublicKeyInfo public key), JWK, or DER encoded as Base64. A private key can be protected with a password, and a JWK can carry a key id.

## When to use it
Use it to make a key for Symmetric Encryption, MAC, JWS, or any other crypto tool, to make a key pair for signing or encryption tests, or to make a JWK with a `kid` for a JWKS file. The other crypto tools also open it from the Generate... button of their Key field.

## How to use it
1. Choose the Key type.
2. Choose the Key format. Symmetric keys offer Hex, Base64, and JWK. Key pairs offer PEM, JWK, and DER (Base64).
3. To protect the private key, enter a Private key password. It is available for the PEM format.
4. For a JWK, enter a Key ID (kid) if you want one. For a PEM signing key, optionally select a certificate request or self-signed certificate and enter its X.500 subject.
5. Press Run. Copy the key from the Output tab, or save it with Save Output.

## Inputs
There is no input. The Key Generator has no Input editor. Generated private and secret keys are secrets, so store them safely. Private key password is a secret option. It is masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Key type
Values: AES-128, AES-256 (default), ChaCha20, HMAC-SHA256, HMAC-SHA512, RSA-2048, RSA-3072, RSA-4096, DSA-2048, EC P-256, EC P-384, EC P-521, Ed25519, Ed448, X25519, X448, ML-KEM-768, ML-DSA-65. Default: AES-256. Shown: always.

The algorithm and size of the key. Symmetric types produce one secret key. The others produce a private key and its public key. ChaCha20 and HMAC-SHA256 keys have 256 bits, and HMAC-SHA512 keys have 512 bits. When the Key Generator opens from a Key field, the list holds only the types that the selected algorithm accepts.

### Key format
Values for symmetric types: Hex (default), Base64, JWK. Values for key pairs: PEM (PKCS#8 and SubjectPublicKeyInfo) (default), JWK, DER (Base64). Default: Hex for symmetric types, PEM for key pairs. Shown: always, with the symmetric list when Key type is AES-128, AES-256, ChaCha20, HMAC-SHA256, or HMAC-SHA512, and the key pair list for the other types.

How the key is written. Hex and Base64 write the raw secret bytes. A symmetric JWK has the type `oct`. PEM writes an unencrypted or password-protected PKCS#8 private key and a SubjectPublicKeyInfo public key. DER (Base64) writes the DER bytes of both keys as Base64 text. JWK is not available for DSA-2048, ML-KEM-768 or ML-DSA-65 keys. DSA is legacy and is not recommended for new signatures; FIPS 186-5 retains it only to verify existing signatures. The DSA key uses JVM-provider parameters; optional CSR and self-signed certificate signatures use SHA-256 with DSA.

### Private key password
Values: text, masked. Default: empty. Shown: when Key type is a key pair and Key format is PEM.

Optional. When set, the private key is written as an encrypted PKCS#8 PEM block (AES-256-CBC). This generator currently uses a compatibility profile with PBKDF2-HMAC-SHA1 and 2,048 iterations. For a stronger work factor, convert the key using [JWK](devutils:open/crypto.jwk) with an output private key password. Leave it empty for an unencrypted private key. Remember the password, because the key cannot be read without it.

### Append DSA parameters
For a DSA-2048 PEM key, optionally append a `DSA PARAMETERS` block containing the public p, q and g of the generated key. The JVM provider chooses the parameters; they are not claimed to be freshly generated. The complete output still contains the private key, so share only the parameter block.

### Key ID (kid)
Values: text. Default: empty. Shown: when Key format is JWK.

Optional. The `kid` member that the tool writes into the JWK. It is written to both the private and the public JWK of a key pair.

### Additional certificate document
Values: Keys only (default), Certificate signing request, Self-signed certificate. Requests and certificates require PEM with RSA, DSA, EC, Ed25519, or Ed448.

The document is appended after the private and public key blocks. **The complete output contains the private key:** share only the request or certificate block. A request proves possession of the key, not identity. A self-signed certificate does not establish trust. Neither document includes subject alternative names or key-usage extensions, so a certificate may not be suitable for TLS. Embedded Generate Key dialogs retain key-only output.

### Subject distinguished name
Enter a nonempty X.500 subject such as `CN=example.test,O=Example` for a request or self-signed certificate.

### Certificate validity (days)
For a self-signed certificate, choose 1 to 36,500 elapsed days from generation (default 365).

## Output
| Tab | Shows |
|---|---|
| Output | The key. A symmetric key is one line or one JSON object. A key pair is the private key block, then a blank line, then the public key block. The output is text. |
| Preview | A table of the key details: key type, algorithm, bit length, curve, parameter set, format, whether the private key is encrypted, key id, and the public key SHA-256 fingerprint. |
| Details | The same key details as the Preview table: key type, key size in bits, curve, parameter set, whether the private key is encrypted with a password, key id, and the public key fingerprint (SHA-256). |
| History | The earlier runs of this tab, each restorable. Each run makes a new key, so history holds earlier keys. |

For a PEM key pair, the output starts with the private key block (an encrypted PKCS#8 block when a password is set), a blank line, and the `-----BEGIN PUBLIC KEY-----` block. An optionally requested CSR or certificate follows as a third PEM block. A JWK pair is the private JWK, a blank line, and the public JWK. The Key Generator has no input encoding or output encoding. The format option sets how the key is written. Keys come from the secure random source; encrypted PKCS#8 also contains a generated salt and IV.

## Using the output
Copy Output copies the whole output. Save Output writes it to a file. To use a key in another tool, paste the private or secret key into its Key field, choose Hex or Base64 as the Key encoding for a raw symmetric key, and keep Automatic for PEM and JWK. To give someone the public key, copy only the public block. Send Output To passes the key to Symmetric Encryption, MAC, Digital Signatures, JWS, or JWK, and a pipeline chains several steps. Save the key type and format as a Preset, and treat a Preset that holds a private key password as a secret. Run again for a different key.

## Examples
### AES-256 key as Hex
Options: Key type = AES-256, Key format = Hex

Output: 64 hexadecimal digits, the 256-bit key. It differs on every run.

[Try this example](devutils:example/aes-256-hex)

### Ed25519 key pair as PEM
Options: Key type = Ed25519, Key format = PEM

Output: the `-----BEGIN PRIVATE KEY-----` block, a blank line, and the `-----BEGIN PUBLIC KEY-----` block.

[Try this example](devutils:example/ed25519-pem)

### Ed25519 certificate signing request
Options: Key type = Ed25519, Key format = PEM, Additional certificate document = Certificate signing request, Subject distinguished name = `CN=example.test,O=Example`.

Output: private key, public key and signed request PEM blocks. Share only the request block.

[Try this example](devutils:example/ed25519-csr)

### RSA-2048 key pair as JWK
Options: Key type = RSA-2048, Key format = JWK, Key ID (kid) = `sample-key`

Output: the private JWK, a blank line, and the public JWK, each with `kid` set to `sample-key`. RSA-2048 generation can take a moment.

[Try this example](devutils:example/rsa-2048-jwk)

## Limits and errors
JWK is rejected for DSA-2048, ML-KEM-768 and ML-DSA-65 keys with a message that tells you to choose PEM or DER (Base64). A Key type or Key format that is not on the lists is rejected. RSA-3072 and RSA-4096 take longer to generate than smaller keys. This tool has no verify operation, so it never shows the Valid or Invalid banner. A private key without a password is readable by anyone who has the text, so protect it with the password or store it in a safe place.

## Related utilities
- [Random Bytes and Keys](devutils:open/crypto.random)
- [Symmetric Encryption](devutils:open/crypto.symmetric)
- [Digital Signatures](devutils:open/crypto.signature)
- [JWK](devutils:open/crypto.jwk)
- [Certificate Decoder](devutils:open/certificate-decoder)
