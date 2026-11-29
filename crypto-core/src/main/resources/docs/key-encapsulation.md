# Key Encapsulation

## Purpose
Use a key encapsulation mechanism to establish a shared secret: the sender encapsulates a secret to the recipient's public key, and the recipient decapsulates it with the private key. ML-KEM is a post-quantum scheme.

## Inputs
- Algorithm and parameter set, such as ML-KEM-512, ML-KEM-768, or ML-KEM-1024.
- For encapsulation, the recipient's public key.
- For decapsulation, the private key and the ciphertext.

## Outputs
- In Encapsulate direction, the ciphertext and the shared secret.
- In Decapsulate direction, the recovered shared secret.

## Steps
1. Select the ML-KEM parameter set.
2. To encapsulate, load the recipient public key and run to get the ciphertext and secret.
3. To decapsulate, load the private key, paste the ciphertext, and run.
4. Use the shared secret as input to a KDF or symmetric key.

## Security warnings
- The shared secret must stay private; only the ciphertext is safe to transmit.
- Match the parameter set on both sides, or decapsulation yields a different secret.
