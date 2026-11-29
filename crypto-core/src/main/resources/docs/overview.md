# Overview

## Purpose
Crypto Utils is an offline desktop toolkit for everyday cryptography: hashing, message authentication, password hashing, key derivation, symmetric and asymmetric encryption, key agreement and encapsulation, digital signatures, the full JOSE family (JWK, JWE, JWS, JWT), encoding conversions, random generation, and analysis tools for hashes, tokens, and certificates. This page is the map of the application.

## Inputs
- Your choice of tool from the Documentation menu or the navigation list.
- Text or file data, keys, and parameters supplied inside each tool.

## Outputs
- A short description of every tool and the kind of work it does.
- A starting point for the step-by-step guide of each section.

## Steps
1. Pick a tool below that matches your task.
2. Open its documentation entry for purpose, inputs, outputs, and ordered steps.
3. Switch to that tool window and follow the steps.

## Sections
- Hash Tool: cryptographic digests over text or files.
- MAC Tool: keyed message authentication codes such as HMAC.
- Password Hash Tool: hash and verify passwords with modern schemes.
- Key Derivation: derive keys from secrets with HKDF and PBKDF2.
- Symmetric Tool: AES and other symmetric encryption.
- Asymmetric Tool: RSA and other public-key encryption.
- Key Agreement: shared secrets with ECDH and X25519.
- Key Encapsulation: shared secrets with ML-KEM.
- Signature Tool: sign and verify with RSA, ECDSA, EdDSA, and ML-DSA.
- JWK Tool: generate, inspect, and convert JSON Web Keys.
- JWE Tool: encrypt and decrypt JSON Web Encryption tokens.
- JWS Tool: sign and verify JSON Web Signature tokens.
- JWT Tool: build and validate JSON Web Tokens.
- JOSE Decoder: decode any JOSE token for inspection.
- Encoding Tool: convert between Base64, hex, and more.
- Random Generator: secure random bytes, keys, and passwords.
- Hash Identifier: guess the algorithm behind an unknown hash.
- JWT Analyzer: inspect a token's claims and signing risks.
- Certificate Viewer: read the fields of an X.509 certificate.
- Configuration Window: save, edit, import, and export configurations.
- Master Password: unlock the encrypted secret vault.
- MCP Server: expose operations to external clients.
- Import and Export: move configurations as JSON or YAML.

## Security warnings
- Legacy and deprecated algorithms remain available for interoperability. Each tool flags them, and this toolkit is for testing and learning rather than production secret management.
