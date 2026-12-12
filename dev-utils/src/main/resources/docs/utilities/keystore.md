# Keystore Inspector and Manager

## What it does
Lists JKS or PKCS#12 entries, exports public certificates or an encrypted private key and certificate chain, creates a PKCS#12 from a private key and chain, migrates entries, removes or renames an entry, changes a store or key-entry password, and imports a password as a protected PKCS#12 entry.

## When to use it
Use it to find aliases, extract a public certificate chain, or convert JKS and PKCS#12 stores.

## How to use it
1. Select the keystore file and its type. For URI inspection, enter an absolute `file:`, `http:`, or `https:` URI as the input. For PKCS#12 creation instead select a PKCS#8 PEM private-key file.
2. Enter the store password. An empty password is allowed.
3. Choose an action. For migration choose all entries or one exact listed alias and the destination passwords. For a key-entry change, enter the exact listed alias. For a password import, enter a new unused alias. Confirm every management change; enter each new password twice.
4. Run and save the output under a different filename.

## Inputs
The input is a JKS or PKCS#12 keystore, up to 16 MB, or a PKCS#8 PEM private key for PKCS#12 creation, up to 1 MB. URI inspection accepts a local `file:` URI or an `http:`/`https:` URI returning the keystore bytes. HTTP redirects are not followed; network requests have connection/read timeouts. URI credentials and fragments are not accepted. Password fields are masked and excluded from session persistence. Input and output can contain private or secret keys. Operations occur in memory; explicitly saving output writes a file. Keystore providers determine alias case sensitivity.

## Options
### Action
Choose List to inspect entries, Inspect keystore from URI to load a JKS or PKCS#12 store from the input URI, Inspect PKCS#12 safe bags to inspect container contents, Export to extract public certificates, Extract private key and certificate chain to create a ZIP, Create PKCS#12 from private key and chain, Migrate to generate a new keystore, Delete to remove an entry, Rename to change an alias, Change store password to change the store password, Change key password to change a key-entry password, or Import password to add a protected password entry. URI inspection is explicit and does not auto-run. It supports `file:`, `http:`, and `https:` sources, not provider-specific store URIs such as PKCS#11.

Safe-bag inspection reads plain and password-encrypted PKCS#12 contents, including nested bags, and reports certificates, CRLs, key metadata and other bag identifiers. It supports up to 64 content blocks, 2048 bags and eight nested levels. Unknown bag types are identified by OID; unsupported content types are rejected. It verifies a present MAC and warns if no MAC is present. One password is used for both integrity and encrypted contents; separately encrypted private keys are not decrypted. It never outputs key or secret values and does not validate trust, signatures, freshness or revocation status. This mode does not auto-run and does not access URI-based stores.

### Keystore URI
For Inspect keystore from URI, enter an absolute `file:`, `http:`, or `https:` URI. The URI is read only when you explicitly run the action.

### Certificate chain (PEM, leaf first)
For PKCS#12 creation, paste the leaf certificate followed by any intermediate or root certificates. Adjacent issuer names and signatures must match. This does not establish trust, validity, CA policy or revocation status.

### Input private key password
For PKCS#12 creation, enter the selected PKCS#8 key's password if it is encrypted. Unencrypted PKCS#8 PEM is also supported.

### New PKCS#12 password
Enter a nonempty password protecting both the new store and its key entry.

### Repeat new PKCS#12 password
Enter the same new PKCS#12 password again.

### Confirm PKCS#12 creation
Explicitly confirm each run. Confirmation is not restored from history, presets, recipes or sessions. Creation does not run automatically.

### Confirm private key extraction
Explicitly confirm each extraction. Confirmation is not restored from history, presets, recipes or sessions.
Extraction runs only when explicitly requested, not through auto-run.

### Encrypted private key password
Enter a nonempty password to encrypt the extracted PKCS#8 private key. The key password is separate from the source entry password. The ZIP and its certificates are not encrypted.

### Repeat encrypted private key password
Enter the same output password again.

### Keystore type
Choose JKS or PKCS12 to match the file.

### Keystore password
Enter the password protecting the store. This is separate from individual key passwords.

### Entry alias
Enter the alias to export or the exact listed alias to migrate, delete, rename or change the password of a key entry, including whitespace. For password import or PKCS#12 creation, enter a new alias. Alias matching depends on the keystore provider.

### New entry alias
For Rename, enter the new alias. Aliases that collide according to the keystore provider are rejected. The provider may normalize its case; Details reports the resulting alias.

### Confirm keystore change
For Delete, Rename, either password change or password import, explicitly confirm each run. Confirmation is cleared after starting a run and is not restored from history, presets, recipes or sessions. The change remains in memory until you save the generated output.

