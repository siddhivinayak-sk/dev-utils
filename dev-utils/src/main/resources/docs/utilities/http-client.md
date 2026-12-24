# HTTP Client
## What it does
Sends HTTP and HTTPS requests and shows the response with status, headers, body, size and timing. Around the single-request form it offers Environments with `{{name}}` variables, saved Collections, history, authentication including OAuth 2.0, WebSocket and Server-Sent Events sessions, import and export (cURL, Postman, OpenAPI, HAR), a Traffic inspector, and a local capture proxy that records the traffic of other applications.
## When to use it
Use it to try an API without a separate tool, to reproduce a request from a log or a cURL command, to compare two exchanges, or to look at what another application sends through a proxy on your own machine.
## How to use it
1. Choose the Method and enter the URL. The URL must start with `http://` or `https://`.
2. Type the request body into the Input editor. Leave it empty for no body. Type header lines into the second editor, one `Name: value` per line.
3. Set Body content type if the guess (JSON when the body starts with `{` or `[`, otherwise plain text) is wrong.
4. Add a Bearer token or Variables if the request needs them. Reference a variable as `{{name}}` in the URL, headers and body.
5. Press Run (or Send in the HTTP panel). Read the response in the Output tab.
6. Open the Traffic tab to inspect every exchange sent in this session.
In the HTTP panel, use the Auth, Query, Headers and Body tabs to edit a request. Query, header and form tables allow multiple entries. Body types include raw content with an editable media type, form fields, multipart fields and files, binary files and GraphQL. The response includes a basic HTML preview.
### Environments and variables
An Environment is a named set of variables, written one per line as `name=value`. Prefix a line with `secret:` to mask the value. Pick the active Environment in the Environment selector. Use New and Edit to manage them. If a `{{name}}` reference has no value in the active Environment, the tool lists the unresolved names and sends no request.
### Collections and history
Save to collection stores the current request, with a name, in a Collection. Collections can contain folders and are saved to a file. History lists earlier requests and can be cleared with Clear history. Secrets are masked in history, Collections and Environments unless you choose to include them when you export.
### Authentication
The HTTP panel supports None, Basic, Bearer, API key, Digest, custom header, AWS Signature V4, JWT Bearer, OAuth 1.0, Hawk, Akamai EdgeGrid and Atlassian ASAP. Credentials are masked on entry. Hawk response authentication is not verified. JWT and ASAP signing keys are not saved in exported collections and must be supplied again after import.

Open OAuth 2.0 from the bearer controls or select the OAuth tab. Supported grants include client credentials, authorization code with PKCE, password, refresh token, token exchange, device code and the legacy implicit grant. Discover accepts an issuer or well-known configuration URL; metadata JSON or individual endpoints can also be supplied. The Additional parameters tab allows custom authorization query, token query, token headers and token body fields. Use Get token to run the grant, Refresh, Revoke and Introspect for the token, and Use as bearer to put the access token into the request. Token responses and Set-Cookie headers are displayed only with Reveal secrets and are not persisted with stored tokens.

