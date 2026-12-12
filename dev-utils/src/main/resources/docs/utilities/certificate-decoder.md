# Certificate Decoder

## What it does
Decodes X.509 certificates and certificate chains and shows their fields, extensions, fingerprints, and validity. It can also inspect PKCS#10 certificate requests, X.509 certificate revocation lists (CRLs), CRLs in PKCS#7 containers, offline OCSP responses, and a remote TLS server's presented certificate chain.
Optionally validates a certificate path against a PEM bundle or directory of certificates you explicitly trust.

## When to use it
Use it to inspect a server or client certificate, to see when a certificate expires, to read its Subject Alternative Names and key usage, or to check that the certificates of a chain belong together.

## How to use it
1. Paste a PEM certificate into the Input editor, or open a `.pem`, `.crt`, `.cer`, or `.der` file with Open... above the input.
2. To check a chain, paste several `-----BEGIN CERTIFICATE-----` blocks one after another, leaf first.
3. Leave Document type set to Certificate or chain, or choose another document type or signing mode. For a remote server, replace the input with `host:port` or `[IPv6 address]:port`.
4. To export certificates, choose PEM, DER, certificate-only PKCS#7, or a hashed certificate ZIP under Certificate output. To change a trust directory, choose Rehash certificate directory and select the target directory, entry mode and one-run confirmation.
5. Press Run. Directory-backed trust verification, remote inspection, signing, OCSP queries and directory rehash do not auto-run.
6. Read the report in the Output tab.

## Inputs
Certificate mode accepts one or more certificates as PEM text, Base64-encoded DER without PEM armor, or DER bytes, or one PKCS#7 signed-data container in PEM, DER or BER. Do not mix a PKCS#7 container with other certificate blocks. PEM blocks that are not certificates or PKCS#7, such as private keys, are ignored and reported in a warning. CSR and CRL modes accept one PEM block or binary DER object, with no additional objects or surrounding text. Accepted PEM labels are `CERTIFICATE REQUEST`, `NEW CERTIFICATE REQUEST`, and `X509 CRL`, as appropriate.

OCSP response mode accepts one DER response or an `OCSP RESPONSE` PEM block up to 4 MiB. It is offline: it does not query a responder.

Query OCSP responder mode takes one target certificate as DER or PEM input and one issuer certificate as PEM. Enter an explicit HTTP(S) URL and confirm each run. The responder receives an identifier derived from the issuer and target serial number; HTTP traffic can be observed. The request uses the standard SHA-1 identifier hash without a nonce, so responses may be replayed. Issuer name and signature are checked, but certificate validity and trust are not. HTTPS uses JVM-default TLS validation. Redirects are not followed.

Remote TLS mode connects only when you press Run. It performs an unauthenticated retrieval handshake and sends no application data. The server and its certificates are not authenticated, so an attacker can present arbitrary certificates. The optional offline trust-path check does not check the hostname. Do not treat this inspection as a secure connection or proof of server identity.

