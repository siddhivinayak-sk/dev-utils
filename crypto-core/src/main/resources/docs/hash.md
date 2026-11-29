# Hash Tool

## Purpose
Compute a cryptographic digest of a message or file. A hash maps any input to a fixed-size value that is practical to recompute and verify but infeasible to reverse.

## Inputs
- Algorithm, such as SHA-256, SHA-384, SHA-512, SHA3-256, SHA3-512, or the legacy MD5 and SHA-1.
- Input data entered as text or loaded from a file.
- Optional output encoding for the digest, such as hex or Base64.

## Outputs
- The digest encoded as requested.
- The input and output byte lengths.

## Steps
1. Select the hash algorithm.
2. Type the message in the input area or load a file.
3. Choose the output encoding.
4. Run the operation to produce the digest.
5. Copy the digest or save it to a file.

## Security warnings
- MD5 and SHA-1 are deprecated: both have practical collision attacks and must not be used to protect against tampering. They remain only for compatibility with old data.
