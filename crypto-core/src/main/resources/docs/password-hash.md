# Password Hash Tool

## Purpose
Hash a password for storage and later verify a candidate password against a stored hash. These schemes are deliberately slow and salted to resist guessing.

## Inputs
- Algorithm, such as bcrypt, scrypt, Argon2id, PBKDF2, or SHA-crypt.
- Cost parameters for the chosen scheme, such as bcrypt rounds, scrypt N/r/p, or Argon2 memory, iterations, and parallelism.
- The password, and for verification the previously stored encoded hash.

## Outputs
- In Hash direction, a self-describing encoded hash that embeds the algorithm, cost, and random salt.
- In Verify direction, a match or mismatch result.

## Steps
1. Select the password hashing scheme.
2. Set the cost parameters, or keep the recommended defaults.
3. Enter the password.
4. To hash, run the operation and store the encoded output.
5. To verify, paste the stored hash with the candidate password and run.

## Security warnings
- Settings below the OWASP minimum cost trigger a warning; raising the cost makes guessing attacks slower.
- PBKDF2 with SHA-1 is legacy; prefer Argon2id, scrypt, or bcrypt for new passwords.
