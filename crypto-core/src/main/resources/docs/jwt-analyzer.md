# JWT Analyzer

## Purpose
Examine a JWT and report its header, claims, timing, and signing algorithm, flagging common weaknesses without needing the key.

## Inputs
- A JWT pasted as text.
- Optionally the current time to evaluate expiry and not-before claims.

## Outputs
- The decoded header and claims.
- The signing algorithm and whether it is strong, weak, or "none".
- Timing findings, such as an expired token or one not yet valid.
- A list of risk notes.

## Steps
1. Paste the token.
2. Run the analyze operation.
3. Read the claim table and the timing summary.
4. Review the risk notes before trusting the token.

## Security warnings
- An "alg" of "none" means the token is unsigned and must be rejected.
- The analyzer does not verify the signature; confirm authenticity in the JWT or JWS tool with the key.
