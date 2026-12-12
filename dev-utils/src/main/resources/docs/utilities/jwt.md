# JWT Builder and Decoder

## What it does
Decodes a JSON Web Token without a key and shows its header and claims with readable timestamps, verifies its signature with a key, and builds a new signed token from claims you write as JSON. Build mode can set `iat`, `exp`, `nbf`, and `jti` for you each time it runs.

## When to use it
Use it to read a token from a log or a request, to check that a token was signed by the key you expect, or to produce a fresh test token for an API without editing timestamps or re-entering keys.

## How to use it
1. Choose the Mode: Decode, Verify, or Build.
2. Decode: paste the token into the Input editor. No key is needed, and the result updates as you type.
3. Verify: paste the token, enter the Key (the public key, or the HMAC secret), and optionally set Expected algorithm. Press Run.
4. Build: write the claims as a JSON object in the Input editor, choose the Signing algorithm, enter the Key (the private key, or the HMAC secret), set the time helpers, and press Run.
5. Read the result in the Output tab. In Build mode the output is the token.

## Inputs
In Decode and Verify modes, a JWT of three Base64URL segments separated by dots: `header.payload.signature`. Surrounding whitespace is ignored. In Build mode, a JSON object with the claims, for example `{"sub":"1234567890","name":"John Doe"}`.

In an input or output editor containing a complete JSON object, hover over a top-level numeric `iat`, `nbf` or `exp` value to see its UTC time. This does not validate the token. Hover is unavailable for compact tokens, reports, duplicate JSON keys, documents over 65,536 UTF-16 code units, numeric tokens over 128 characters and values outside the supported time range.

## Options
### Mode
Values: Decode, Verify, Build. Default: Decode. Shown: always.

Decode shows the token without a key. Verify checks its signature with a key. Build signs the claims JSON into a new token. In Decode mode every key and build option is hidden.

### Signing algorithm
Values: the supported JWS algorithms, such as HS256, RS256, PS256, ES256, and EdDSA. Default: HS256. Shown: when Mode is Build.

HS algorithms need a secret. RS, PS, ES, and EdDSA need a private key.

### Expected algorithm
Values: From token header, or one of the supported JWS algorithms. Default: From token header. Shown: when Mode is Verify.

The algorithm the token must use. From token header accepts the `alg` in the token header. Choosing a specific algorithm protects against tokens that claim a different algorithm than you expect.

### Key
Values: an HMAC secret, or an RSA, EC, or EdDSA key as PEM or JWK. Default: empty. Shown: when Mode is Verify or Build.

Build needs the private key. Verify needs the public key, or a private key the public key can be derived from. The field is a secret and is masked.

The field has two buttons. Load from File... reads the key from a file. Generate... opens the key generator dialog for the algorithm you selected and fills in the private key in Build mode, or the public key in Verify mode. When Expected algorithm is From token header, Generate... offers the key types of every JWS algorithm.

### Key format
Values: Auto-detect, Text (UTF-8), Hex, Base64, Base64 URL-safe. Default: Auto-detect. Shown: when Mode is Verify or Build.

Auto-detect reads PEM and JWK keys (text that contains `-----BEGIN` or starts with `{`). For an HMAC secret it then tries Hex, then Base64, and uses the text itself if neither applies. Hex or Base64 is accepted only when the decoded secret is long enough for the algorithm (256, 384, or 512 bits), so a short text secret that happens to look like Hex stays text. Text (UTF-8) always uses the text as the secret. Choose it for an HMAC secret that must not be decoded.

### Key password
Values: the password of an encrypted private key. Default: empty. Shown: when Mode is Build and the Signing algorithm is RS, PS, ES, or EdDSA, or when Mode is Verify and Expected algorithm is not an HS algorithm. With From token header it is shown, because the token algorithm is not known yet.

Leave it empty for unencrypted keys.

### Key ID (kid)
Values: any text. Default: empty. Shown: when Mode is Build.

Written to the `kid` header parameter. Leave empty to omit it.

### Type (typ)
Values: any text. Default: JWT. Shown: when Mode is Build.

Written to the `typ` header parameter. Leave empty to omit it.

### Issued at = now
Values: on, off. Default: on. Shown: when Mode is Build.

Sets the `iat` claim to the time of the run.

### Expires in (seconds)
Values: a whole number from 0 to 31,536,000. Default: 3600. Shown: when Mode is Build.

Sets the `exp` claim to the time of the run plus this many seconds. 0 leaves `exp` as it is in the claims.

### Not before offset (seconds)
Values: a whole number from -86,400 to 86,400. Default: 0. Shown: when Mode is Build.

Sets the `nbf` claim to the time of the run plus this offset. Negative values are in the past. 0 leaves `nbf` as it is in the claims.

### Generate JWT ID
Values: on, off. Default: off. Shown: when Mode is Build.

Sets the `jti` claim to a random UUID on every run.

When a time helper sets a claim that is already in your JSON, the helper value wins and a warning names the claim, for example "The exp claim in the input was replaced by the Expires in (seconds) option." Turn the helper off or set it to 0 to keep your own value.

