# JOSE Unwrap and Wrap
## What it does
Works on JOSE tokens in one step. Unwrap takes a JWT or a JWE (compact or JSON serialization), decrypts it when it is encrypted, decodes the header and claims, verifies the signature, and checks the time claims, issuer, audience and algorithm. A JWE that contains a signed JWT (a nested token) is handled in the same run. Wrap does the reverse: it turns a JSON body into a signed JWT, an encrypted JWE, or a signed and encrypted nested token.
## When to use it
Use Unwrap to read an identity-provider token that is encrypted and signed without decrypting and decoding in separate tools, to find out why a token is rejected, and to look at the JWE header and the inner JWS header side by side. Use Wrap to produce a test token with the algorithms and keys you choose.
## How to use it
1. Choose the Mode, Unwrap or Wrap.
2. Unwrap: paste the token into the Input editor. Enter the Decryption key for a JWE and the Verification key for the signature. Leave the Verification key empty to only decode the token.
3. Wrap: type the JSON body into the Input editor, choose what to Produce, and enter the Signing key, the Encryption key or both.
4. Set the optional checks (Unwrap) or header fields (Wrap). Only the options that apply to the chosen Mode and output are shown.
5. Press Run. Read the verdict and the findings in Details, and the result in Output and Preview.
### Keys
Keys can be PEM (public, private or certificate), a JWK, a JWKS, or a shared secret. A shared secret is read according to Shared secret format; with Automatic (the default) every reading is tried. A PEM body pasted without its `-----BEGIN …-----` and `-----END …-----` lines, a block missing its footer, or a block pasted on one line is recognised by trying each standard header (PRIVATE KEY, RSA PRIVATE KEY, EC PRIVATE KEY, DSA PRIVATE KEY, PUBLIC KEY, RSA PUBLIC KEY, CERTIFICATE, CERTIFICATE REQUEST). OpenSSH private keys, `ssh-ed25519 AAAA…` public keys and SSH2 public keys are also accepted. The keys entered for Unwrap (decryption and verification key) are carried over to Wrap (encryption and signing key) and back, so switching Mode keeps them; a private key is never replaced by a public key. A preset applied to a tab that is in use keeps the current Mode, so one preset serves both Wrap and Unwrap. When a JWKS is supplied, the key is chosen by the `kid` header of the token. Shared secrets, passwords and private keys are secret options: they are masked, kept out of saved sessions, and stored only in presets, with the protection of the master password if you enabled it.
### Unwrap and the safety findings
Unwrap never trusts a token only because it decoded. A signature is reported as Verified, Not verified (no verification key), Verification failed, Unsigned (`alg` is `none`), or Not signed (encrypted only). Claims that are shown without a verified signature are marked as for inspection only. The following situations are reported as findings:
- The header `alg` is `none`. The token is unsigned and untrusted and is never marked as verified.
- The header `alg` is not in Allowed signature algorithms, or it does not match the type of the key (for example an RSA algorithm with a shared secret). The signature is not verified.
- A PEM public key is supplied but the header `alg` is HMAC. This is the key-type confusion attack pattern. The PEM text is not used as a shared secret.
- The JWE header has a PBES2 `p2c` iteration count above the maximum of 1,000,000. The token is not decrypted.
- The JWE header has `zip` set to `DEF` and the inflated payload would exceed 10 MiB. Only `DEF` is supported, and the size limit protects against decompression bombs.
- The token uses an unencoded payload (`b64` set to false, RFC 7797), or has critical header parameters (`crit`) that are not supported. These are reported and not processed.
- The JWE uses RSA1_5, a legacy algorithm that is considered unsafe.
- A claim differs from Expected alg, Expected iss or Expected aud. Each mismatch is a separate finding.
- The decrypted payload is a signed JWT but the JWE header has no `cty` of `JWT`. The payload is still treated as a nested JWT.
- The payload is encrypted but not signed, or the payload is not a JSON object.
### Failing stages
A failure names its stage: parsing, key loading, decryption, verification, signing or encryption. If decryption fails, no partial output is shown. If verification fails, the decoded header and claims are still shown and marked as untrusted.
### Time checks
When the claims contain `exp`, `nbf` or `iat`, each is checked against the current time with the Clock skew, and each result appears in Details and in Preview as a passed or failed check. A claim that is not a number is reported.
## Inputs
Unwrap: the token. A compact JWT has three segments and a compact JWE has five. A JWE in general or flattened JSON serialization is also accepted. A JWS in JSON serialization is not accepted. Use the compact form. Wrap: the JSON body. It must be a JSON object, unless you produce only a JWE and do not add standard claims. In that case any text is encrypted as it is.

