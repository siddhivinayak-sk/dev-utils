# JWS

## What it does
Signs a payload into a JSON Web Signature (JWS) token and verifies a JWS with the matching key. It supports HS256, HS384, HS512, RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES256K, ES384, ES512, and EdDSA, in compact, general JSON, and flattened JSON serializations, with optional detached and unencoded (b64=false) payloads.

## When to use it
Use it to sign test claims, to check the signature of a token with a known key, or to reproduce a signature from another system to find a difference in key, algorithm, or header.

## How to use it
1. Choose the Algorithm, for example HS256 or RS256.
2. Set Direction to Sign or Verify.
3. Enter the Key. For HS algorithms it is a shared secret. For the others, load the private key to sign or the public key to verify, with Load from File... or Generate....
4. Type the payload into the Input editor when signing, or paste the JWS token when verifying.
5. Set the header options you need, such as Key id (kid), Type (typ), and Serialization.
6. Press Run. Copy the token from the Output tab, or read the Valid or Invalid banner above the output when verifying.

## Inputs
The payload text when signing, or the JWS token when verifying. For a detached payload, the token has an empty payload part and the payload goes in Additional data when verifying. The Key is a shared secret of at least 256, 384, or 512 bits for HS256, HS384, or HS512, or a key pair member for the other algorithms. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

## Options
### Algorithm
Values: HS256 (default), HS384, HS512, RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES256K, ES384, ES512, EdDSA. Default: HS256. Shown: always.

The signing algorithm. When verifying, the token header must name the same algorithm, so a token cannot switch schemes.

### Direction
Values: Sign, Verify. Default: Sign. Shown: always.

Sign makes a JWS from the payload. Verify checks a JWS and returns its payload.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Keep Raw for a JSON payload or a compact token.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes the token or the payload as text when it is printable, and Hex otherwise.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The signing or verification key. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with only the key types the algorithm accepts: HMAC keys of enough size for HS algorithms, RSA keys for RS and PS, the matching curve for ES256, ES384, and ES512, and Ed25519 or Ed448 for EdDSA. When Direction is Sign, Use Key fills the field with the private or secret key, and Copy Public Key gives you the key for verifiers. When Direction is Verify, it fills the public key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Raw uses the typed text as the secret for HS algorithms, for example `my-secret`. Hex and Base64 decode a secret first. Keep Automatic for PEM and JWK keys.

### Key password
Values: text, masked. Default: empty. Shown: when Algorithm is an RS, PS, ES, or EdDSA algorithm.

The password of an encrypted private key. Leave it empty for an unencrypted key. HS algorithms use a shared secret and have no key password.

### Additional data
Values: text. Default: empty. Shown: always. Used when Direction is Verify.

The detached payload. Leave it empty unless the token was made with Detached payload.

### Additional data encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Raw. Shown: always.

How the Additional data text is read.

### Key id (kid)
Values: text. Default: empty. Shown: always.

Written to the header as `kid`.

### Type (typ)
Values: text. Default: empty. Shown: always.

Written to the header as `typ`, for example `JWT`.

### Content type (cty)
Values: text. Default: empty. Shown: always.

Written to the header as `cty`.

### Serialization
Values: COMPACT, JSON_GENERAL, JSON_FLATTENED. Default: COMPACT. Shown: always.

The token format. Compact is the dotted string. The JSON forms are objects.

### Detached payload
Values: on, off. Default: off. Shown: always.

Leaves the payload out of the token. It needs the compact serialization. To verify a detached token, give the payload in Additional data.

### Base64url payload (b64)
Values: on, off. Default: on. Shown: always.

On encodes the payload as Base64URL, which is the standard form. Off signs the payload as it is (RFC 7797).

## Output
| Tab | Shows |
|---|---|
| Output | The JWS token when signing, or the verified payload when verifying. The output is text. |
| Preview | Nothing separate. When verifying, a green Valid or red Invalid banner appears above the output. |
| Details | The algorithm, and the serialization, detached, and b64 settings when signing. When verifying, the result, the header, and for an algorithm mismatch the expected and the header algorithm. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. JWS generates no IV, nonce, or salt. ECDSA signatures and PSS signatures use fresh randomness, so signing twice can give different tokens. HS algorithms and EdDSA are deterministic.

## Using the output
Copy Output copies the token or the payload. Save Output writes it to a file. Use as Input moves the output into the Input editor. To verify, press Use as Input and set Direction to Verify. Send Output To passes the token to JOSE Decoder or JWT, and a pipeline chains several steps. Save the algorithm and header options as a Preset. A key saved in a Preset is encrypted when a Master Password is set.

## Examples
### Sign with HS256
Input: `{"sub":"1234567890","name":"John Doe","role":"tester"}` · Options: Algorithm = HS256, Direction = Sign, Key = `dev-utils-sample-secret-key-0123456789`, Key encoding = Raw, Type (typ) = JWT, Serialization = COMPACT

Output: a compact token of three Base64URL parts separated by dots, starting with `eyJ`. HS256 always gives the same token for the same inputs.

[Try this example](devutils:example/hs256-sign)

### Verify an HS256 token
Input: a sample token · Options: Algorithm = HS256, Direction = Verify, Key = the sample secret, Key encoding = Raw

Result: the green Valid banner, and the payload in the Output tab. Change one character of the token and run again to see the red Invalid banner.

[Try this example](devutils:example/hs256-verify)

## Limits and errors
A token that does not verify is a normal result. The tool shows the red Invalid banner with the reason "The signature does not match the input and the public key", or, when the header names another algorithm, "The header algorithm ... does not match the expected algorithm ...". The output stays empty and no error notice appears. Errors appear only when the run cannot happen: a missing Key, an HS key shorter than the algorithm needs, a private key where a public key is needed, Detached payload with a JSON serialization, or a token that is not well formed. Never accept the none algorithm, and pin the algorithms you accept.

## Related utilities
- [JOSE Decoder](devutils:open/crypto.jose-decode)
- [JWT](devutils:open/crypto.jwt)
- [JWE](devutils:open/crypto.jwe)
- [Digital Signatures](devutils:open/crypto.signature)
- [Key Generator](devutils:open/crypto.keygen)
