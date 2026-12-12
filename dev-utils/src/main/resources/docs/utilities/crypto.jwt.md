# JWT

## What it does
Builds, signs, encrypts, and validates JSON Web Tokens (JWT) with every supported algorithm and key type. A token can be signed, encrypted, signed then encrypted (nested), or unsecured. It writes registered claims such as `iss`, `sub`, `aud`, `jti`, `exp`, `nbf`, and `iat`, and when validating it checks the signature, the times, the issuer, and the audience.

## When to use it
Use it for advanced claim validation and for algorithms or key types that the JWT Builder and Decoder does not cover, for example encrypted and nested tokens, or to find out which check of a token fails.

## How to use it
1. Set Direction to Create to build a token, or to Decode and validate to read one.
2. Choose Token mode, and then Sign algorithm, or Key management (alg) and Content encryption (enc), to match the mode.
3. Enter the Key. Use Load from File... or Generate... on the Key field. Set Key encoding if the key is raw bytes.
4. To build, fill in the claim options such as Issuer (iss) and Expiry mode (exp). To validate, paste the token into the Input editor and set Expected issuer and Expected audience.
5. Press Run. Copy the token from the Output tab, or read the Valid or Invalid banner above the claims when validating.

## Inputs
When building, the claims come from the options. Custom claims (JSON) adds more, and the Input editor is not used. When validating, the Input editor holds the token. The Key is a shared secret for HS algorithms, otherwise the private key to build and the public key to validate. Key and Key password are secret options. They are masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set.

In an input or output editor containing a complete JSON object, hover over a top-level numeric `iat`, `nbf` or `exp` value to see its UTC time. This does not validate the token. Hover is unavailable for compact tokens, reports, duplicate JSON keys, documents over 65,536 UTF-16 code units, numeric tokens over 128 characters and values outside the supported time range.

## Options
### Algorithm
Values: jwt. Default: jwt. Shown: always.

JWT has one operation, so the list has a single entry.

### Direction
Values: Create, Decode and validate. Default: Create. Shown: always.

Create builds a token from the options. Decode and validate reads the token in the Input editor, verifies it with the Key, and checks its claims. Without a Key, a signed token is only decoded: the claims are shown, and the Invalid banner says that the signature was not verified.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Keep Raw for a token.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the result bytes are written. Automatic writes the token or the claims as text.

### Key
Values: text, shown as a masked summary with Edit..., Load from File..., Generate..., Paste, and Clear buttons. Default: empty. Shown: always.

The signing, encryption, or validation key. It is not needed for the UNSECURED mode, and it is optional when you only want to decode a signed token. Load from File... reads PEM, DER, JWK, PKCS#12, and JKS files. Text files are used as they are. Binary files are converted to PEM, and you are asked for the store password or the entry when needed. Generate... opens the Key Generator with every key type, because the algorithm is chosen in other options. Pick a type that fits the Sign algorithm or Key management (alg). It fills the field with the private or secret key.

### Key encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the Key text is read. Keep Automatic for PEM and JWK keys. Choose Raw, Hex, or Base64 for a shared secret.

### Key password
Values: text, masked. Default: empty. Shown: always.

The password of an encrypted private key. Leave it empty for an unencrypted key.

### Token mode
Values: SIGNED (default), ENCRYPTED, NESTED, UNSECURED. Default: SIGNED. Shown: always.

SIGNED is a JWS. ENCRYPTED is a JWE. NESTED signs and then encrypts. UNSECURED has the none algorithm and no protection, so use it only for authorised tests.

### Sign algorithm
Values: HS256, HS384, HS512, RS256 (default), RS384, RS512, PS256, PS384, PS512, ES256, ES256K, ES384, ES512, EdDSA. Default: RS256. Shown: always. Used by the SIGNED and NESTED modes.

The signing algorithm. When validating, the token must use this algorithm.

### Key management (alg)
Values: RSA1_5, RSA-OAEP, RSA-OAEP-256 (default), RSA-OAEP-384, RSA-OAEP-512, A128KW, A192KW, A256KW, A128GCMKW, A192GCMKW, A256GCMKW, dir, ECDH-ES, ECDH-ES+A128KW, ECDH-ES+A192KW, ECDH-ES+A256KW, PBES2-HS256+A128KW, PBES2-HS384+A192KW, PBES2-HS512+A256KW. Default: RSA-OAEP-256. Shown: always. Used by the ENCRYPTED and NESTED modes.

How the content key is protected or agreed.

### Content encryption (enc)
Values: A128CBC-HS256, A192CBC-HS384, A256CBC-HS512, A128GCM, A192GCM, A256GCM (default). Default: A256GCM. Shown: always. Used by the ENCRYPTED and NESTED modes.

The algorithm that encrypts the claims.

### Key id (kid)
Values: text. Default: empty. Shown: always.

Written to the header as `kid`.

### Include nested content type (cty=JWT)
Values: on or off. Default: off. Shown: when Direction is Create.