In an input or output editor containing a complete JSON object, hover over a top-level numeric `iat`, `nbf` or `exp` value to see its UTC time. This does not validate the token. Hover is unavailable for compact tokens, reports, duplicate JSON keys, documents over 65,536 UTF-16 code units, numeric tokens over 128 characters and values outside the supported time range.
## Options
### Mode
Values: Unwrap, Wrap. Default: Unwrap. Shown: always.
Unwrap decrypts, decodes and verifies a token. Wrap creates one.
### Token type
Values: Auto-detect, JWT (signed), JWE (encrypted). Default: Auto-detect. Shown: when Mode is Unwrap.
Auto-detect treats five segments or a JSON object with encrypted members as a JWE and three segments as a JWT. If the type you choose differs from what the input is, the run is refused and both are named.
### Decryption key
Values: PEM private key, JWK, JWKS or shared secret. Default: empty. Shown: when Mode is Unwrap. Secret.
Required for a JWE. The key is chosen by `kid` when you supply a JWKS.
### Verification key
Values: PEM public key, JWK, JWKS or shared secret. Default: empty. Shown: when Mode is Unwrap. Secret.
With no key, the token is only decoded and the signature is shown as Not verified.
### Shared secret format
Values: Automatic, Text, Base64, Base64URL, Hexadecimal, Base32. Default: Automatic. Shown: always.

