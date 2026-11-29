# JWT Security Inspector

## What it does
Decodes a JSON Web Token without needing a key and reports common weaknesses by inspection. It shows the header, payload, algorithm, signature, and standard claims with readable times, and lists security findings. It also tests the signature against candidate HMAC secrets you supply. It carries over the checks of the former JWT Analyzer. It makes no network calls.

This is a security tool. See the authorized-use notice below.

## When to use it
Use it to review a token from a test or assessment you are authorized to run: spot unsigned tokens, weak or deprecated algorithms, risky headers, long lifetimes, secrets inside claims, and guessable HMAC secrets.

## How to use it
1. Paste the token into the first editor, Token. It has the form `header.payload.signature`.
2. Optionally paste candidate HMAC secrets into the second editor, Candidate secrets, one per line (optional).
3. Optionally fill in Signer public key (PEM or JWK) to test for algorithm confusion.
4. Press Run. Auto-run is off for this utility because the secret test can take time.
5. Read the report in the Output tab and the claims in the Preview tab.

Authorized-use notice: because this is a security tool, a banner at the top of the tab reads "Use this tool only on systems and data you are authorized to test." It asks you to inspect only tokens you have permission to test. Dismiss hides the banner for this tool. The choice is remembered in later sessions. The report also starts with a line that repeats this request.

## Inputs
Two editors. Token (first editor) holds a compact JWT of three Base64URL segments. Candidate secrets, one per line (optional) (second editor) holds the secrets to try, one per line. This editor replaced the old wordlist option. Blank lines are skipped. Encrypted tokens (JWE) are not supported.

## Options
### Signer public key (PEM or JWK)
Values: free text, a public key in PEM or JWK form. Default: empty. Shown: always.

Used to check for algorithm confusion. For a token signed with RS, PS, ES, or ED algorithms the report flags the risk that a server could accept the public key as an HMAC secret. For an HMAC token the tool tries the key in several forms (as supplied, with and without a trailing newline, and as DER bytes) and confirms the confusion when the signature verifies. A key that cannot be parsed is reported as a finding.

## Output
| Tab | Shows |
|---|---|
| Output | A text report: the authorized-use line, the header, the payload, the algorithm, the signature in Base64URL and hex, the security findings, the standard claims, and the secret test result. |
| Preview | A table of the standard claims present: iss, sub, aud, exp, nbf, iat, jti. Time claims show an ISO time and a relative time. |
| Details | Algorithm, Unsecured (alg none), Algorithm confusion possible, Algorithm confusion confirmed, Confirmed key form, Public key status, Missing claims, Finding identifiers, Secret wordlist, Wordlist entries tested, Wordlist truncated, Secret found, and Wordlist line with the secret. |
| History | The earlier runs of this tab, each restorable. |

Findings use these identifiers in Finding identifiers:

- `alg-none`: the token is unsigned (alg none or missing).
- `alg-deprecated`: the algorithm is RSA1_5, RS1, or HS1.
- `alg-hmac-secret`: an HS algorithm, whose strength depends on a long random shared secret.
- `header-jku`, `header-x5u`, `header-jwk`: headers that can point verification at an attacker-controlled key.
- `header-kid`: a `kid` header that may enable key injection or path manipulation if it is not validated.
- `exp-missing`: no `exp` claim. `exp-expired`: the token has expired.
- `exp-long`: the lifetime from `iat` or `nbf` to `exp` is longer than 24 hours.
- `claim-<name>`: a readable claim named like a secret, such as password, secret, api_key, access_token, refresh_token, or private_key.

The report also flags a not-yet-valid `nbf`, missing time claims, unusable time values, algorithm confusion, and a weak HMAC secret found by the secret test.

## Using the output
Copy Output copies the report. Save Output writes it to a file. Use as Input moves the report into the Token editor. Send Output To passes the report to another tool, and a pipeline chains several steps. Save the options as a Preset to reuse them.

## Examples
### Test a token against a short wordlist
Token: the sample HS256 token. Candidate secrets: `secret`, `password`, `123456`, and the real secret on the last line. Options: Signer public key = empty

Output: the report with the finding "Weak HMAC secret found at line 4" and the secret.

[Try this example](devutils:example/weak-secret-check)

## Limits and errors
Only compact signed or unsigned tokens are accepted. A token that is not three Base64URL segments, or whose header or payload is not a JSON object, is reported with the line and column of the problem. The secret test runs only for HS256, HS384, and HS512 tokens and is skipped otherwise. It tests up to 10,000 candidates and notes when the list was cut. A cancelled run reports how many secrets were tested. The tool never verifies a signature against a trusted key and does not make a trust decision.

## Related utilities
- [JWT Builder and Decoder](devutils:open/jwt)
- [Hash Identifier](devutils:open/hash-identifier)
- [Base64 Encoder/Decoder](devutils:open/base64)
