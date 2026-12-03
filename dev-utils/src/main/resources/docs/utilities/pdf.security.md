# PDF Security

## What it does
Encrypts and decrypts PDFs, changes their passwords, shows their permissions, signs them with a digital signature, verifies signatures, adds long-term validation data to a signed PDF, and clears the revocation cache.

## When to use it
Use it to protect a PDF with a password, to open a protected one, to sign a document with a certificate from a PKCS#12 keystore or PEM files, or to check who signed a PDF and whether it changed after signing.

## How to use it
1. Load the PDF.
2. Choose the Action.
3. For encrypt and changePasswords, set the user and owner passwords, the Encryption strength, and the Allowed permissions.
4. For sign, supply the PKCS#12 keystore, or a PEM file with the certificate and key, as the second input. Enter the Keystore or key password and choose the Signature profile.
5. For verify, optionally paste Trusted root certificates (PEM) and turn on Check revocation (OCSP and CRL).
6. Press Run. For verify, read the Valid or Invalid banner above the output.

## Inputs
The PDF. For sign, the second input is the signing key material, either a PKCS#12 keystore or PEM text that holds the certificate chain and the private key. An encrypted PDF needs Current PDF password, except for encrypt of an unprotected PDF.

## Options
### Action
Values: encrypt, decrypt, changePasswords, permissions, sign, verify, addValidationData, clearRevocationCache. Default: encrypt. Shown: always.

encrypt protects the PDF. decrypt removes protection with the Current PDF password. changePasswords sets new passwords. permissions shows the permissions of the PDF. sign adds a digital signature. verify checks the signatures. addValidationData appends validation data to an already signed PDF. clearRevocationCache empties the in-memory revocation cache and needs no PDF.

### Current PDF password
Values: any text. Default: empty. Shown: always.

The password that opens the input PDF. It is a secret entry.

### User password (opens the document)
Values: any text. Default: empty. Shown: when Action is encrypt or changePasswords.

The password that a reader needs to open the PDF. It is a secret entry.

### Owner password (lifts restrictions)
Values: any text. Default: empty. Shown: when Action is encrypt or changePasswords.

The password that removes the permission restrictions. It is a secret entry.

### Encryption strength
Values: AES-128, AES-256. Default: AES-256. Shown: when Action is encrypt or changePasswords.

The encryption algorithm. Use AES-256 unless an old reader needs AES-128.

### Allowed permissions
Values: print, copy, modify, annotate, fillForms, accessibility, assemble. Default: all selected. Shown: when Action is encrypt or changePasswords.

The operations that the PDF allows without the owner password. Permissions are enforced by the reader, so they do not stop a reader that ignores them.

### Keystore or key password
Values: any text. Default: empty. Shown: when Action is sign.

The password of the PKCS#12 keystore, or the passphrase of the PEM private key. It is a secret entry.

### Reason
Values: any text. Default: empty. Shown: when Action is sign.

The reason stored in the signature.

### Location
Values: any text. Default: empty. Shown: when Action is sign.

The location stored in the signature.

### Contact
Values: any text. Default: empty. Shown: when Action is sign.

The contact stored in the signature.

### Visible signature
Values: on, off. Default: off. Shown: when Action is sign.

Draws a signature box on a page. Without it the signature is invisible.

### Signature page
Values: a whole number from 1 to 100000. Default: 1. Shown: when Action is sign and Visible signature is on.

The page that gets the signature box.

### Signature rectangle in points (x,y,width,height from lower left)
Values: four numbers separated by commas. Default: 50,50,220,60. Shown: when Action is sign and Visible signature is on.

The position and size of the signature box.

### Signature profile
Values: CMS detached, PAdES B-B, PAdES B-T, PAdES B-LT, PAdES B-LTA. Default: CMS detached. Shown: when Action is sign.

The format of the signature. See Signature profiles at the end of this section.

### Timestamp authority URL (RFC 3161; required for B-T, B-LT and B-LTA)
Values: a URL. Default: empty. Shown: when Action is sign or addValidationData.

The timestamp server. Signing with PAdES B-T, B-LT, or B-LTA without it is refused and the missing setting is named. This sends a network request to that server.

### Timestamp timeout (seconds)
Values: a whole number from 1 to 120. Default: 30. Shown: when Action is sign or addValidationData.

How long to wait for the timestamp server.

### Add a document timestamp (B-LTA)
Values: on, off. Default: off. Shown: when Action is addValidationData.

Adds a document timestamp after the validation data, which raises the signature to PAdES B-LTA.

### Check revocation (OCSP and CRL)
Values: on, off. Default: off. Shown: when Action is verify.

Checks the revocation status of every certificate in the chain except the trust anchor. It is off by default because it sends network requests. See Revocation below.

### Revocation policy
Values: soft-fail, hard-fail. Default: soft-fail. Shown: when Action is sign, verify, or addValidationData.

