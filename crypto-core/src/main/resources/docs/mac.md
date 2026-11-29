# MAC Tool

## Purpose
Create and verify a Message Authentication Code, a keyed tag that proves a message came from someone holding the shared key and was not altered.

## Inputs
- Algorithm, such as HMAC with SHA-256, SHA-384, or SHA-512.
- A secret key, entered or loaded, with its own encoding.
- Input data as text or a file.
- For verification, the expected MAC value.

## Outputs
- In Generate direction, the computed MAC in the chosen encoding.
- In Verify direction, a match or mismatch result.

## Steps
1. Select the MAC algorithm.
2. Load or enter the secret key.
3. Provide the message as text or a file.
4. To generate, run the operation and copy the MAC.
5. To verify, paste the expected MAC and run to compare.

## Security warnings
- HMAC built on MD5 or SHA-1 is legacy; prefer a SHA-2 or SHA-3 digest.
- Compare MAC values in constant time and never reveal how many bytes matched.
