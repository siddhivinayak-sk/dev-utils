# JWK

## What it does
Converts keys between PEM, DER, JWK, and JWK Set, computes JWK thumbprints (RFC 7638), lists the keys in a JWK Set, and computes the fingerprint of an OpenSSH public key. It does not generate keys. Use the Key Generator for that.

## When to use it
Use it to turn a PEM public key into the JWK that a JWKS endpoint or a JWT library expects, to get the `kid` thumbprint of a key, to check what a JWK Set contains, or to match an OpenSSH key with its fingerprint.

## How to use it
1. Choose the Algorithm: jwk-convert, jwk-thumbprint, jwk-set-list, or openssh-fingerprint.
2. For jwk-convert and jwk-thumbprint, paste the key into Key, or use Load from File.... Set Key password if the private key is encrypted.
3. For jwk-set-list, paste the JWK Set JSON into the Input editor. For openssh-fingerprint, paste the OpenSSH public key line into the Input editor.
4. For jwk-convert, set Target format and any JWK members you want, such as Key id (kid).
5. Press Run and copy the result from the Output tab.

## Inputs
For jwk-convert and jwk-thumbprint, the key in the Key field in PEM, DER Base64, JWK, or another supported format. For jwk-set-list and openssh-fingerprint, the text in the Input editor. A JWK that holds private members is a secret. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: jwk-convert (default), jwk-thumbprint, jwk-set-list, openssh-fingerprint. Default: jwk-convert. Shown: always.

jwk-convert changes the format of a key. jwk-thumbprint computes the thumbprint of a key. jwk-set-list summarizes each key of a JWK Set. openssh-fingerprint computes the fingerprint of an OpenSSH public key.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Keep Raw for a JWK Set or an OpenSSH key line.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes text as it is, and Hex when the result is binary, for example a DER key.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: when Algorithm is jwk-convert or jwk-thumbprint.

The key to convert or to fingerprint. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with every key type and fills the field with the new private key. Use Copy Public Key to get the public half.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: when Algorithm is jwk-convert or jwk-thumbprint.

How the Key text is read. Keep Automatic for PEM, DER Base64, and JWK keys.

### Key password
Values: text, masked. Default: empty. Shown: when Algorithm is jwk-convert or jwk-thumbprint.

The password of an encrypted private key. Leave it empty for an unencrypted key.

### Target format
Values: PEM, DER, JWK (default), JWK_SET. Default: JWK. Shown: when Algorithm is jwk-convert.

The format of the converted key. DER is binary, so the output may be a file.

### Public only
Values: on, off. Default: off. Shown: when Algorithm is jwk-convert.

On leaves out the private members and writes only the public key.

### Key id (kid)
Values: text. Default: empty. Shown: when Algorithm is jwk-convert.

Written to the JWK as `kid`.

### Public key use (use)
Values: text, for example `sig` or `enc`. Default: empty. Shown: when Algorithm is jwk-convert.

Written to the JWK as `use`. It limits the key to signing or to encryption.

### Algorithm (alg)
Values: text, for example `RS256`. Default: empty. Shown: when Algorithm is jwk-convert.

Written to the JWK as `alg`.

### Key operations (key_ops)
Values: names separated by commas or spaces, for example `sign verify`. Default: empty. Shown: when Algorithm is jwk-convert.

Written to the JWK as `key_ops`.

### Thumbprint hash
Values: SHA-256 (default), SHA-384, SHA-512, SHA-1. Default: SHA-256. Shown: when Algorithm is jwk-thumbprint or jwk-set-list.

The digest used for the thumbprint.

## Output
| Tab | Shows |
|---|---|
| Output | The converted key, the thumbprint, one summary line per key of a JWK Set, or the OpenSSH fingerprint. The output is text, or a file when the converted key is DER. |
| Preview | Nothing separate. JWK has no preview. |
| Details | For jwk-convert, the format and whether the output is text. For jwk-thumbprint, the hash and the thumbprint. For jwk-set-list, one entry per key. For openssh-fingerprint, the fingerprint. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. JWK generates no IV, nonce, or salt, and it has no verify operation.

## Using the output
Copy Output copies the result. Save Output writes it to a file. Use as Input moves the output into the Input editor, for example a JWK Set to list with jwk-set-list. Send Output To passes a JWK to JWS, JWE, or JWT as a Key, and a pipeline chains several steps. Save the algorithm and target format as a Preset. A key saved in a Preset is encrypted when a Master Password is set. Publish only the public members of a JWK.

## Examples
### Convert a public key to a JWK
Options: Algorithm = jwk-convert, Key = the sample Ed25519 public key (PEM), Key encoding = Automatic, Target format = JWK, Key id (kid) = `sample-key`

Output: a JSON object with `kty` set to `OKP`, `crv` set to `Ed25519`, the public value `x`, and `kid` set to `sample-key`.

[Try this example](devutils:example/public-key-to-jwk)

### Thumbprint of a key
Options: Algorithm = jwk-thumbprint, Key = the sample Ed25519 public key, Key encoding = Automatic, Thumbprint hash = SHA-256

Output: the Base64URL SHA-256 thumbprint of the key.

[Try this example](devutils:example/jwk-thumbprint)

## Limits and errors
jwk-convert and jwk-thumbprint need a Key, and jwk-set-list and openssh-fingerprint need input text. A key that cannot be read, a protected key without its password, a JWK Set that is not valid JSON, and a Target format the key cannot take are rejected with a message. Convert a key between formats only on a machine you trust, because a JWK that holds private members is a secret.

## Related utilities
- [Key Generator](devutils:open/crypto.keygen)
- [JWS](devutils:open/crypto.jws)
- [JWT](devutils:open/crypto.jwt)
- [JOSE Decoder](devutils:open/crypto.jose-decode)
- [Certificate Decoder](devutils:open/certificate-decoder)