### New password
For either password change, enter a nonempty new password. For password import, this protects the newly added entry and is separate from the password being imported. The store password and individual entry passwords are separate.

### Repeat new password
Enter the same new password again to reduce accidental mistakes.

### Password entry format
Choose PBE for a keytool-compatible password entry containing printable ASCII, or UTF8 for exact UTF-8 bytes stored in an HmacSHA256 secret-key entry. UTF8 is not the keytool `-importpass` format: consumers must explicitly decode the key bytes as UTF-8. JDK keytool may require the PKCS#12 entry password to match the store password even when the JDK API accepts different passwords.

### Password to import
Enter the nonempty password to store. PBE accepts printable ASCII only; choose UTF8 for other Unicode characters. The current provider must preserve the password bytes; the input limit is 4096 UTF-16 code units.

### Repeat password to import
Enter the same password to import again. Both import fields are masked and excluded from persisted sessions and presets.

### Export format
Choose PEM or DER. DER supports only a single certificate. UTF-8 is recommended for interoperable PEM.

### Include complete certificate chains
Include all certificates available for each entry, rather than only the leaf. Exporting a complete chain requires PEM.

### Include PEM certificates and CRLs in listing
Include public PEM blocks in the JSON listing. In safe-bag inspection this includes X.509 certificates and CRLs.

### Include key metadata in listing
Recover each private or secret key to display its algorithm and encoding format, without displaying the key bytes. Supply the source entry password and any per-alias overrides. This is off by default; ordinary listing does not recover keys.

### Entries to migrate
Choose All entries or a Single listed alias. Migration does not merge into an existing destination.

### Destination keystore type
Choose JKS or PKCS12. JKS does not support secret key entries in the standard provider.

### Source entry password
Enter the password protecting source key entries. An empty field means an empty entry password, not the store password. Key metadata listing uses the password for every key entry unless an override is supplied. Private-key extraction uses the selected entry's password. Management actions require passwords for all retained key entries so they can be verified.

### Source entry password overrides (JSON)
Optionally enter a JSON object mapping exact listed key aliases to their individual passwords, for example `{"first":"password1","second":"password2"}`. Use JSON escapes for special characters. Other key entries use the source entry password. Unknown aliases and duplicate keys are rejected. For Delete, do not include the removed alias.

### Destination store password
Enter the password for the new keystore. Empty passwords are allowed but weak.

### Destination entry password
Enter the password protecting each migrated key entry. Some providers reject empty entry passwords.

## Output
The Output tab contains JSON with aliases, entry types, creation dates and public certificate metadata, an exported public certificate, a ZIP, or a binary generated keystore. PEM can be included in the listing. Export returns the leaf certificate as DER or PEM, or the complete available chain as PEM. Private-key extraction returns `private-key.pem` (encrypted PKCS#8) and `certificate-chain.pem` in a ZIP. The archive and certificates are not encrypted; protect the output and clear the tab and history when finished. Migration and management actions reload the generated store and verify retained entry types, certificates and keys before returning it. Password changes preserve all other entry passwords; changing the store password does not change individual key passwords. Preview summarizes listings, Details shows result metadata, and History holds earlier runs. Creation dates and provider-specific attributes may change. Generated stores contain private and secret keys where present; protect saved files and clear the tab and history when finished.

## Using the output
Save the output under a new filename; do not overwrite the source keystore. Certificate details can also be inspected in the Certificate Decoder.

## Examples
Inspect a sample keystore containing a public certificate. Its sample password is `changeit`.

[Try this example](devutils:example/sample)

## Limits and errors
Listing, migration and extraction are not trust-path validation. Private-key extraction requires an encodable PKCS#8 private key and supports up to 64 certificates totaling 8 MB in DER. PKCS#12 integrity depends on the protection present in the input file; a password cannot verify an absent MAC. JDK provider-backed listing, migration and management may omit safe bags that the provider does not expose, including CRLs. Inspect safe bags separately before generating a new store. Wrong passwords, invalid formats, unknown aliases, unsupported entries, destination alias collisions and failed verification are reported without returning a partial store. Migration cannot merge into an existing store. Rename cannot make a case-only change when the provider treats the names as equal. Changing an entry password applies only to a private or secret key, not a certificate. Password import requires PKCS#12 and a provider that preserves the selected key representation; compatibility with other providers or older JDKs is not guaranteed. This tool does not modify the source during processing: the original remains accessible with its old passwords. Save output under a different filename and retain a backup.

## Related utilities
- [Certificate Decoder](devutils:open/certificate-decoder)
