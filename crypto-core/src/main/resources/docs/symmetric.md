# Symmetric Tool

## Purpose
Encrypt and decrypt data with a symmetric cipher, where the same key protects and recovers the message. Authenticated modes also detect tampering.

## Inputs
- Algorithm and mode, such as AES in GCM, CBC, or CTR, and ChaCha20-Poly1305.
- A secret key of the required length, entered or loaded.
- An initialization vector or nonce, supplied or generated.
- For authenticated modes, optional associated data.
- The plaintext or ciphertext as text or a file.

## Outputs
- In Encrypt direction, the ciphertext, the IV or nonce, and the authentication tag where applicable.
- In Decrypt direction, the recovered plaintext, or an authentication failure.

## Steps
1. Select the cipher and mode.
2. Load or enter the key and, if needed, the IV or nonce.
3. Provide the input data.
4. For GCM or ChaCha20-Poly1305, add any associated data.
5. Run the operation and read the result.

## Security warnings
- ECB mode is insecure because it leaks patterns in the plaintext; avoid it except for interoperability tests.
- Never reuse a nonce with the same key in GCM or CTR; doing so can destroy confidentiality and integrity.
- DES, 3DES, and RC4 are deprecated and kept only for legacy compatibility.
