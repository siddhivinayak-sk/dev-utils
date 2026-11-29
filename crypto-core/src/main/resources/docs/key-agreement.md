# Key Agreement

## Purpose
Let two parties derive a shared secret over an untrusted channel, each combining their own private key with the other party's public key.

## Inputs
- Algorithm, such as ECDH over a named curve, X25519, or X448.
- Your private key.
- The peer's public key.
- Optional key-derivation settings to turn the raw secret into a usable key.

## Outputs
- The shared secret, optionally run through a KDF, in the chosen encoding.

## Steps
1. Select the key-agreement algorithm and curve.
2. Load your private key.
3. Load the peer's public key.
4. Run the operation to produce the shared secret.
5. Optionally derive a symmetric key from it.

## Security warnings
- Both keys must use the same curve or group, or agreement fails.
- The raw shared secret is not a uniform key; derive the working key with a KDF before use.