What happens when the status of a certificate cannot be obtained. soft-fail shows the status unknown with the cause and goes on. hard-fail marks the verification or the signing as failed and names the certificate and the cause.

### Offline mode (embedded validation data and cache only)
Values: on, off. Default: off. Shown: when Action is sign, verify, or addValidationData.

Uses only the validation data embedded in the PDF and the revocation cache. No network request is sent.

### Revocation request timeout (seconds)
Values: a whole number from 1 to 120. Default: 10. Shown: when Action is sign, verify, or addValidationData.

How long each OCSP or CRL request may take.

### Allow plain HTTP requests to OCSP, CRL and timestamp servers
Values: on, off. Default: off. Shown: when Action is sign, verify, or addValidationData.

Revocation and timestamp servers often use http. Without this option such requests are not sent. Turn it on only for a server you trust.

### Allow requests to internal addresses
Values: on, off. Default: off. Shown: when Action is sign, verify, or addValidationData.

Allows requests to loopback, private, and link-local addresses. Without it a certificate that points to an internal host does not cause a request.

### Trusted root certificates (PEM)
Values: PEM certificates. Default: empty. Shown: when Action is verify.

The trust anchors for the chain check. Without roots the chain status is reported but not trusted. Text with no PEM certificate is rejected.

### Output file path (optional)
Values: a file path. Default: empty. Shown: always.

When set, the result is also written to this path.

### Overwrite an existing output file
Values: on, off. Default: off. Shown: always.

Allows replacing a file that already exists at the output path.

### Password handling
Every password option is a secret entry. It is masked, never written to the saved session, and kept only in Presets, which are encrypted under the Master Password when one is set. A wrong or missing Current PDF password is reported as a finding on that option and the PDF is not changed. A wrong keystore password is reported on Keystore or key password. A lost user password cannot be recovered.

### Signature profiles
Signatures are created in one of these profiles.

| Profile | Contents | Needs |
|---|---|---|
| CMS detached | A CMS signature with the adbe.pkcs7.detached sub-filter. | The signing key. |
| PAdES B-B | A CAdES detached signature (ETSI.CAdES.detached). | The signing key. |
| PAdES B-T | B-B plus a signature timestamp. | A Timestamp authority URL. |
| PAdES B-LT | B-T plus the certificates, OCSP responses, and CRLs of the signing chain and the timestamp chain in the DSS, added by an incremental update that keeps earlier signatures valid. | A Timestamp authority URL and reachable validation data. |
| PAdES B-LTA | B-LT plus a document timestamp. | A Timestamp authority URL and reachable validation data. |

If validation data cannot be obtained while signing with B-LT or B-LTA, hard-fail writes no file. With soft-fail the file is written with the highest profile that was fully reached, and the report names that profile and the missing data. The file is never labeled with a higher profile.

### Revocation
With Check revocation (OCSP and CRL) on, each certificate is checked against the OCSP responder in its Authority Information Access extension first. The CRL from its CRL Distribution Points extension is used when OCSP gives no definite answer. The result names its source: OCSP, CRL, the embedded DSS, an embedded CMS revocation attribute, or the cache. A revoked certificate marks the signature as revoked and shows the revocation time relative to the signing time. Responses and CRLs are kept in an in-memory cache until their nextUpdate time. The clearRevocationCache action empties it. Requests carry no credentials or cookies. When verifying a PDF with a DSS, each signature shows whether the embedded data covers its chain and whether a valid document timestamp exists.

## Output
| Tab | Shows |
|---|---|
| Output | The resulting PDF as a file, or the report text for permissions and verify. |
| Preview | A preview when the result has one. |
| Details | For verify, the signer, the digest result, the chain status, the revocation status, and the DSS state of each signature. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the PDF. Do not edit a signed PDF with another utility, because any change after signing breaks the signature or shows up as a change after signing. To add validation data later, use addValidationData on the signed file. Save options without secrets as a Preset.

## Examples
### Encrypt with AES-256
Input: a PDF · Options: Action = encrypt, User password (opens the document) = a password you choose, Encryption strength = AES-256

Output: an encrypted PDF that needs the user password to open.

[Try this example](devutils:example/encrypt-aes-256)

### Verify the signatures of a PDF
Input: a signed PDF · Options: Action = verify, Check revocation (OCSP and CRL) = off

Output: a report with the signer, the digest result, and the chain status of each signature, and a Valid or Invalid banner.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A wrong password, a keystore without a private key, a missing second input for sign, a missing timestamp URL, and a signed document that changed after signing are reported with a message. A document that is already encrypted must be decrypted before it is signed. A request for validation data needs network access unless Offline mode is on.

## Related utilities
- [PDF Organizer](devutils:open/pdf.organizer)
- [PDF Forms](devutils:open/pdf.forms)
- [PDF Redactor](devutils:open/pdf.redactor)
