# Password Hashing

## What it does
Hashes a password for storage with a deliberately slow, salted scheme and verifies a candidate password against a stored hash. It supports bcrypt, scrypt, Argon2, PBKDF2, SHA-256-crypt, and SHA-512-crypt. The result is a self-describing encoded hash that carries the algorithm, the cost settings, and the random salt.

## When to use it
Use it to produce a hash for a user table or a config file, to check that a stored hash matches a password, or to compare cost settings between schemes.

## How to use it
1. Choose the Algorithm and set its cost options, or keep the defaults.
2. Set Direction to Hash to create a hash, or Verify to check a password.
3. Type the password into the Input editor.
4. To verify, paste the stored encoded hash into Expected value.
5. Press Run. Copy the encoded hash from the Output tab, or read the Valid or Invalid banner when verifying.

## Inputs
The password, typed into the Input editor. It is Sensitive input, so it is never written to the saved session, the log, or error notices. When verifying, the stored encoded hash goes into Expected value.

## Options
### Algorithm
Values: bcrypt (default), scrypt, argon2, pbkdf2, sha256crypt, sha512crypt. Default: bcrypt. Shown: always.

Selects the scheme. When verifying, the scheme is detected from the prefix of the encoded hash, so the Algorithm selection is not used. SHA-256-crypt and SHA-512-crypt are legacy, and PBKDF2 with SHA-1 is legacy.

### Direction
Values: Hash, Verify. Default: Hash. Shown: always.

Hash creates a new encoded hash with a fresh random salt. Verify checks the password against Expected value.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the password text becomes bytes. Keep Raw to hash the password as typed.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the encoded hash is written. Automatic writes the hash as text, which is what you store. Choose another value only when you need the hash re-encoded.

### Expected value
Values: text. Default: empty. Shown: always. Used when Direction is Verify.

The stored encoded hash, for example one that starts with `$2b$`, `$argon2id$`, or `$scrypt$`.

### Expected value encoding
Values: Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Raw. Shown: always.

How the Expected value is read. Keep Raw for an encoded hash copied from a database.

### Version
Values: 2a, 2b, 2y. Default: 2b. Shown: when Algorithm is bcrypt.

The bcrypt version tag written into the hash.

### Cost
Values: a whole number from 4 to 31. Default: 10. Shown: when Algorithm is bcrypt.

The logarithmic work factor of bcrypt. Each increase of 1 doubles the time. OWASP recommends at least 10.

### Cost (N)
Values: a power of two from 2 to 1073741824. Default: 131072. Shown: when Algorithm is scrypt.

The CPU and memory cost of scrypt.

### Block size (r)
Values: a whole number from 1 to 1024. Default: 8. Shown: when Algorithm is scrypt.

The scrypt block size parameter.

### Parallelism (p)
Values: a whole number from 1 to 1024. Default: 1. Shown: when Algorithm is scrypt.

The scrypt parallelism parameter.

### Variant
Values: id, i, d. Default: id. Shown: when Algorithm is argon2.

The Argon2 variant. Use id unless a system requires another one.

### Memory (KiB)
Values: a whole number of kibibytes from 8 to 4194304. Default: 19456. Shown: when Algorithm is argon2.

The Argon2 memory cost.

### Iterations
Values: a whole number. Default: 2. Shown: when Algorithm is argon2 or pbkdf2.

The number of Argon2 passes or PBKDF2 hashing iterations. The default shown is the Argon2 value. PBKDF2 needs far more iterations, and OWASP recommends 600000 for SHA-256.

### Parallelism
Values: a whole number from 1 to 64. Default: 1. Shown: when Algorithm is argon2.

The Argon2 degree of parallelism.

### Hash
Values: SHA1, SHA256, SHA512. Default: SHA256. Shown: when Algorithm is pbkdf2.

The HMAC hash under PBKDF2. SHA1 is legacy.

### Rounds
Values: a whole number from 1000 to 999999999. Default: 5000. Shown: when Algorithm is sha256crypt or sha512crypt.

The number of hashing rounds of the SHA-crypt schemes.

### Salt length (bytes)
Values: a whole number from 8 to 64. Default: 16. Shown: when Algorithm is scrypt, argon2, pbkdf2, sha256crypt, or sha512crypt.

The length of the random salt that the tool generates. SHA-crypt salts are at most 16 characters. bcrypt always uses a 16-byte salt.

### Output length (bytes)
Values: a whole number from 16 to 128. Default: 32. Shown: when Algorithm is scrypt, argon2, or pbkdf2.

The length of the derived hash inside the encoded value.

## Output
| Tab | Shows |
|---|---|
| Output | The encoded hash when hashing. Empty when verifying. The output is text. |
| Preview | Nothing separate. When verifying, a green Valid or red Invalid banner appears above the output. |
| Details | The algorithm id, the size of the output, and any warnings. When verifying, whether it was verified. |
| History | The earlier runs of this tab, each restorable. |

The salt is generated at random on every Hash run and is part of the encoded hash, so it is not listed separately in Details. Hashing the same password twice gives two different strings. Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32.

## Using the output
Copy Output copies the encoded hash. Save Output writes it to a file. To check it later, run the tool again with Direction set to Verify and paste the hash into Expected value. Send Output To passes the hash to Hash Identifier, and a pipeline chains several steps. Save the algorithm and cost options as a Preset to reuse them.

## Examples
### Hash a password with bcrypt
Input: `correct horse battery staple` · Options: Algorithm = bcrypt, Direction = Hash, Cost = 4

Output: a 60-character string that starts with `$2b$04$`. The salt makes the rest different on every run.

[Try this example](devutils:example/bcrypt-hash)

## Limits and errors
A password that does not match is a normal result. The tool shows the red Invalid banner with the reason "The password does not match the encoded hash", and no error notice appears. An encoded hash that no supported scheme recognizes, or a missing Expected value, is an error. Costs below the OWASP minimum, and legacy schemes, produce warnings instead of errors. Values outside the limits shown for each option are rejected with a message that names the limit. High costs make a run slow, and you can cancel it.

## Related utilities
- [Key Derivation](devutils:open/crypto.kdf)
- [Hash Identifier](devutils:open/hash-identifier)
- [Password Generator](devutils:open/password)
- [Hash](devutils:open/crypto.hash)
