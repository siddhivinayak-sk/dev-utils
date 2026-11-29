# JWS Tool

## Purpose
Sign a payload into a JSON Web Signature token and verify a JWS token with the matching key.

## Inputs
- Signing algorithm, such as HS256, RS256, PS256, ES256, or EdDSA.
- The signing key, a shared secret for HMAC or a key pair for the public-key schemes.
- The payload to sign, or the JWS token to verify.

## Outputs
- In Sign direction, the compact JWS token.
- In Verify direction, a valid or invalid result with the decoded header and payload.

## Steps
1. Select the signing algorithm.
2. Load the signing key or the verification key.
3. Provide the payload or the token.
4. Run the operation.
5. Copy the token or read the verification result.

## Security warnings
- The "none" algorithm produces an unsigned token and offers no protection; reject it on verification.
- Verify the token's algorithm against an expected list so an attacker cannot downgrade or switch schemes.
