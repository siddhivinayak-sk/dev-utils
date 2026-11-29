# Certificate Viewer

## Purpose
Display the contents of an X.509 certificate in readable form, including the subject, issuer, validity window, public key, and extensions.

## Inputs
- A certificate in PEM or DER, pasted as text or loaded from a file.

## Outputs
- The subject and issuer distinguished names.
- The serial number, signature algorithm, and validity dates.
- The public key type and size.
- Extensions such as key usage, extended key usage, and subject alternative names.
- The certificate fingerprints.

## Steps
1. Paste the certificate or load a file.
2. Run the view operation.
3. Read the identity, validity, key, and extension sections.

## Security warnings
- An expired or not-yet-valid certificate is flagged by its validity dates; check them before trusting it.
- The viewer shows contents only and does not validate the trust chain or revocation status.
