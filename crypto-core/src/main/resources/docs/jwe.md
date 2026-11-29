# JWE Tool

## Purpose
Produce and read JSON Web Encryption tokens, which carry an encrypted and integrity-protected payload in compact form.

## Inputs
- Key management algorithm, such as RSA-OAEP, ECDH-ES, or a direct symmetric key.
- Content encryption algorithm, such as A256GCM or A128CBC-HS256.
- The recipient key for encryption or the matching key for decryption.
- The payload to encrypt, or the JWE token to decrypt.

## Outputs
- In Encrypt direction, the compact JWE token.
- In Decrypt direction, the recovered payload and the protected header.

## Steps
1. Select the key management and content encryption algorithms.
2. Load the recipient key to encrypt or the private key to decrypt.
3. Provide the payload or the token.
4. Run the operation.
5. Copy the token or the recovered payload.

## Security warnings
- RSA1_5 key management is legacy and exposed to padding-oracle attacks; prefer RSA-OAEP or ECDH-ES.
- Decryption fails if the token was altered, which is the integrity protection working as intended.