## Options
### Document type
Select Certificate or chain (the default), Certificate request (CSR), Certificate revocation list (CRL), DH parameters (PKCS#3), DH parameters (X9.42), EC named-curve parameters, DSA parameters, OCSP response, Query OCSP responder, PKCS#7 revocation lists, Remote TLS server, Sign a certificate request, Sign and record a certificate request, Recover recorded certificate, List recorded issuances, Mark recorded certificate locally revoked, Generate recorded CRL, Recover recorded CRL, Rehash certificate directory, or Recover rehash operation. Offline OCSP inspection and the default query report unverified assertions; they are not revocation verdicts. At most 100 assertions are displayed.

### DH parameters
Supply exactly one PKCS#3 `DH PARAMETERS` PEM block or DER sequence. The report shows the positive p and g values in hexadecimal, optional private-value length in bits, and any exact RFC 7919 p/g match. The input is limited to 16 KiB, and p and g to 8192 bits. Other formats, including X9.42 parameters, are not supported. Inspection alone does not check primality or suitability.

### Check safe-prime parameters (slow)
Optionally check whether p and (p-1)/2 are probable primes and whether g is between 2 and p-2. This manual check supports 2048–4096-bit moduli, may take a long time and cannot interrupt a primality test already in progress. Only one such check runs at a time. A pass is probabilistic and is not a comprehensive security or interoperability assessment; DSA-style DH parameters can fail this particular safe-prime check without being invalid for every application.

### EC named-curve parameters
Supply exactly one DER object identifier or one `EC PARAMETERS` PEM block containing a named-curve object identifier. The input is limited to 16 KiB and the encoded OID to 256 bytes. Explicit and implicit EC parameter encodings are not supported. The OID is shown even when the curve is not recognized. For recognized curves, the report shows the name, field size, characteristic and extension degree, coefficients, uncompressed base point, order and cofactor. For binary fields the reduction polynomial is not displayed. Lookup does not assess security or suitability; some recognized curves may be weak or obsolete.

### DSA parameters
Supply exactly one DER sequence of p, q and g or one `DSA PARAMETERS` PEM block. Input is limited to 16 KiB and each positive integer to 8192 bits. The report displays all three values in hexadecimal. Inspection alone does not check their mathematical validity. DSA is legacy and is not recommended for new signatures.

### X9.42 DH parameters
Select DH parameters (X9.42) for one `X9.42 DH PARAMETERS` PEM block or DER domain-parameter sequence. The report shows p, g, q and any optional cofactor or validation seed and counter. Input is limited to 16 KiB and values to 8192 bits. Inspection alone does not check primality, subgroup relationships, provenance or security. Choose this type explicitly: a three-integer DER sequence is ambiguous with PKCS#3.

### Check X9.42 domain parameters (slow)
Off by default. Check p and q for probable primality, subgroup relationships and an optional cofactor using supported p/q bit sizes 1024/160, 2048/224, 2048/256 and 3072/256. This manual check shares the DSA check's one-at-a-time limit and cannot interrupt a primality test already running. A pass does not prove security or trusted parameter generation; the validation seed and counter are not verified.

### Check DSA domain parameters (slow)
Opt in to checking supported p/q sizes 1024/160, 2048/224, 2048/256 or 3072/256 bits, probable primality of p and q, divisibility of p-1 by q and the generator's subgroup relationship. This check is manual, can take a long time and cannot interrupt a primality test already running. Only one DSA parameter check runs at a time. A pass is probabilistic and does not prove security, trusted parameter generation or suitability.

### DSA parameter output
Choose Report (the default), DH parameters (PEM), DH parameters (DER), X9.42 DH parameters (PEM), or X9.42 DH parameters (DER). PKCS#3 export copies p and g but omits q; X9.42 also includes q. Neither proves parameter security or checks for a safe prime. Use a fresh DH key for each exchange to reduce small-subgroup risks. An invalid generator or failed requested domain check prevents export.

### OCSP issuer certificate
For OCSP querying, paste or load one PEM certificate that issued the target.

### OCSP responder URL
Supply an HTTP(S) URL. The request has a 5-second connection timeout, a 15-second overall wait, and a 1 MiB response limit. Only HTTP 200 responses with content type `application/ocsp-response` are accepted; network and parsing errors are reported.

### Check OCSP response signature
Off by default. When enabled for a query, require a response signed directly by the supplied issuer, a matching responder identity and exactly one matching certificate identifier. The issuer must be a CA and, if key usage is present, allow certificate signing and digital signatures. The marked assertion must have `nextUpdate`, a `thisUpdate` no older than 24 hours, and consistent times within a five-minute clock skew. Unsupported critical extensions, signature algorithms and, unless separately enabled, delegated responders are rejected. Only RSA SHA-256/384/512 with keys of at least 2048 bits, ECDSA SHA-256/384/512 with curves of at least 256 bits, and Ed25519/Ed448 signatures are supported. Other assertions are not checked.

This does not validate issuer trust, certificate validity or issuer revocation and is not a certificate trust decision. The request has no nonce, so a response can be replayed during the accepted freshness window. For a `good` assertion, OCSP does not establish that the certificate was issued or is otherwise valid.

### Allow delegated OCSP signer with no-check
Off by default and available only with signature checking. Accept one matching embedded responder certificate if it is directly signed by the supplied issuer, valid both now and when the response was produced, authorized for OCSP signing, permits digital signatures when key usage is present, and has a well-formed noncritical OCSP no-check extension. Unsupported critical certificate extensions, ambiguous responder certificates and responses containing more than 16 certificates are rejected. The issuer must permit certificate signing when its key usage is present.

No-check means the responder certificate's revocation is not checked and it is accepted for its certificate lifetime. It does not establish issuer trust or target-certificate validity.

### Confirm OCSP query
Confirm each request. Confirmation is cleared after use and this mode never auto-runs.

### CA certificate
For CSR signing, supply one PEM CA certificate. It must currently be valid, have CA basic constraints, and permit certificate signing when key usage is present. Its trust and chain are not verified.

### CA private key
Supply exactly one PKCS#8 PEM private key matching the CA certificate. RSA, EC, Ed25519 and Ed448 signing keys are supported. This field is masked and excluded from saved sessions; handle the key and any encrypted presets as secrets.

### CA private key password
Enter the password if the PKCS#8 private key is encrypted. The password is masked and excluded from saved sessions.

### Issued certificate validity (days)
Choose 1 to 36,500 elapsed days (default 365). The certificate starts at issuance and cannot outlive its CA certificate.

### End-entity extension profile
Choose No key usage profile (the default), TLS server, or TLS client. TLS profiles add critical digital-signature key usage and a noncritical serverAuth or clientAuth extended key usage. The server profile also permits key encipherment for RSA keys and requires explicitly copying a CSR SAN containing a nonempty DNS name or a 4-byte or 16-byte IP address. These checks do not validate or authorize the names, verify trust or name constraints, or guarantee suitability for TLS.

### Copy requested subject alternative names
Opt in to copying only the CSR's subject alternative names. Review and authorize every requested name; the application does not verify ownership or authorization. Other requested extensions are never copied. Without this option the certificate has no SAN.

### Require one nonempty subject common name
Optionally require exactly one nonempty string common name in the CSR. This does not verify identity.

### Require subject organization to match issuer
Optionally require exactly one nonempty string organization in both the CSR subject and CA subject. Their X.500 canonical values must match. This does not establish ownership or authorization.

### Confirm certificate issuance
Explicitly confirm each signing run. The confirmation is cleared after use and signing does not auto-run.

CSR signing checks the CSR signature and verifies the generated certificate against the CA public key. It generates an end-entity certificate with a random serial and, by default, no inferred key usage or EKU. The optional subject checks are off by default. This stateless workflow does not check identity, trust, name constraints, comprehensive policy, revocation or serial uniqueness across runs. It is not a stateful certificate authority.

### Recorded signing and recovery
To record an issuance, select Sign and record a certificate request, enter a unique UUID and save it outside the application before running. Supply the CSR and the same CA and signing options as for stateless signing. Confirm both issuance and local recording. The certificate and a fingerprint of the request and signing options are saved in the application database; the private key and password are not. Certificates can contain identifying information. Both confirmations are cleared after use. This action is also available as the separate `ca_record_sign` MCP tool, disabled by default.

To recover after a timeout, interruption or restart, select Recover recorded certificate and enter the same UUID. No CSR or private key is needed. A retry of the original request with that UUID returns the existing certificate; changing the CSR, policy or CA with the same UUID is rejected. A concurrent database conflict is reported; retry with the same UUID. Writable application storage is required. This read-only recovery mode is also available through the `certificate_decoder` MCP tool.

To browse the local index, select List recorded issuances and provide a CA certificate. Results are ordered by serial and contain at most 25 entries per page, including each operation UUID and any local revocation marker. The index is scoped to the issuer's canonical subject name, so it can include entries from different CA certificates with that same name. Local status is not a published revocation status or trust verdict. This read-only index mode is also available through the `certificate_decoder` MCP tool.

To mark a recorded certificate locally revoked, select Mark recorded certificate locally revoked, provide its UUID and the exact issuing CA certificate, choose a reason and confirm. This permanent marker cannot be changed or removed; repeating the same request is safe. No private key is required to change this local database. **This does not generate or publish a CRL or notify relying parties.** Manage real revocation and publication separately. The operation does not auto-run. MCP offers it as the separate `ca_mark_revoked` tool, which is disabled by default and must be explicitly enabled.

Recorded signing, local revocation and CRL generation cannot run in a pipeline. Run them directly and retain the operation UUID for recovery if execution is interrupted.

Generate recorded CRL signs a snapshot of local revocation markers using the supplied CA certificate and matching private key. Save a fresh operation UUID and choose the validity period; the CRL and its number are stored locally so Recover recorded CRL can retrieve the same output. These modes do not auto-run. Read-only CRL recovery is available through the `certificate_decoder` MCP tool. Creation is available through the separate `ca_create_recorded_crl` tool, disabled by default. The issuer certificate must be valid for the entire CRL period and permit CRL signing. Generation rejects issuer names shared by different recorded CA certificates. This only covers records in this database; it does not publish the CRL, cover external issuances, or automatically refresh after new revocations. Distribute updated CRLs separately. Restoring an older database backup can reuse CRL numbers.

This is not a full certificate authority: it does not verify identities, trust, name constraints or comprehensive policy and does not publish CRLs. Serial allocation is unique only within this database for the same issuer name. Other databases, external issuers or a restored older backup can cause serial reuse. Back up the database safely and coordinate all issuers. Sequential serials do not satisfy public-CA entropy requirements; do not use this workflow for publicly trusted certificates.

### CA operation UUID
Use a unique UUID for each request and keep it for recovery. Reuse an existing UUID only for the same request and CA.

### Confirm local certificate recording
Explicitly consent to storing the certificate and request fingerprint in the application database. This confirmation is cleared after use.

### List after serial (decimal)
For the first index page use 0. For the next page, enter the previous response's `nextAfterSerial` when present. Serials in this field are decimal.

### Local revocation reason
Choose a permanent reason for the local marker: Select a reason, Unspecified, Key compromise, CA compromise, Affiliation changed, Superseded, Cessation of operation, Privilege withdrawn, or Attribute authority compromise. The reason cannot later be changed; temporary certificate hold is not supported.

### Confirm permanent local revocation marker
Confirm this irreversible local database change. The confirmation is cleared after use. This does not publish or otherwise communicate revocation.

### CRL validity (days)
Choose 1 to 365 days for a recorded CRL. The entire period must fall within the CA certificate's validity.

### PKCS#7 CRL output
In PKCS#7 revocation-list mode, choose Inspection report, Export CRLs (PEM), or Export one CRL (DER). Supply one PEM, DER or BER signed-data container with no other blocks. Certificates and unsupported revocation-info choices are not exported. A container with unsupported revocation-info choices is rejected rather than silently dropping them.

### CRL output
In standalone CRL mode, choose Inspection report, Package CRL and certificates (PEM), Package CRL and certificates (DER), or Export hashed CRL and certificates (ZIP). PKCS#7 packaging creates a signed-data container with one CRL, optional certificates, no signers and no content. The ZIP uses the CRL issuer hash with `.r0` and certificate subject hashes with numbered suffixes; it contains copies rather than links and does not change a directory. Extraction may overwrite files. Neither format verifies signatures, certificate chain, trust or revocation status.

### Certificate directory
Select an absolute existing directory. Rehash reads direct `.pem`, `.crt`, `.cer` and `.crl` files containing one PEM certificate or CRL each; source symlinks are rejected. It appends hash-named entries in this same directory without replacing or deleting existing files.

### Entry mode
Values: Relative symbolic links, Copy files. Default: Relative symbolic links. Link creation may be unavailable on Windows without Developer Mode or suitable privileges; copy mode must be selected explicitly and does not silently replace link mode.

### Confirm directory changes
Confirm this one-run filesystem action after reviewing the directory and mode. Rehash does not auto-run, run in a pipeline, or run through MCP. It is not a trust or revocation check. Concurrent changes and abrupt process or machine failure can leave targets uncertain.

### Operation UUID
Leave blank to list unfinished or uncertain local rehash operations, or enter a UUID from a prior result to retrieve its terminal state and target intents. Recovery is read-only. Operation records include local absolute paths; do not share them if those paths are sensitive.

### Rehash behavior
The operation computes OpenSSL-compatible subject/issuer hashes, deduplicates identical DER objects, and appends numbered certificate and `.rN` CRL names. A matching existing entry is reported as already present; conflicting targets use the next available suffix. Each target has a durable write intent. A successful record describes the operation, not a guarantee against later external changes.

### Optional PEM certificates
For CRL packaging, optionally paste or load up to 64 PEM certificate blocks. Do not include private keys, other PEM blocks or surrounding text. Leave empty to package only the CRL.

### Verify trust path
In certificate mode, enable offline PKIX validation of the first input certificate against explicitly supplied trust anchors. This is off by default.

### Trust source
Values: PEM bundle, Certificate directory. Default: PEM bundle. Choose how explicitly trusted certificates are supplied.

### Certificate output
Choose Inspection report, Export PEM certificates, Export DER certificate, Export PKCS#7 certificates (PEM), Export PKCS#7 certificates (DER), or Export hashed certificate directory (ZIP). PEM certificates retain input order; DER certificate export requires exactly one certificate. PKCS#7 contains all parsed certificates but no signers, content, CRLs or private keys; it does not preserve chain order or establish trust. PKCS#7 and hashed-directory exports are limited to 64 certificates and 4 MiB of certificate data. Details, preview and any requested trust verdict remain available. PEM text uses the selected output character encoding; use UTF-8 for interoperable PEM files.

The hashed ZIP contains individual PEM certificate copies named for OpenSSL's current subject hash with numbered collision suffixes. Identical certificates are omitted. It does not create links, modify directories, include CRLs or verify trust; extracting it may overwrite files. Unsupported subject string encodings are rejected instead of producing an incompatible hash.

### Check expiration window
Enable this optional check. This is not a trust or current-validity verdict; the optional trust-path result remains separate.

### Expiration window (days)
Choose 0 to 36,500 elapsed 24-hour days (default 30). For every certificate, the check compares its not-after instant with a single captured current instant plus that duration. Certificates already expired and certificates expiring exactly at the cutoff match. A match can include a certificate that is not yet valid.

### Trusted PEM certificates
Paste or load one or more explicitly trusted PEM certificates. Other certificates in the primary input are considered untrusted intermediate candidates.

### Trusted certificate directory
Enter an absolute path to a directory. Only on Run, the application reads immediate files named `.pem`, `.crt`, `.cer`, or an OpenSSL-style eight-digit hexadecimal hash followed by a numeric suffix such as `0123abcd.0`. Each recognized file must contain exactly one PEM certificate. Links must resolve to regular files inside the selected directory. At most 10,000 directory entries, 64 recognized files and 2 MiB of certificate data are accepted. Invalid recognized files and inaccessible links fail the operation.

Every recognized certificate is treated as an explicitly trusted anchor. Filename hashes and OpenSSL-specific trust attributes are not validated; this is not OpenSSL's selective hash lookup. Other files are ignored. Trust verification using a directory never auto-runs. A selected network filesystem may contact a remote server.

## Output
| Tab | Shows |
|---|---|
| Output | Certificate mode reports fields, decoded extensions, validity, fingerprints and chain links, or exports certificates as PEM, DER or certificate-only PKCS#7. CSR mode reports subject, algorithm identifiers, requested extension OIDs, fingerprint and signature verification. CRL mode reports issuer, update times, signature algorithm, fingerprint and revoked entries. |
| Preview | One group per certificate with the same fields, and a Chain group. |
| Details | Certificates, Input format, Valid certificates, Skipped blocks, and per-certificate entries such as Certificate 1 status, subject, issuer, public key size, and fingerprints, plus one Chain link entry per link. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the report or PEM text. Save Output writes it to a file; DER uses the binary output controls. Use as Input moves text output into the Input editor. Send Output To passes output to another utility, and a pipeline chains several steps. A preset can store the selected document type and optionally the input text. When inspecting certificates in a PKCS#7 bundle, the first certificate may not be the intended trust target; signatures, content and CRLs in the container are not inspected or verified in certificate mode. Choose PKCS#7 revocation lists to inspect or extract CRLs without verifying them.

## Examples
### Decode a PEM certificate
Input: a PEM certificate · Options: none

Output: the certificate's status, subject, issuer, validity dates, public key, signature algorithm, fingerprints, and extensions.

[Try this example](devutils:example/pem-certificate)

### Inspect a certificate request
Input: a PEM certificate request · Document type: CSR

[Try this example](devutils:example/pem-csr)

### Inspect a revocation list
Input: a PEM CRL · Document type: CRL

[Try this example](devutils:example/pem-crl)

## Limits and errors
An empty or malformed input, wrong document type, and invalid PEM or DER are reported. CSR and CRL inputs are limited to 4 MiB; CRL reports show at most 1,000 revoked entries and explicitly warn if truncated. A CSR signature is checked against its embedded public key; a valid signature does not establish identity, authorization or trust. Only extension identifiers and criticality are shown for CSRs, not decoded extension values. A CRL is decoded without verifying its signature, issuer, freshness, scope or applicability and must not be used as a revocation decision. Certificate chain links alone are not a full trust-path validation. An expired certificate or one that is not yet valid adds a warning.

Optional trust-path validation uses only the supplied certificates, not the system trust store, and does not fetch intermediates or revocation information. A selected directory may be on a network filesystem. It checks the first certificate's validity and validates candidate paths using the JVM's PKIX rules. It does not check revocation, hostname, certificate purpose, or the validity of the explicitly trusted anchor. If the target itself is an anchor, it is accepted as explicitly trusted after its validity is checked. A successful result is not proof that a certificate is suitable for a particular connection. The PEM trust bundle is limited to 2 MiB and 64 certificates; the input is limited to 64 certificates, and path depth and search effort are bounded. A search-limit error means the result is unknown, not invalid.

PKCS#7 input accepts at most 64 certificate entries and 4 MiB of decoded container data; its PEM text is limited to 8 MiB. PKCS#7 CRL mode additionally limits the container to 32 CRLs, issuer names to 4096 encoded bytes, report entries to 1,000 across all CRLs, and output to 8 MiB. CRLs and container signatures, issuer, freshness and applicability are not verified, so extracted lists are not revocation decisions. Remote retrieval accepts at most 64 certificates and 4 MiB of certificate data. Connection and read timeouts are five seconds each; DNS resolution and a TLS handshake may not stop immediately on cancellation. Client-certificate authentication, proxies and IPv6 zone identifiers are not supported. Network failures are reported.

## Related utilities
- [JWT Builder and Decoder](devutils:open/jwt)
- [Hash Generator](devutils:open/hash-generator)
- [Base64 Encoder/Decoder](devutils:open/base64)
