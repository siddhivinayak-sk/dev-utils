# Asymmetric Tool

## Purpose
Encrypt data with a public key so that only the matching private key can decrypt it. This suits small payloads such as keys or short messages.

## Inputs
- Algorithm and padding, such as RSA with OAEP or the legacy PKCS#1 v1.5.
- A public key for encryption or a private key for decryption.
- The plaintext or ciphertext as text or a file.

## Outputs
- In Encrypt direction, the ciphertext in the chosen encoding.
- In Decrypt direction, the recovered plaintext, or a padding error.

## Steps
1. Select the algorithm and padding.
2. Load the public key to encrypt or the private key to decrypt.
3. Provide the input data.
4. Run the operation and read the result.

## Security warnings
- RSA PKCS#1 v1.5 encryption is legacy and vulnerable to padding-oracle attacks; prefer OAEP.
- Asymmetric ciphers handle only small inputs. For larger data, encrypt a random key here and the data with the Symmetric Tool.
