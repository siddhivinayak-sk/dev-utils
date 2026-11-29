# JOSE Decoder

## Purpose
Decode any JOSE token, whether a JWS, a JWE, or a plain JWT, and show its structure without needing a key. This is a read-only inspection aid.

## Inputs
- A compact JOSE token pasted as text.

## Outputs
- The token type and the number of segments.
- The decoded protected header.
- The decoded payload for a signed token, or the encrypted structure for a JWE.
- The claims when the payload is a JWT.

## Steps
1. Paste the token into the input area.
2. Run the decode operation.
3. Read the header, payload, and claim breakdown.

## Security warnings
- Decoding does not verify the signature or decrypt the content; a decoded payload is not a trusted payload.
- Use the JWS, JWE, or JWT tool with the proper key to confirm authenticity.
