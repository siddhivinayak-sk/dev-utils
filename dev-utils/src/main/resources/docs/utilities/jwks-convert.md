# JWKS to PEM Converter
## What it does
Converts the keys of a JSON Web Key Set (JWKS) to PEM. You enter a JWKS URL, an OpenID Connect discovery URL, or paste the JWKS JSON. Each key is listed with its `kid`, `kty`, `alg`, `use` and `crv`, its RFC 7638 thumbprint (SHA-256), and its public key as SPKI PEM (`BEGIN PUBLIC KEY`). When a key has an `x5c` chain, the leaf certificate is also written as PEM (`BEGIN CERTIFICATE`) and checked against the key.
## When to use it
Use it to get the signing keys of an identity provider in the PEM form that other tools, libraries and the other crypto utilities expect, to check which keys a provider currently publishes, and to see what changed since the last time you fetched them.
## How to use it
1. Type the URL into the Input editor, or paste the JWKS JSON. A pasted document starts with `{` or `[` and makes no network request.
2. Set the filters if you want only some keys. The filters apply to the listed and output keys.
3. If the URL starts with `http://`, or the host is an internal address, turn on the matching confirmation option. Without it nothing is sent.
4. Press Run. Read the key table in Preview and the PEM blocks in Output.
5. Run again to refresh. The Change column and a finding show which keys were added, removed or changed since the previous fetch of the same address in this session.
### URLs and discovery
You can enter the JWKS address, for example `https://login.microsoftonline.com/common/discovery/v2.0/keys`. You can also enter the OpenID Connect discovery address that ends with `/.well-known/openid-configuration`, or the issuer address. The utility reads `jwks_uri` from the discovery document, shows the resolved URL and the discovery URL in Details, and fetches the keys from there. A `jwks_uri` that uses plain HTTP while the discovery document came over HTTPS is refused.
### Plain HTTP and internal addresses
An `http://` URL fetches keys without transport protection, so a warning appears and the request is sent only after you turn on Confirm sending the request over plain HTTP. A host that resolves to a loopback, private or link-local address is an internal address. The request is sent only after you turn on Confirm the request to an internal address, and the result then carries a warning that names the host. The proxy, trust store and timeout settings of the HTTP Client are used.
### Redirects
At most 3 redirects are followed. A redirect from HTTPS to HTTP is refused.
### Thumbprints and certificates
The thumbprint is the RFC 7638 JWK thumbprint of the key, shown for every key, including skipped ones when it can be computed. For a key with `x5c`, Details show the subject, issuer, validity period and whether the certificate is valid, expired or not yet valid. The `x5t` and `x5t#S256` members are compared with the leaf certificate and reported as match or mismatch. A finding is reported when the public key of the certificate differs from the JWK parameters, when the certificate has expired, is not yet valid or cannot be read, or when `x5c` is empty or not valid Base64.
### Private keys
A key that has the private member `d` is marked as private. By default only its public key is converted and a warning says so. Turn on Convert private keys to PKCS#8 PEM (secret output) to also write the private key as `BEGIN PRIVATE KEY`. That output is a secret and the result carries a warning. The input of this utility is treated as sensitive and is not kept in saved sessions.
### Skipped keys
A key that has no PEM form is listed as skipped with the reason, and the other keys are still converted. This applies to symmetric `oct` keys, entries that are not JSON objects, malformed keys, and unsupported types or curves. Supported keys are RSA, EC (P-256, P-384, P-521, secp256k1) and OKP (Ed25519, Ed448, X25519, X448).
### Saving
The Output is one combined PEM text. Saving can write one combined PEM file, or one file per `kid`. An existing file is not overwritten unless you confirm.
## Inputs
A JWKS URL, a discovery URL, an issuer URL, or JWKS JSON. A byte order mark and surrounding spaces are ignored. An empty input is refused.
## Options
### Convert private keys to PKCS#8 PEM (secret output)
Values: on or off. Default: off. Shown: always.
Writes the private key of a key that has `d`. Protect the output like any private key.
### Confirm sending the request over plain HTTP
Values: on or off. Default: off. Shown: always.
Needed for any `http://` address and for a redirect or discovery step that uses plain HTTP.
### Confirm the request to an internal address
Values: on or off. Default: off. Shown: always.
Needed when the host is a loopback, private or link-local address.
### Filter by kid (contains)
Values: text. Default: empty, which means all keys. Shown: always.
Keeps keys whose `kid` contains the text.
### Filter by kty
Values: text such as RSA, EC or OKP. Default: empty. Shown: always.
### Filter by use
Values: text such as sig or enc. Default: empty. Shown: always.
### Filter by alg
Values: text such as RS256. Default: empty. Shown: always.
## Output
| Tab | Shows |
|---|---|
| Output | The PEM blocks of all shown keys that could be converted: the public key, the leaf certificate when present, and the private key when you opted in. |
| Preview | A table with kid, kty, alg, use, crv, Thumbprint (SHA-256), Certificate, Subject, Status and Change. |
| Details | The source, the resolved and discovery URLs, the key count, shown count, converted count and skipped count, the changes since the previous fetch, and for each key its parameters, thumbprint, certificate fields and PEM blocks. |
| History | The earlier runs of this tab, each restorable. |
## Using the output
Copy Output copies all PEM blocks. Copy a single key or block from Details. Save Output writes the combined PEM to a file. Use as Input moves the output into the Input editor. Send Output To passes the PEM to another utility, for example the Certificate Decoder or the JOSE Unwrap and Wrap utility.
## Examples
### Convert a pasted JWKS
Input: a JWKS document with one RSA key · Options: all defaults
Output: the public key as SPKI PEM and the key thumbprint. No network request is made.
[Try this example](devutils:example/convert-pasted)
## Limits and errors
A request that fails, answers with a status other than 2xx, takes longer than 10 seconds, or returns more than 5 MB is reported with its cause and shows no keys. A document that is not a JSON object with a `keys` array is reported as not being a JWKS. A URL that is not `http` or `https`, or has no host, is refused. A discovery document without a valid `jwks_uri` is reported. The comparison for changes is kept only until Dev Utils closes. The MCP tool of this utility is off by default because it reaches the network. It then also needs the host to be in the MCP host allow-list, and refuses internal addresses unless you allow them.
## Related utilities
- [JOSE Unwrap and Wrap](devutils:open/jose-combo)
- [Certificate Decoder](devutils:open/certificate-decoder)
- [JWT Security Inspector](devutils:open/jwt-inspector)
