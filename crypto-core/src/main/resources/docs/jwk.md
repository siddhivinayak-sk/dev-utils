# JWK Tool

## Purpose
Work with JSON Web Keys: generate new keys, inspect existing ones, and convert between JWK and PEM or DER representations.

## Inputs
- Operation, such as generate, inspect, or convert.
- Key type and parameters, such as RSA size, EC curve, OKP curve, or octet length.
- An existing JWK, JWK Set, or PEM key when inspecting or converting.

## Outputs
- A generated JWK or JWK Set with the computed thumbprint.
- A readable summary of key type, use, algorithm, and key id.
- The converted key in the requested format.

## Steps
1. Choose generate, inspect, or convert.
2. For generation, pick the key type and parameters.
3. For inspection or conversion, paste the existing key.
4. Run the operation.
5. Copy the resulting JWK, thumbprint, or converted key.

## Security warnings
- A JWK that contains private key fields is secret; publish only the public members.
- Set the key use and algorithm fields so a key is not accepted for an unintended purpose.