Show redirect URL reserves a loopback listener for authorization code flow until the configured port changes or the HTTP panel closes. The flow checks `state` and stops listening after the callback or after 5 minutes. ID token nonce comparison does not verify its signature. The implicit grant requires manually pasting the redirected browser URL. Password and implicit grants ask for confirmation because they are discouraged. The device code grant (RFC 8628) needs the device authorization URL, which Discover fills in when the issuer lists it. Get token shows the code and verification address; the utility polls until authorization succeeds, expires, is denied or is cancelled. NTLM and gRPC are not supported.
### WebSocket and SSE
The WebSocket tab connects to a `ws://` or `wss://` address with optional headers and subprotocols. It shows messages in arrival order, sends text or binary (hex) messages, sends a ping, filters and clears the log, and exports the log as JSON or text. The SSE tab opens an event stream and lists the events in arrival order. Both tabs have Connect, Disconnect and Reconnect. If the server answers an SSE request with something other than an event stream, the tab shows the HTTP status.
### Import and export
Import cURL turns a cURL command into a request. Export cURL opens the current request in the code dialog with cURL selected; choose Bash, PowerShell or CMD and copy the command. Secrets are masked unless Reveal secrets is enabled, so a masked command cannot authenticate until its placeholders are replaced. The Traffic tab can also copy a recorded request as cURL. Import file reads Postman Collection v2.1 or v2.0 files, Postman environment files, HAR 1.2 files and OpenAPI 3.x documents in JSON or YAML. OpenAPI import creates one folder per tag and one request per operation. Export Postman writes a Postman Collection v2.1 file, and an Environment can be exported as a Postman environment file. Generate code produces cURL, Java, Kotlin, Python and JavaScript fetch code. After an import, an Import report lists the imported items and every ignored item with its reason. Scripts, tests and pre-request scripts are ignored.
### HAR and the Traffic inspector
The Traffic tab lists each exchange with time, method, URL, status, duration and size. Select one to see the raw request and response, TLS details when available, and the timing phases. Filter by method, status class, host and text. Compare shows the difference between two selected exchanges, including a table of added, removed and changed headers. Export HAR writes the selected exchanges as a HAR 1.2 file and Import HAR reads one. Send to client turns an exchange into an editable request. The list keeps the 500 most recent exchanges of the HTTP client. Bodies larger than 2 MB are shown only up to 2 MB, with the full size displayed.
### Secrets and masking
Values of `Authorization`, `Proxy-Authorization`, `Cookie`, `Set-Cookie` and API key headers are masked in the list, the detail view, the response headers of this utility, generated code and HAR exports. Reveal secrets shows them in the Traffic view. Include secrets, after a confirmation, writes them in clear text to an export. No secret value is written to the application log.
## Inputs
The Input editor holds the request body. The second editor holds header lines in the form `Name: value`. Empty lines and lines starting with `#` are ignored. A header line without a colon is reported as an error.
## Options
### Method
Values: GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS, TRACE. Default: GET. Shown: always.
The HTTP method. The HTTP panel also accepts a custom method name.
### URL
Values: an `http://` or `https://` address, optionally with `{{name}}` references. Default: empty. Shown: always. Required.
### Body content type
Values: a media type such as `application/json`. Default: empty, which means the type is guessed from the body. Shown: always.
### Bearer token
Values: a token. Default: empty, which means no authentication. Shown: always.
Sent as `Authorization: Bearer ...`. Treated as a secret. If the URL uses plain `http`, the request is refused unless Allow plain HTTP with credentials is on.
### Variables (name=value per line)
Values: one `name=value` per line. Default: empty. Shown: always.
Values for `{{name}}` references. Treated as a secret. Lines starting with `#` are ignored.
### Follow redirects
Values: on or off. Default: on. Shown: always.
### Timeout (seconds)
Values: a whole number from 1 to 300. Default: 30. Shown: always.
Applies to connecting, reading and the total request time.
### Body view
Values: Pretty, Raw, Hex. Default: Pretty. Shown: always.
Pretty formats JSON, Raw shows the body text as received, Hex shows a hexadecimal dump.
### Allow plain HTTP with credentials
Values: on or off. Default: off. Shown: always.
Credentials sent over `http` can be read on the network. Turn this on only for a test server you control.
### Allow private and internal addresses
Values: on or off. Default: off. Shown: always.
Requests to loopback, private and link-local addresses are refused unless this is on.
## Output
| Tab | Shows |
|---|---|
| Output | The response body in the chosen Body view. |
| Preview | The response body, formatted as JSON when it is JSON. |
| Details | Status, Reason, Elapsed (ms), Final URL, Body size (bytes) and Response headers, with secret headers masked. A warning appears when certificate validation is disabled or the response uses an encoding that was not decoded. |
| History | The earlier runs of this tab, each restorable. |
## Using the output
Copy Output copies the body. Save Output writes it to a file. Use as Input moves the body into the Input editor. Send Output To passes the body to another utility, for example a JSON formatter. In the HTTP panel, Save response to file streams a large body to disk instead of showing it.
## Examples
### Request a JSON document
Input: empty · Options: Method = GET, URL = `https://example.org/`, Body view = Pretty
Output: the status, headers and body of the response. This example sends a real request and needs network access.
[Try this example](devutils:example/get-request)
## Limits and errors
Nothing is sent when the URL is missing or has another scheme, a header line is malformed, or a variable has no value. A failed request reports the stage (DNS, connect, TLS, timeout) and the cause. The HTTP client supports HTTP/1.1 and HTTP/2. HTTP/3 is not supported in this release. Scripting before and after a request is not supported. Request bodies can be compressed with gzip or deflate. Responses encoded with gzip, deflate or Brotli (`br`), also when several encodings are stacked, are decoded, and the encoded and decoded sizes are shown. The decoded body is limited by the maximum body size, so a response that expands beyond the limit is rejected. The request advertises `Accept-Encoding: gzip, deflate, br` unless you set the header yourself.
### Capture proxy: legal and ethical notice
The Capture tab starts a local proxy that records the traffic of other applications. Capture only traffic that you are authorised to inspect. Capturing or decrypting the traffic of other people without permission can be illegal. The first time you start the proxy you must acknowledge this notice.
### Capture proxy: starting and security
Start listens on the configured Port (default 8888, or 0 for a free port) and shows the address to enter in the other application. Dev Utils does not change the proxy settings of the operating system. The proxy binds to loopback addresses only by default. Choosing another Bind address lets other machines use the proxy, so a warning and a confirmation are required, and Proxy user and Proxy password must be set. A request without valid credentials is answered with status 407. If the port is in use, the proxy reports it and does not start. At most 256 connections are served at once, and further connections get status 503. The proxy stops when Dev Utils exits and is always stopped at start.
### Capture proxy: HTTPS interception and trust
Without interception, HTTPS connections are tunnelled and recorded with host, port, duration and byte counts but no content. Decrypt HTTPS traffic (interception) decrypts them. It needs an interception CA that Dev Utils generates on this machine only after you confirm. It is never created at installation or start. The CA is valid for 365 days by default, its private key is sealed in the Dev Utils database and is never written to a plain file or exported, and Export CA writes only the certificate as PEM or DER. The key uses the same protection as presets and notes. When you turn on the master password in Settings, the key is encrypted with it, and enabling, changing or turning off the password seals the key again. While the master password is locked, Generate CA, Regenerate CA and starting HTTPS interception show a message and change nothing, so unlock it first, for example by opening a protected note. If you have not set a master password, the key is stored unencrypted in the database file in your user data directory, like other secrets. If the database could not be opened in this session or is read-only because a newer version wrote it, the CA actions show a message and do not work. Anyone who trusts the CA and has its key can decrypt traffic, and trusting it lets this machine decrypt the traffic of every application that trusts it. A persistent indicator shows while interception is active. Regenerate CA makes older trusted certificates stop working. Delete CA removes the key and certificate, and you must also remove the certificate from the trust stores yourself.
To trust the CA, which Dev Utils never does for you:
1. Export the CA certificate.
2. Windows: open the file, choose Install Certificate, select Local Machine or Current User, and place it in Trusted Root Certification Authorities.
3. macOS: add it to Keychain Access and set Always Trust for SSL.
4. Linux: copy it to `/usr/local/share/ca-certificates/` as a `.crt` file and run `update-ca-certificates`.
5. Firefox: import it under Settings, Privacy and Security, Certificates, View Certificates, Authorities.
6. Java: run `keytool -importcert -trustcacerts -alias devutils -file ca.pem -keystore <cacerts>`.
### Capture proxy: Bypass hosts, upstream proxy and limits
Bypass hosts lists host names and wildcard patterns that are tunnelled without interception. Applications that use certificate pinning reject the CA and need an entry. A rejected host is listed as "client rejected certificate" with an offer to add it. An upstream proxy with optional credentials can be set to forward everything. The capture list keeps 1000 exchanges and 200 MB by default, drops the oldest first, and stores at most 2 MB of each body while forwarding the whole body. Intercepted clients are served over HTTP/1.1, so HTTP/2 clients are downgraded to HTTP/1.1. HTTP/3 traffic is not captured. WebSocket frames are recorded only if you enable it.
### Capture proxy: privacy of captured data
Captured exchanges are kept in memory and are not written to disk unless you export them. Secrets are masked in the list, details, HAR exports, generated code and the log until you choose Reveal or Include secrets. Clear removes all captured exchanges. Save as HAR, Send to client and Replay work as in the Traffic tab. The MCP server cannot start or stop the proxy or list its exchanges unless you enable the matching MCP tool.
## Related utilities
- [Notes](devutils:open/notes)
- [URL Encoder and Decoder](devutils:open/url)
- [Text Compare](devutils:open/text-compare)