## Output
| Tab | Shows |
|---|---|
| Output | Decode and Verify: a report with the Header, the Payload, the signature, and the standard claims. Build: the signed token as one line. The output is text. |
| Preview | A table of the standard claims: Issuer (iss), Subject (sub), Audience (aud), Expires (exp), Not before (nbf), Issued at (iat), and JWT ID (jti), with times in ISO 8601 and relative to now. |
| Details | The mode, algorithm, Type (typ), Key ID, signature size, and expired and not-yet-valid flags. Verify adds Verified and, for a failure, Reason. Build adds Header and Claims as compact JSON, Issued at (UTC) and (local time), Not valid before (UTC) and (local time), Expires at (UTC) and (local time), and Expires, which reads such as "in 59 min 59 s", "expired 5 min ago", or "no expiry". |
| History | The earlier runs of this tab, each restorable. |

In Verify mode a banner above the output shows Valid or Invalid. The banner is Invalid for a bad signature, a different algorithm than expected, and `alg` none. It is also Invalid when the signature is correct but the token has expired or is not yet valid, with a reason such as "The signature is valid, but the token expired at ...". In that case Details still shows Verified = Yes.

## Using the output
Copy Output copies the token or report. Save Output writes it to a file. Use as Input moves the token into the Input editor so you can decode or verify the token you just built. Send Output To passes the token to another utility such as JWT Security Inspector. A pipeline chains several steps. Save the mode, algorithm, key, and time helpers as a Preset to rebuild tokens later, as described in the guide below.

In Decode mode the utility auto-runs 400 ms after each change. Verify and Build run when you press Run, so a key is not used and a token is not signed on every keystroke.

### Guide: build a token, save it as a Preset, and rebuild a fresh token later
1. Choose Mode = Build and Signing algorithm = RS256.
2. In the Input editor, write the claims, for example `{"sub":"1234567890","name":"John Doe","role":"tester"}`.
3. Create a key. Either click Generate... next to Key and pick an RSA key type, or open the [Key Generator](devutils:open/crypto.keygen), generate an RSA key pair as PEM, and copy the private key into Key. Leave Key format on Auto-detect.
4. Optionally set Key ID (kid) and keep Type (typ) as JWT. Keep Issued at = now on, set Expires in (seconds) to 3600, and turn on Generate JWT ID if you want a unique `jti`.
5. Press Run. The token appears in the Output tab. In Details, check the header, the claims, the UTC and local times, and Expires, which shows the time left.
6. Open the Presets menu and choose to save a Preset. Give it a name and turn on Include input text so the claims are saved too. The Key is a secret. Secrets in a Preset are stored per Master Password, so they can be restored only while that Master Password is in use.
7. Later, open the Preset from the Presets menu in any tab of this utility, and press Run. The token is signed again with the saved key and claims, and `iat` and `exp` are computed from the time of this run. A token built from the Preset an hour later therefore has a new `iat`, and `exp` is again `iat` plus 3600. You do not edit any timestamp.
8. To check the token, press Use as Input, set Mode = Verify, enter the public key, and press Run. A valid, unexpired token shows Valid.

## Examples
### Decode a token
Input: a sample HS256 token · Options: Mode = Decode

Output: the header (`HS256`, `JWT`), the payload with `sub`, `name`, and `iat`, and the signature. The report states that the signature was not verified.

[Try this example](devutils:example/decode-token)

### Verify an HS256 token
Input: the same token · Options: Mode = Verify, Expected algorithm = HS256, Key = the sample secret, Key format = Text (UTF-8)

Output: the report ends with "Signature verified with HS256." The banner shows Valid. The sample token has no `exp`, so it does not expire. The `iat` of 2018 is only informational.

[Try this example](devutils:example/verify-hs256)

### Build an HS256 token
Input: `{"sub":"1234567890","name":"John Doe","role":"tester"}` · Options: Mode = Build, Signing algorithm = HS256, Key = the sample secret, Key format = Text (UTF-8), Type (typ) = JWT, Issued at = now = on, Expires in (seconds) = 3600, Not before offset (seconds) = 0, Generate JWT ID = on

Output: a signed token. Its claims contain `iat`, `exp` one hour later, and a random `jti`.

[Try this example](devutils:example/build-hs256)

## Limits and errors
A token must have exactly three Base64URL segments, and its header and payload must be JSON objects with an `alg` in the header. Errors name the segment and position. Build needs a JSON object as input and a key, and reports an unusable key (wrong type, wrong size, wrong password) on the Key option. A token with `alg` none cannot be verified and is shown as Invalid. Expires in is limited to one year (31,536,000 seconds) and Not before offset to one day either way. The decoded claims are not trusted until the signature is verified.

## Related utilities
- [JWT Security Inspector](devutils:open/jwt-inspector)
- [Key Generator](devutils:open/crypto.keygen)
- [Base64 Encoder/Decoder](devutils:open/base64)
- [Timestamp Converter](devutils:open/timestamp)