Automatic tries every reading of the secret: hexadecimal, Base64URL, Base64 and Base32 when they decode to a usual key size, and the text itself. It uses the reading that fits the algorithm (for example the 32 bytes that `dir` with A128CBC-HS256 needs) and, when decrypting or verifying, the reading that works. A chosen format is tried first; if the secret does not work that way, the other readings are tried before an error is shown.
How a shared secret is read in every key field. It has no effect on PEM and JWK input.
### Allowed signature algorithms (comma-separated)
Values: a comma-separated list of HS256, HS384, HS512, RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES384, ES512, ES256K and EdDSA. Default: empty, which means the algorithms that match the type of the key. Shown: when Mode is Unwrap.
A token whose `alg` is not in the list is not verified.
### Expected alg
Values: an algorithm name. Default: empty, which means no check. Shown: when Mode is Unwrap.
### Expected iss
Values: an issuer. Default: empty, which means no check. Shown: when Mode is Unwrap.
### Expected aud
Values: an audience. Default: empty, which means no check. Shown: when Mode is Unwrap.
### Clock skew (seconds)
Values: a whole number from 0 to 600. Default: 60. Shown: when Mode is Unwrap.
Applied to the `exp`, `nbf` and `iat` checks.
### Produce
Values: JWT inside a JWE (nested), JWT only, JWE only. Default: JWT inside a JWE (nested). Shown: when Mode is Wrap.
JWT only signs the body. JWE only encrypts the body. The nested form signs the body and encrypts the signed JWT.
### Signing algorithm
Values: HS256, HS384, HS512, RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES384, ES512, EdDSA. Default: RS256. Shown: when Mode is Wrap and a JWT is produced.
`none` is not offered and is refused.
### Signing key
Values: PEM private key, JWK or shared secret. Default: empty. Shown: when Mode is Wrap and a JWT is produced. Secret.
### Custom JWS header fields (JSON)
Values: a JSON object. Default: empty. Shown: when Mode is Wrap and a JWT is produced.
Fields such as `kid` or `typ` that are added to the JWS header.
### Key management algorithm (alg)
Values: RSA1_5, RSA-OAEP, RSA-OAEP-256, RSA-OAEP-384, RSA-OAEP-512, A128KW, A192KW, A256KW, A128GCMKW, A192GCMKW, A256GCMKW, dir, ECDH-ES, ECDH-ES+A128KW, ECDH-ES+A192KW, ECDH-ES+A256KW, PBES2-HS256+A128KW, PBES2-HS384+A192KW, PBES2-HS512+A256KW. Default: RSA-OAEP-256. Shown: when Mode is Wrap and a JWE is produced.
RSA1_5 is legacy and unsafe, and a finding says so. With `dir`, the Encryption key is the content encryption key itself.
### Content encryption (enc)
Values: A128CBC-HS256, A192CBC-HS384, A256CBC-HS512, A128GCM, A192GCM, A256GCM. Default: A256GCM. Shown: when Mode is Wrap and a JWE is produced.
### Encryption key
Values: PEM public key, JWK or shared secret. Default: empty. Shown: when Mode is Wrap and a JWE is produced. Secret.
### Custom JWE header fields (JSON)
Values: a JSON object. Default: empty. Shown: when Mode is Wrap and a JWE is produced.
### Include cty=JWT for nested JWT
Values: on or off. Default: off. Shown: when wrapping a nested JWT.
When on, the JWE header contains `cty=JWT`. When off, custom JWE headers are preserved. RFC 7519 requires `cty=JWT` for nested JWTs, so the tool warns when it is absent or different.
### Agreement PartyUInfo (apu)
Values: text. Default: empty. Shown: when the key management algorithm is one of the ECDH-ES algorithms.
### Agreement PartyVInfo (apv)
Values: text. Default: empty. Shown: when the key management algorithm is one of the ECDH-ES algorithms.
### Compress the payload (zip=DEF)
Values: on or off. Default: off. Shown: when Mode is Wrap and a JWE is produced.
### PBES2 iteration count (p2c)
Values: a whole number from 1 to 1,000,000. Default: 10000. Shown: when the key management algorithm is one of the PBES2 algorithms.
### Add standard claims (iat, exp, jti)
Values: on or off. Default: off. Shown: when Mode is Wrap.
Adds `iat`, `exp` and a random `jti` to the body. The body must then be a JSON object.
### Token lifetime (seconds)
Values: a whole number from 1 to 31,536,000. Default: 3600. Shown: when Mode is Wrap and Add standard claims is on.
## Output
| Tab | Shows |
|---|---|
| Output | Unwrap: the claims as JSON, or the decoded payload as text. Wrap: the token, which is the nested JWE, the JWT or the JWE depending on Produce. |
| Preview | A table with the token type, the JWE protected header, the inner JWS header, the claims and each time check (Unwrap), or the inner signed JWT, JWT header, JWT payload and JWE header (Wrap). |
| Details | The token type, whether it is nested, the algorithms, the signature state, the verified flag, the failed stage and cause, each header, the decrypted JWT, the claims and each token segment, so that you can copy any of them. |
| History | The earlier runs of this tab, each restorable. |
The verdict is valid only when the signature is verified and every check passed. It is invalid when the signature failed or a check failed. When nothing was verified, there is no verdict.
## Using the output
Copy Output copies the claims or the token. Save Output writes it to a file. Use as Input moves the output into the Input editor, which lets you unwrap a token that Wrap just created. Send Output To passes it on, for example to the JWT Builder and Decoder. Keys are not kept in saved sessions.
## Examples
### Unwrap a signed JWT
Input: a compact JWT signed with HS256 · Options: Mode = Unwrap, Verification key = the shared secret, Shared secret format = Automatic
Output: the claims as JSON, with the signature Verified and the time checks in Details.
[Try this example](devutils:example/unwrap-signed)
### Wrap a body into a signed JWT
Input: a JSON object · Options: Mode = Wrap, Produce = JWT only, Signing algorithm = HS256, Add standard claims on
Output: a compact JWT whose payload also has `iat`, `exp` and `jti`.
[Try this wrap example](devutils:example/wrap-signed)
## Limits and errors
Input that is not a JWT or a JWE is refused with a message that says what was expected. JWS in JSON serialization, the unencoded payload form (RFC 7797) and the `none` algorithm for Wrap are not supported. The inflated size of a compressed payload is limited to 10 MiB and the PBES2 iteration count to 1,000,000. The clock skew is limited to 600 seconds. A key that cannot be read, or that does not fit the algorithm, is reported with the option it belongs to. The utility does not fetch keys from a URL. To convert a JWKS from an identity provider, use JWKS to PEM Converter.
## Related utilities
- [JWT Builder and Decoder](devutils:open/jwt)
- [JWT Security Inspector](devutils:open/jwt-inspector)
- [JWKS to PEM Converter](devutils:open/jwks-convert)
