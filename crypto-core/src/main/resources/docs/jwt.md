# JWT Tool

## Purpose
Build a JSON Web Token from a set of claims and validate an incoming token, covering both signed (JWS) and encrypted (JWE) tokens.

## Inputs
- Token type, signed or encrypted, and the algorithm.
- Registered and custom claims, such as issuer, subject, audience, and expiry.
- The signing or encryption key, and for validation the verification key.
- For validation, the token and the expected issuer, audience, and clock settings.

## Outputs
- In Build direction, the compact JWT.
- In Validate direction, the decoded claims and a pass or fail against the expected values.

## Steps
1. Choose a signed or encrypted token and the algorithm.
2. Enter the claims.
3. Load the signing or encryption key.
4. To build, run and copy the token.
5. To validate, paste the token, set the expected issuer and audience, and run.

## Security warnings
- Always validate the expiry, issuer, and audience; a structurally valid token can still be the wrong one.
- Pin the accepted algorithms so a token cannot be accepted under "none" or a swapped scheme.
- Nested JWTs require `cty=JWT` for RFC 7519 interoperability. If it is omitted, explicitly select nested mode when validating instead of detecting mode from the header.