For NESTED tokens, adds `cty=JWT` to the outer JWE. RFC 7519 requires this for nested JWT interoperability. When it is off, a warning is shown; validate by selecting NESTED explicitly and leaving header-based mode detection off.

### Issuer (iss)
Values: text. Default: empty. Shown: always.

The `iss` claim.

### Subject (sub)
Values: text. Default: empty. Shown: always.

The `sub` claim.

### Audience (aud, comma-separated)
Values: text. Default: empty. Shown: always.

The `aud` claim. Separate several audiences with commas.

### JWT id (jti)
Values: text. Default: empty. Shown: always.

The `jti` claim.

### Expiry mode (exp)
Values: NONE, ABSOLUTE, OFFSET. Default: NONE. Shown: always.

NONE leaves out `exp`. ABSOLUTE uses Expiry value as a Unix time in seconds. OFFSET adds Expiry value seconds to the current time.

### Expiry value
Values: a whole number. Default: empty. Shown: always.

The seconds for Expiry mode (exp), for example 3600 for one hour with OFFSET.

### Not-before mode (nbf)
Values: NONE, ABSOLUTE, OFFSET. Default: NONE. Shown: always.

The same modes as Expiry mode (exp), for the `nbf` claim.

### Not-before value
Values: a whole number. Default: empty. Shown: always.

The seconds for Not-before mode (nbf).

### Issued-at mode (iat)
Values: NONE, ABSOLUTE, OFFSET. Default: NONE. Shown: always.

The same modes as Expiry mode (exp), for the `iat` claim.

### Issued-at value
Values: a whole number. Default: empty. Shown: always.

The seconds for Issued-at mode (iat).

### Custom claims (JSON)
Values: a JSON object. Default: empty. Shown: always.

Extra claims to add when building. The text must be valid JSON.

### Use mode and algorithms from the token header
Values: on or off. Default: off. Shown: when Direction is Decode and validate.

When on, Token mode, Sign algorithm, Key management (alg), and Content encryption (enc) are read from the token header instead of the options. A nested JWE without `cty=JWT` cannot be identified as nested by its header; leave detection off and select NESTED explicitly. A token whose header says alg none is still reported as not verified unless Token mode is UNSECURED. Leave it off to accept only the algorithms you chose.

### Expected issuer
Values: text. Default: empty. Shown: always. Used when Direction is Decode and validate.

The issuer that a validated token must have. Leave it empty to skip the check.

### Expected audience
Values: text. Default: empty. Shown: always. Used when Direction is Decode and validate.

The audience that a validated token must have. Leave it empty to skip the check.

### Clock skew (seconds)
Values: a whole number from 0 to 600. Default: 0. Shown: always. Used when Direction is Decode and validate.

The tolerance for clock differences when checking `exp` and `nbf`.

## Output
| Tab | Shows |
|---|---|
| Output | The token when building, or the claims as JSON when validating. The output is text. |
| Preview | Nothing separate. When validating, a green Valid or red Invalid banner appears above the output. |
| Details | The mode and algorithm when building. When validating, the mode, whether the token is valid, the header, the claims, and each check with Passed or Failed and its reason. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. JWT has no IV, nonce, or salt option. The ENCRYPTED and NESTED modes generate a random content key and IV, and the PBES2 algorithms generate a random salt. They travel inside the token and are not listed in Details. The UNSECURED mode adds a warning.

## Using the output
Copy Output copies the token or the claims. Save Output writes it to a file. Use as Input moves the token into the Input editor. To validate it, press Use as Input and set Direction to Decode and validate. Send Output To passes the token to JOSE Decoder or JWT Builder and Decoder, and a pipeline chains several steps. Save the mode and claim options as a Preset. A key saved in a Preset is encrypted when a Master Password is set.

## Examples
### Build a signed token
Input: not used · Options: Direction = Forward, Token mode = SIGNED, Sign algorithm = HS256, Key = `dev-utils-sample-secret-key-0123456789`, Key encoding = Raw, Issuer (iss) = `https://issuer.example.com`, Expiry mode (exp) = OFFSET, Expiry value = 3600

Output: a compact token of three Base64URL parts separated by dots, starting with `eyJ`. The claims hold `iss` and an `exp` one hour from the run.

[Try this example](devutils:example/signed-hs256)

## Limits and errors
A token that fails validation is a normal result. The tool shows the red Invalid banner with the reason of each failed check, for example an expired token, a wrong issuer, or "The token could not be verified with the key", and no error notice appears. Errors appear only when the run cannot happen: a missing Key when building or decrypting, an algorithm that is not on the lists, Custom claims (JSON) that are not valid JSON, a Clock skew outside 0 to 600, or an empty token when validating. Always validate the expiry, issuer, and audience, and pin the algorithms you accept, so a token cannot pass under none or a swapped scheme.

## Related utilities
- [JWT Builder and Decoder](devutils:open/jwt)
- [JWT Security Inspector](devutils:open/jwt-inspector)
- [JWS](devutils:open/crypto.jws)
- [JWE](devutils:open/crypto.jwe)
- [JOSE Decoder](devutils:open/crypto.jose-decode)
