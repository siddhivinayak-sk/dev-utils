# Signature Tool

## Purpose
Sign data with a private key to prove origin and integrity, and verify a signature with the matching public key.

## Inputs
- Algorithm, such as RSA PSS, RSA PKCS#1 v1.5, ECDSA, EdDSA, or ML-DSA.
- A private key for signing or a public key for verification.
- The message as text or a file.
- For verification, the signature value and its encoding.

## Outputs
- In Sign direction, the signature in the chosen encoding.
- In Verify direction, a valid or invalid result.

## Steps
1. Select the signature algorithm.
2. Load the private key to sign or the public key to verify.
3. Provide the message.
4. To sign, run and copy the signature.
5. To verify, paste the signature and run to check it.

## Security warnings
- RSA PKCS#1 v1.5 signatures are legacy; prefer RSA PSS or an elliptic-curve scheme for new work.
- ECDSA requires a unique random value per signature; a repeated value can leak the private key.
