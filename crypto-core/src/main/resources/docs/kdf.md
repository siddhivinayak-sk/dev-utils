# Key Derivation

## Purpose
Derive one or more keys of a chosen length from an existing secret or password, so that a single secret can yield separate keys for distinct uses.

## Inputs
- Function, HKDF (SHA-256, SHA-384, SHA-512) or PBKDF2.
- The input secret or password.
- A salt, and for HKDF an optional info or context string.
- The desired output length in bytes, and for PBKDF2 the iteration count.

## Outputs
- The derived key material in the chosen encoding.
- The output length that was produced.

## Steps
1. Select HKDF or PBKDF2 and the hash.
2. Enter the input secret.
3. Provide the salt and, for HKDF, the info string.
4. Set the output length and, for PBKDF2, the iterations.
5. Run the operation and copy the derived key.

## Security warnings
- Use a unique salt per derivation; reusing a salt links derived keys together.
- For low-entropy passwords prefer a high PBKDF2 iteration count or a dedicated password hash instead.
