# JWE

## What it does
Encrypts a payload into a JSON Web Encryption (JWE) token and decrypts a JWE with the matching key. It supports the RSA, AES key wrap, AES-GCM key wrap, direct, ECDH-ES, and PBES2 key management algorithms, the AES-GCM and AES-CBC-HMAC content encryption algorithms, and the compact, general JSON, and flattened JSON serializations.

## When to use it
Use it to build an encrypted token for a test, to read a JWE you received when you hold the key, or to check which header values and key a provider expects.

## How to use it
1. Set Direction to Encrypt or Decrypt.
2. Choose Key management (alg) and Content encryption (enc). They must match the token when decrypting.
3. Enter the Key. Use Load from File... for a PEM or JWK file, or Generate... for a key of the right type. Set Key encoding if the key is raw bytes in Hex or Base64. Set Key password if the private key is encrypted.
4. Type the payload into the Input editor when encrypting, or paste the JWE token when decrypting.
5. Set the header options you need, such as Key id (kid) or Serialization.
6. Press Run and read the token or the recovered payload in the Output tab.

## Inputs
The payload text when encrypting, or the JWE token when decrypting. The Key is the recipient's public key or a shared secret to encrypt, and the private key or the same shared secret to decrypt. For the dir algorithm and the AES key wrap algorithms the key is raw bytes, so set Key encoding to Hex or Base64. For PBES2 the key is the password. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

In an input or output editor containing a complete JSON object, hover over a top-level numeric `iat`, `nbf` or `exp` value to see its UTC time. This does not establish that the payload is a JWT or validate it. Hover is unavailable for compact tokens, reports, duplicate JSON keys, documents over 65,536 UTF-16 code units, numeric tokens over 128 characters and values outside the supported time range.

## Options
### Algorithm
Values: jwe. Default: jwe. Shown: always.

JWE has one operation, so the list has a single entry.

### Direction
Values: Encrypt, Decrypt. Default: Encrypt. Shown: always.

Encrypt makes a JWE from the payload. Decrypt recovers the payload and the protected header.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Keep Raw for a JSON payload or a compact token.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes the token or the payload as text when it is printable, and Hex otherwise.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The recipient key. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with every key type, because JWE chooses its algorithms in other options. Pick a type that fits Key management (alg): RSA for the RSA algorithms, AES for the AES key wrap and dir algorithms, and EC, X25519, or X448 for ECDH-ES. When Direction is Encrypt, Use Key fills the field with the public key, and Copy Private Key keeps the private half for decrypting. When Direction is Decrypt, it fills the private or secret key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Keep Automatic for PEM and JWK keys. Choose Hex or Base64 for a raw symmetric key, for example 32 bytes for A256KW.

### Key password
Values: text, masked. Default: empty. Shown: always.

The password of an encrypted private key. Leave it empty for an unencrypted key.

### Key management (alg)
Values: RSA1_5, RSA-OAEP, RSA-OAEP-256 (default), RSA-OAEP-384, RSA-OAEP-512, A128KW, A192KW, A256KW, A128GCMKW, A192GCMKW, A256GCMKW, dir, ECDH-ES, ECDH-ES+A128KW, ECDH-ES+A192KW, ECDH-ES+A256KW, PBES2-HS256+A128KW, PBES2-HS384+A192KW, PBES2-HS512+A256KW. Default: RSA-OAEP-256. Shown: always.

How the content key is protected or agreed. RSA1_5 is legacy and exposed to padding-oracle attacks, so prefer RSA-OAEP or ECDH-ES.

### Content encryption (enc)
Values: A128CBC-HS256, A192CBC-HS384, A256CBC-HS512, A128GCM, A192GCM, A256GCM (default). Default: A256GCM. Shown: always.

The algorithm that encrypts the payload.

### Serialization
Values: COMPACT, JSON_GENERAL, JSON_FLATTENED. Default: COMPACT. Shown: always.

The token format. Compact is the dotted string. The JSON forms are objects.

### Use alg and enc from the token header
Values: on or off. Default: off. Shown: when Direction is Decrypt.

When on, Key management (alg) and Content encryption (enc) are read from the header of the token in the Input editor, so you do not have to match them by hand. Leave it off to accept only the algorithms you chose.

### Key id (kid)
Values: text. Default: empty. Shown: always.

Written to the header as `kid`.

### Type (typ)
Values: text. Default: empty. Shown: always.

Written to the header as `typ`, for example `JWT`.

### Content type (cty)
Values: text. Default: empty. Shown: always.

Written to the header as `cty`.

### Compression (zip)
Values: NONE, DEF. Default: NONE. Shown: always.

DEF compresses the payload with deflate before encryption.

### Custom headers (JSON)
Values: a JSON object. Default: empty. Shown: always.

Extra header members. The text must be valid JSON.

### PBES2 salt length
Values: a whole number of 8 or more. Default: 16. Shown: always. Used by the PBES2 algorithms.

The length of the random salt that PBES2 puts in the header.

### PBES2 iteration count
Values: a whole number from 1000 to 1000000. Default: 10000. Shown: always. Used by the PBES2 algorithms.

The number of iterations that PBES2 uses to derive the key from the password. Decryption rejects values above 1000000.

## Output
| Tab | Shows |
|---|---|
| Output | The JWE token when encrypting, or the recovered payload when decrypting. The output is text. |
| Preview | Nothing separate. JWE has no preview. |
| Details | The algorithm and encryption used, the serialization when encrypting, and the protected header when decrypting. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. JWE has no IV or salt option. The tool generates a random content key and a random IV for every JWE, and the PBES2 algorithms also generate a random salt. All of them travel inside the token: the IV is a segment of the token and the salt is in the protected header. Details do not list them. Open the token in JOSE Decoder to see the segments and their sizes.

## Using the output
Copy Output copies the token or the payload. Save Output writes it to a file. Use as Input moves the output into the Input editor. To decrypt, press Use as Input and set Direction to Decrypt. Send Output To passes the token to JOSE Decoder, and a pipeline chains several steps. Save the algorithms and header options as a Preset. A key saved in a Preset is encrypted when a Master Password is set.

## Examples
### Encrypt with A128KW and A128GCM
Input: `{"sub":"1234567890","name":"John Doe","role":"tester"}` · Options: Direction = Encrypt, Key management (alg) = A128KW, Content encryption (enc) = A128GCM, Key = `000102030405060708090a0b0c0d0e0f`, Key encoding = Hex, Serialization = COMPACT

Output: a compact token of five Base64URL parts separated by dots. The random IV makes it differ on every run.

[Try this example](devutils:example/a128kw-a128gcm-encrypt)

## Limits and errors
Key management (alg) and Content encryption (enc) must be on the lists above. The key must fit the algorithm: an A128KW key has 16 bytes, and an RSA key must be a private key to decrypt. Custom headers (JSON) must be valid JSON. When decrypting, a token whose header names different algorithms than the options is rejected, and a PBES2 iteration count above 1000000 is rejected. A token that was altered, or the wrong key, fails with an integrity error. JWE has no verify operation, so that failure is shown as an error, not as an Invalid banner.

## Related utilities
- [JOSE Decoder](devutils:open/crypto.jose-decode)
- [JWS](devutils:open/crypto.jws)
- [JWT](devutils:open/crypto.jwt)
- [JWK](devutils:open/crypto.jwk)
- [Key Generator](devutils:open/crypto.keygen)
