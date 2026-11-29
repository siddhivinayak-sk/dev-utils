# Random Generator

## Purpose
Generate cryptographically secure random values from the system secure random source: raw bytes, symmetric keys, initialization vectors, UUIDs, and passwords.

## Inputs
- Output kind, such as random bytes, a key of a given length, an IV, a UUID, or a password.
- The length or size for byte and key outputs.
- For passwords, the length and the character classes to include.
- Output encoding, such as hex or Base64, where applicable.

## Outputs
- The generated value in the requested encoding.

## Steps
1. Select the kind of value to generate.
2. Set the length and any character options.
3. Choose the output encoding.
4. Run to generate and copy the value.
5. Run again for a fresh value.

## Security warnings
- Values come from a secure random source; do not replace them with predictable counters or timestamps.
- Treat generated keys and passwords as secrets and store them safely.
