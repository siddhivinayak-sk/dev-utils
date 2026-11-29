# Certificate Decoder

## What it does
Decodes X.509 certificates and certificate chains and shows their fields, extensions, fingerprints, and validity. It reads PEM text, Base64 DER without armor, and binary DER files.

## When to use it
Use it to inspect a server or client certificate, to see when a certificate expires, to read its Subject Alternative Names and key usage, or to check that the certificates of a chain belong together.

## How to use it
1. Paste a PEM certificate into the Input editor, or open a `.pem`, `.crt`, `.cer`, or `.der` file with Open... above the input.
2. To check a chain, paste several `-----BEGIN CERTIFICATE-----` blocks one after another, leaf first.
3. Press Run. This utility has no options and does not auto-run.
4. Read each certificate and the chain section in the Output tab.

## Inputs
One or more certificates as PEM text, Base64-encoded DER without PEM armor, or the bytes of a DER file. PEM blocks that are not certificates, such as private keys, are ignored and reported in a warning.

## Options
This utility has no options.

## Output
| Tab | Shows |
|---|---|
| Output | A report with the number of certificates and the input format, then for each certificate: Status, Subject, Issuer, Serial number, Valid from, Valid until, Public key, Signature algorithm, Self-signed, SHA-1 fingerprint, SHA-256 fingerprint, and Extensions with their decoded values. With several certificates it ends with a Chain section. The output is text. |
| Preview | One group per certificate with the same fields, and a Chain group. |
| Details | Certificates, Input format, Valid certificates, Skipped blocks, and per-certificate entries such as Certificate 1 status, subject, issuer, public key size, and fingerprints, plus one Chain link entry per link. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the report. Save Output writes it to a file. Use as Input moves the report into the Input editor. Send Output To passes it to another utility, and a pipeline chains several steps. Because the utility has no options, a Preset only stores the tab's Auto-run setting and, if you choose Include input text, the pasted certificate.

## Examples
### Decode a PEM certificate
Input: a PEM certificate · Options: none

Output: the certificate's status, subject, issuer, validity dates, public key, signature algorithm, fingerprints, and extensions.

[Try this example](devutils:example/pem-certificate)

## Limits and errors
An empty input, a malformed PEM block (bad armor, missing END line, invalid Base64), input with PEM blocks but no certificate, and data that is not an X.509 certificate are reported with the position of the problem when it is known. An expired certificate or one that is not yet valid adds a warning. A chain link whose signature does not verify, or whose issuer does not match, is reported as a warning.

## Related utilities
- [JWT Builder and Decoder](devutils:open/jwt)
- [Hash Generator](devutils:open/hash-generator)
- [Base64 Encoder/Decoder](devutils:open/base64)
