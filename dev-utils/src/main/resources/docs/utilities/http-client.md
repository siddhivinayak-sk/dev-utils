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
5. Press Run (or Send / Ctrl+Enter in the HTTP panel). Read the response in the Output tab.
6. Open Traffic to inspect exchanges sent by this Request workspace. Capture remains a separate workspace.
In the HTTP panel, Request contains a resizable vertical split: the request editor above and Response below, initially sharing the space equally. Sending leaves both visible and does not switch away from another workspace you opened while waiting. Drag the divider or use its collapse arrows to give either pane more room. The URL field expands with the window; Send also accepts Ctrl+Enter.

Choose HTTP, WebSocket or SSE using the radio buttons in Request. Each mode keeps its own draft when switching. The environment selector applies to all three modes; each HTTP Client panel can select its own environment independently. HTTP Send snapshots environment values before authentication, so editing the workspace during login cannot move a prepared token to a different API target. If that environment changes or is deleted while sending, extracted values are not applied and a notice is shown.

The left sidebar order is Collection, History, Environment, OAuth 2.0. Collection and History show the Request, Traffic and Capture tabs on the right. Environment and OAuth 2.0 show their saved-item lists and management icons on the left, with the selected item's editor on the right. Switching back preserves the selected request workspace tab. Opening OAuth from Request navigates to its sidebar; Use OAuth profile returns to Request.

Use the Auth, Query, Headers and Body tabs to edit an HTTP request. Settings contains timeout, HTTP version, follow redirects and optional warning dialogs. Compact request-action icons remain above the editor; hover an icon for its action name. Import and Export are grouped together. Import selects a format: cURL opens a multiline rich editor with a shell-dialect selector; Postman, OpenAPI and Dev Utils formats use files. Export selects Postman/Dev Utils collections, environments or OAuth profiles. cURL generation remains under Generate code, without a separate cURL-export action. OAuth profile imports update matching stable IDs; conflicting profile names are rejected. Exports mask secrets by default, and OAuth profile exports never include literal credentials or tokens.

Clear request and response resets the HTTP draft and displayed response without deleting environments, profiles, collections, history or Traffic. Response also has its own Clear action. Clearing is unavailable during Send.

Query, header and form tables allow multiple entries. Body types include raw content with an editable media type, form fields, multipart fields and files, binary files and GraphQL. Raw JSON and XML use the shared rich editor with syntax highlighting, formatting and parsing warnings at the offending line/column. Invalid content is still submitted, so negative API tests remain possible. `+json` and `+xml` media types are recognised.

Response -> HTML Preview uses JavaFX WebView, loaded only when the preview is selected. It preserves embedded and inline CSS rather than reducing the document to basic Swing HTML. Scripts, forms, navigation and external resources are disabled; linked stylesheets and external images will not load. The response preview limit is 1 MB and truncated responses show a notice. HTML/CSS requiring JavaScript or external resources cannot be reproduced completely.
### Environments and variables
Environment has its own sidebar tab with create, save, rename, clone and delete actions. With no environment selected, the right pane stays empty. Select an environment in the left-hand list to open it on the right and edit the Name, Value and Secret columns. Add starts editing the new variable name; remove applies to selected rows. Row borders and spacing remain visible in light and dark themes. Selecting Secret immediately masks its value, including table copies; Reveal secrets shows it and secret-value editing uses a password field otherwise. Changing a secret's name preserves its value. The heading shows Saved or Unsaved changes while a variable is being edited.

Pending rows and active cell edits survive switching sidebar tabs and selecting another environment. Save stores them in the shared workspace and confirms success. Non-empty rows require a name, and duplicate variable names are reported without silently dropping data. Request contains only the environment selector, showing No environment when none is selected. A missing `{{name}}` reference is reported before sending.

Environments, collections, history and named OAuth profiles are shared by HTTP Client panels and automatically saved to `http-workspace.json` in the application's data directory when writable storage is available. Atomic replacement avoids partially written files. Literal OAuth credentials such as client secrets and passwords, and secret environment values, are masked in `http-workspace.json` and their real values are sealed in the Dev Utils database, so they are restored after a restart. Generated tokens, raw token responses and browser cookies stay in memory. If a master password is set and still locked when HTTP Client opens, sealed values are not restored and are not overwritten in that session; unlock it and reopen HTTP Client. Credential references such as `{{clientSecret}}` persist as typed. A workspace-save failure is reported separately from the actual HTTP outcome, so it does not imply that a completed API request was never sent.
### Collections and history
The compact Collections icon toolbar and labelled right-click menu provide New collection, New folder, New request, Rename, Move, Duplicate, Export and Delete. Icons have tooltips and accessible names, and selection-dependent actions are disabled when unavailable. Folders can contain subfolders and requests. Collections, folders and requests have distinct icons in the tree, and requests show their method; the request open in the editor is underlined. Save to collection chooses a destination and saves the current request as a new item. Double-click a saved request or press Enter to open it; the Request tab title shows `Collection / Folder / Request` and a state of Saved, Unsaved changes or Not saved to a collection. Save writes the edits back to the opened request, or acts as Save to collection for a new request. Opening another request, creating one or clearing the editor while there are unsaved changes asks whether to save, discard or cancel; switching is not allowed while a request is being sent. Each request keeps its own Traffic, so opening another request shows only that request's exchanges. Move chooses a collection or folder; a folder cannot be moved into itself or its descendants. Moving a top-level collection changes its position before another collection. Destination lists display original collection names and folder paths without artificial number prefixes. Duplicate names are supported: selection uses the exact internal node location, never a name lookup. Delete operates on the selected node, including nested requests and duplicate names, and selects an adjacent item or its parent afterward. Move and Duplicate keep the resulting item selected. Right-click first selects the item under the pointer.

The grouped Export action writes the selected collection, folder or request as a portable Dev Utils collection or Postman Collection v2.1. Import restores exported collections. Saving the first request creates the default collection directly, without leaving an uncommitted empty collection if a destination dialog is cancelled. Collections and history persist automatically and are shared across HTTP Client panels. Shared updates preserve list selections and selection-dependent actions. Double-click or Enter opens the selected history request. Clear history does not clear request Traffic. Secrets are masked unless you explicitly choose to include them in a collection export.
### Authentication
The HTTP panel supports None, Basic, Bearer, OAuth 2.0, Browser based Cookie, API key, Digest, custom header, AWS Signature V4, JWT Bearer, OAuth 1.0, Hawk, Akamai EdgeGrid and Atlassian ASAP. Bearer and OAuth 2.0 are separate authentication types. Credentials are masked on entry. Hawk response authentication is not verified. JWT and ASAP signing keys are not saved in exported collections and must be supplied again after import.

OAuth 2.0 has a sidebar profile list and create, save, rename, clone and delete icons. With no profile selected, the right pane stays empty. Selecting a profile opens its setup on the right. OAuth 2.0 in Request shows the configured-profile dropdown. Empty HTTP/WebSocket/SSE selectors display No OAuth profile and are disabled until a profile is available. Send obtains a token if needed, reuses valid tokens across panels, and refreshes expired tokens when possible before sending the API request. Credential references resolve against that Request's environment without replacing the references in the saved profile. Changing referenced environment values or profile configuration prevents reuse of a token acquired with different credentials. Deleting a profile leaves its request references unresolved rather than silently selecting a different profile.

Supported grants include client credentials, authorization code with or without PKCE, password, refresh token, token exchange, device code and the legacy implicit grant. PKCE remains the recommended authorization-code mode. Discover accepts an issuer or well-known configuration URL; metadata JSON or individual endpoints can also be supplied. The Additional parameters tab allows custom authorization query, token query, token headers and token body fields. Get token, Refresh, Revoke and Introspect retain their existing behavior. Use OAuth profile selects the named setup in Request and changes Request authentication to OAuth 2.0. Copy access token does not require revealing it. The profile heading shows Saved or Unsaved changes, and Save stores every field of the profile, including the client secret. Token responses and Set-Cookie headers are displayed only with Reveal secrets and are not persisted.

WebSocket and SSE reuse the global environment and OAuth profiles through their own Auth controls; Bearer and explicit headers remain available. Deleted OAuth selections remain unresolved across refreshes instead of switching credentials. WebSocket keeps its subprotocols/messages, while SSE remains a one-way event stream with its existing reconnect/Last-Event-ID behavior. Send/ping actions require an open WebSocket connection; log actions require available data. SSE Clear removes the displayed non-stream response as well as its log.

#### Browser based Cookie authentication

Select Browser based Cookie for an HTTPS API protected by browser SSO, including Azure App Service/Functions Easy Auth configured to redirect unauthenticated requests. Optional Safe login/check URL should be a protected, read-only resource on the endpoint's exact origin. Otherwise the actual endpoint is checked with GET; choose a safe URL if GET on that endpoint has side effects.

A redirect, 401/403 or sign-in HTML triggers the existing isolated JavaFX login helper. Complete sign-in/MFA yourself. Only Secure cookies applicable to the API's origin and cookie path are imported, including App Service session-cookie names and chunks; upstream identity-provider cookies are not copied to the API. A native, redirect-disabled GET verifies the session before the actual request is sent. GET checks do not require OAuth discovery JSON and stop after response headers, so an event-stream response does not leave verification waiting for events. An unprotected endpoint does not open a browser.

Cookies are memory-only, respect known expiry and paths, and are omitted from persisted requests/history/profile exports. Imported-cookie response headers are filtered from results, Traffic and the ordinary cookie jar. Normal API redirects are recorded and follow the Request setting; cookies are reapplied only on same-origin redirects and matching paths. Login failure or cancellation prevents the actual request; a later rejection is reported without automatically replaying an API mutation. Explicit retry settings still apply to HTTP execution.

This is not an Entra access-token grant and does not bypass authorization, Conditional Access, device compliance or a Function key. A provider that returns only an HTTP error without offering browser sign-in may need a gateway-configured redirecting check resource. An embedded-browser restriction can prevent login; use the manual gateway-cookie workflow or supported bearer authentication instead.

#### Request-local Traffic

Traffic belongs to this HTTP Client panel's Request, not to other panels, OAuth backchannels or Capture. Each followed redirect records its actual method, URL, application-level request headers, status, response headers/body, TLS details and available timing. POST-to-GET redirects discard the request body as required; cross-origin redirects strip credentials. Redirect-limit and subsequent transport failures retain already received hops plus an explicit failure entry. The final response uses its decoded body and encoded/decoded sizes. Bodies are capped at 2 MB; streamed request bodies are represented by available bytes and their total size. These are Java HTTP application-level observations, not a byte-for-byte wire capture; DNS/connect/TLS phase timings are not invented. Clear Traffic and HAR import/export operate only on this panel's store.

Capture contains proxy controls and its own inspector for the shared capture store, with filtering, request/response details, Compare, HAR import/export, Send to client and Clear. Refreshes preserve selected exchanges; Compare requires two selections and Send to client requires a selection. Start becomes available after acknowledging the capture notice. HTTPS interception and certificate-authority actions are disabled when no authority is available. Request, Traffic and Capture have independent Reveal controls; Request's control updates its credentials, response headers and history display without revealing Traffic or Capture implicitly.

The workspace layout and separate OAuth type follow [Postman environments](https://learning.postman.com/docs/use/send-requests/variables/managing-environments/), [OAuth 2.0](https://learning.postman.com/docs/use/send-requests/authorization/oauth-20/) and [unified imports](https://learning.postman.com/docs/getting-started/importing-and-exporting/importing-data/). Cookie flow is grounded in [Microsoft's App Service/Functions authentication overview](https://learn.microsoft.com/en-us/azure/app-service/overview-authentication-authorization) and [cookie domain/path/expiry rules](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie). Protocol behavior follows [HTTP redirects](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Redirections), [WebSocket subprotocols](https://developer.mozilla.org/en-US/docs/Web/API/WebSocket/WebSocket) and [SSE](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events).

For an identity provider or API protected by a separate browser SSO gateway, select **Enable gateway session cookies** in OAuth Configuration. It is off by default; enabling it shows the gateway settings panel and activates **Use managed browser login**, positioned immediately below it and selected by default. Disabling gateway cookies hides the settings and immediately stops using its cookies on subsequent requests, without clearing the entered manual settings.

For manual cookie entry, uncheck **Use managed browser login**, then:

1. Sign in to the protected discovery URL in your browser. In browser developer tools, inspect the successful discovery request and copy its `Cookie` request header **value**. Do not copy the `Cookie:` prefix or `Set-Cookie` attributes. Include all session-cookie chunks, for example `_oauth2_proxy_0=...; _oauth2_proxy_1=...`. Only include cookies required by the gateway.
2. Set **Gateway HTTPS origins (comma-separated)**, for example `https://idp.example.org, https://api.example.org`, without realm or endpoint paths. Every listed origin receives the same cookies. Only list hosts you explicitly trust with this session: there are no wildcards or automatic subdomain matches, and ports are matched exactly (`443` is the HTTPS default). Set the cookie path from the browser cookie details (usually `/`); this path applies to every origin. If the supplied cookies have different paths, choose a scope permitted by all of them. Paste the header value into Gateway session cookies; remove any `Cookie` entry from OAuth Token headers.
3. Use Discover and the normal OAuth actions, then Use as bearer and Send in HTTP Client. The enabled session applies to matching HTTP Client requests as well as discovery, token acquisition, refresh, device authorization/polling, introspection and revocation. Matching uses the final environment-resolved request URL. OAuth client authentication and HTTP request authentication remain separate from gateway cookies. Existing request cookies are preserved unless the same name is present in the gateway settings, in which case the gateway value takes precedence. The setting is independent of bearer-token selection, so it also works with a manually supplied token or another request authentication type. Browser authorization pages use the browser's own session; this feature does not inject cookies into the browser.

Sharing the same cookie with multiple origins only works if those gateways accept the same session. Separate gateway instances with different session secrets or stores may require separate logins/cookies; adding an origin to the list cannot make an incompatible gateway accept the cookie.

Gateway cookies are masked on entry, held only in this HTTP Client panel's memory and not inserted into saved requests, history, generated code, collections or stored OAuth tokens. OAuth request cookies and gateway response `Set-Cookie` headers are hidden in the OAuth console even with Reveal secrets. On matching HTTP Client requests, response `Set-Cookie` entries for the imported cookie names are omitted from results/Traffic exports and are not added to the regular cookie jar; unrelated application cookies still work normally. Clear OAuth disables the feature and clears its settings; closing the panel discards imported cookies. In-flight requests use the settings captured when started.

Redirects are not followed on gateway-authenticated HTTP requests. Redirects and OAuth HTML login responses report `gateway_login_required`; HTTP Client also reports this for HTML 401/403 responses, while successful HTML API responses remain available. In manual mode, reauthenticate in the browser and replace the cookies when the session expires. Ordinary JSON OAuth errors such as `invalid_client` remain OAuth errors. Use direct endpoint URLs if the server normally redirects.

#### Optional managed-browser gateway login

**Use managed browser login** is selected by default but is inactive until **Enable gateway session cookies** is checked. Enter the protected HTTPS issuer or exact discovery URL in **Issuer or OpenID configuration URL**; there is no separate login URL. For an issuer, the utility removes trailing slashes and appends `/.well-known/openid-configuration`, using the same resolution as Discover. The discovery origin must be in **Gateway HTTPS origins (comma-separated)**. Add an API origin only if it accepts the same gateway session.

**Gateway session cookies** and **Gateway cookie path**, including their labels, are disabled and not required in managed mode. Browser cookies are collected automatically, with their individual paths. The disabled manual values are ignored, preserved and re-enabled when managed login is unchecked. The trusted-origin list remains enabled and required to control where imported cookies may be sent. Changing the issuer or gateway settings invalidates the imported session.

Before Discover, Get token, Refresh, Introspect, Revoke, linked bearer renewal and HTTP Client Send, the utility performs a redirect-disabled GET to that URL using the current session if available. A redirect, 401/403 or HTML response opens an isolated JavaFX browser. Complete SSO/MFA yourself. Successful return to the discovery URL imports only Secure `_oauth2_proxy` cookies and numbered chunks, including HttpOnly cookies; upstream Entra cookies are not imported. The utility then verifies discovery JSON with native Java HTTP before performing the requested action once. An unprotected discovery URL does not open a browser. Pasted discovery JSON is parsed without a browser or network check.

Imported cookies remain in memory, separate from request models/history/exports and the manual cookie field. Individual cookie paths and known expiry are respected, together with the configured origin scope. As in manual mode, the same imported session may be sent to every explicitly listed trusted origin; list only gateways accepting that session. Different gateways need their own login/session configuration. The discovery check detects expiry/rejection before each action, but an API-only rejection or an expiry between check and Send is reported without automatically replaying the API request. No token POST, revocation or API mutation is retried automatically.

The browser runs in a separate JVM to isolate JavaFX's JVM-global `CookieHandler` and uses a new temporary local-storage directory, removed when the helper finishes. No existing browser profile is reused. Cancel/closing the login window, Stop authorization, Clear OAuth or closing HTTP Client stops active login; login times out after five minutes. Disable either checkbox to stop subsequent managed-session use. Clear discards imported cookies and resets to gateway cookies disabled, managed login selected; close also discards cookies. TLS validation stays enabled. Packaged runtimes retain their Java executable for this helper; IDE/shaded-JAR runs use their current Java runtime. No Playwright dependency or browser download is needed for the production feature.

Enterprise SSO policies may reject embedded browsers. If JavaFX cannot authenticate, turn off managed login and use the existing manual cookie workflow. The restricted response HTML preview remains separate and unchanged.

#### Browser-session validation and alternatives

Browser automation collects cookies after sign-in; it does not eliminate required user interaction or guarantee acceptance by enterprise Conditional Access/device-compliance policies. The optional development PoC also compares a visible Chromium browser through Playwright's isolated-context and HttpOnly cookie APIs.

The existing JavaFX response preview is not used for login. Launching the system browser with `Desktop.browse` or receiving a loopback OAuth code does not transfer its gateway cookies into Java. Reusing an ordinary Chrome profile via remote debugging is not a suitable integration: Chrome restricts debugging of its default data directory, and a dedicated automation context is the safer boundary.

Sources: [Playwright Java authentication and state sensitivity](https://playwright.dev/java/docs/auth), [isolated contexts and cookie APIs](https://playwright.dev/java/docs/api/class-browsercontext#browser-context-cookies), [Microsoft interactive browser/MFA guidance](https://learn.microsoft.com/en-us/entra/msal/dotnet/acquiring-tokens/using-web-browsers), [Chrome remote-debugging profile restrictions](https://developer.chrome.com/blog/remote-debugging-port).

The single issuer input follows [OpenID Connect Discovery section 4.1](https://openid.net/specs/openid-connect-discovery-1_0.html#ProviderConfigurationRequest). The adjacent gateway controls and mode-specific disabled fields follow [related-control grouping](https://www.w3.org/WAI/tutorials/forms/grouping/) and [clear form instructions](https://www.w3.org/WAI/tutorials/forms/instructions/), adapted to Swing.

In the tested tenant, the JavaFX PoC completed Entra sign-in and exposed the two Secure/HttpOnly gateway cookie chunks to Java. Native Java discovery returned 302 without cookies and 200 JSON with them; empty token/introspection requests returned 302 without cookies and OAuth JSON errors with them (400 `invalid_request`, 401 `invalid_client`). This verifies gateway access, not token issuance. Edge closed during sign-in with `TargetClosedError`; the cause is unresolved, so it has not been validated. The production checkbox uses the demonstrated JavaFX approach with separate-JVM isolation, cookie scope/expiry handling and temporary-storage cleanup.

OAuth inputs start at the top of the Configuration tab. Configuration initially receives 60% of the space and token results 40%, with a draggable divider. Actions remain above the split, accessible while scrolling the form or viewing the console. Secondary actions use icons with descriptive tooltips.

Choose IP (`127.0.0.1`) or Hostname (`localhost` or a locally mapped domain) for the callback. A mapped domain must resolve only to a loopback address. Random port on each run is enabled by default. Disable it to reuse the most recently displayed port or enter a fixed callback port. With reuse enabled, port 0 selects a free port once and remembers it until cleared; stopping or restarting authorization keeps this port. Show redirect URL reserves the listener. Changing the port, random-port mode or hostname releases the reservation. Register the exact displayed URI in Keycloak or your provider, including hostname, port and `/callback` path. If a fixed port is occupied, the failure is shown rather than silently switching ports.

Stop authorization closes the callback listener and interrupts the current operation. Restart authorization stops the old attempt and starts a new one with a new state/PKCE verifier. Clear OAuth stops active work and clears configuration, tokens, additional parameters and raw logs. Results from stopped attempts do not replace the cleared or restarted state. The flow checks `state` and stops listening after the callback or after 5 minutes. ID token nonce comparison does not verify its signature. The implicit grant requires manually pasting the redirected browser URL. The device code grant (RFC 8628) needs the device authorization URL, which Discover fills in when the issuer lists it. Get token shows the code and verification address; the utility polls until authorization succeeds, expires, is denied or is cancelled.

OAuth console opens a separate tab showing timestamped authorization URLs, callbacks, OAuth HTTP request headers/body, response status/headers/body, redirects and failures. Logs are local, in memory, limited to the latest 1 MB and hidden until that console's Reveal secrets is selected. Copy console copies the displayed contents; Clear console empties it. Browser-internal requests and responses cannot be observed by this console; use the Capture proxy or browser developer tools for those. These are application-level HTTP details, not a byte-for-byte HTTP/2 wire capture.

Show HTTP and OAuth warning dialogs is off by default in Request -> Settings. Enable it to restore plain-HTTP, private-address and legacy-grant confirmations. This setting applies to this HTTP Client panel, not to MCP or the standalone utility's security options. TLS certificate validation remains enabled.

When a selected OAuth profile token expires, Send renews it before sending the API request. Expiry comes from `expires_in` or the JWT `exp` claim. A refresh token is preferred, including rotated refresh tokens; otherwise the selected grant is run again using the current OAuth configuration. Authorization code may require a new browser sign-in. Renewal errors prevent the API request and appear in the status. Manually entered bearer tokens are not linked to OAuth, tokens without known expiry are left unchanged, and a 401 does not blindly retry a potentially non-idempotent API request.

NTLM and gRPC are not supported.
### Postman comparison and research
This release targets local/offline HTTP Client workflows, not full Postman service parity.

| Workflow | HTTP Client support |
|---|---|
| HTTP requests, query/header tables, raw/form/multipart/binary/GraphQL bodies | Available; rich raw JSON/XML diagnostics added in 1.4.0 |
| Auth helpers, OAuth grants, token refresh, browser callbacks | Available; no-PKCE flow, callback hostname, stop/restart, clear/copy and automatic renewal added in 1.4.0 |
| Collections, nested folders, request editing and portability | Available; complete selected-node management added in 1.4.0 |
| Local console, response headers/body, HTML preview and debugging | Traffic inspector and OAuth console; styled WebView preview added in 1.4.0 |
| Environments, variables, history, code snippets, cURL/OpenAPI/Postman/HAR transfer | Available |
| WebSocket, SSE and local capture | Available |
| JavaScript pre/post-request scripts, collection runner and data-driven tests | Not implemented; imported scripts are reported as unsupported |
| gRPC, MQTT, Socket.IO, HTTP/3 and NTLM | Not implemented |
| Cloud workspaces, team collaboration, hosted mocks, monitors, API governance and AI agents | Outside this local utility's release scope |

Research sources:
- [Postman overview](https://learning.postman.com/docs/getting-started/overview/)
- [OAuth 2.0 configuration and token refresh](https://learning.postman.com/docs/use/send-requests/authorization/oauth-20/)
- [Console and raw request debugging](https://learning.postman.com/docs/use/send-requests/response-data/troubleshooting-api-requests/)
- [Collections and nested organization](https://learning.postman.com/docs/use/use-collections/overview/)
- [Request body formats](https://learning.postman.com/docs/use/send-requests/create-requests/parameters/)
- [OAuth native-app loopback callbacks (RFC 8252)](https://www.rfc-editor.org/rfc/rfc8252.html)
- [JavaFX WebView](https://openjfx.io/javadoc/26/javafx.web/javafx/scene/web/WebView.html) and [JavaFX 26 requirements](https://github.com/openjdk/jfx26u/blob/master/doc-files/release-notes-26.md)
- [jsoup HTML safelist sanitizer](https://jsoup.org/cookbook/cleaning-html/safelist-sanitizer)
- [Swing resizable split panes](https://docs.oracle.com/javase/tutorial/uiswing/components/splitpane.html)
- [Swing typed combo-box models and renderers](https://docs.oracle.com/javase/tutorial/uiswing/components/combobox.html)
- [Swing table models, editing and rendering](https://docs.oracle.com/javase/tutorial/uiswing/components/table.html)
### WebSocket and SSE
WebSocket mode in Request connects to a `ws://` or `wss://` address with optional headers and subprotocols. It shows messages in arrival order, sends text or binary (hex) messages, sends a ping, filters and clears the log, and exports the log as JSON or text. SSE mode opens an event stream and lists the events in arrival order. Both modes have Connect, Disconnect and Reconnect. If the server answers an SSE request with something other than an event stream, SSE shows the HTTP status.
### Import and export
Import selects cURL to turn a pasted command into a request. Generate code provides cURL; choose Bash, PowerShell or CMD and copy the command. Secrets are masked unless Reveal secrets is enabled, so a masked command cannot authenticate until its placeholders are replaced. To generate cURL for an exchange, use Send to client and then Generate code. Import also reads Postman Collection v2.1 or v2.0 files, Postman environments, OpenAPI 3.x JSON/YAML, Dev Utils collections/environments and OAuth profiles. Traffic and Capture provide separate HAR 1.2 import/export actions. OpenAPI import creates one folder per tag and one request per operation. Export Postman writes a Postman Collection v2.1 file, and an environment can be exported as a Postman environment file. Generate code produces cURL, Java, Kotlin, Python and JavaScript fetch code. After an import, an Import report lists the imported items and every ignored item with its reason. Scripts, tests and pre-request scripts are ignored.
### HAR and the Traffic inspector
The Traffic tab lists each exchange with time, method, URL, status, duration and size. Select one to see the raw request and response, TLS details when available, and the timing phases. Filter by method, host and text. Compare shows the difference between two selected exchanges, including added, removed and changed headers. Export HAR writes selected exchanges, or the visible exchanges when none are selected, as a HAR 1.2 file; Import HAR reads one. Send to client turns an exchange into an editable request. Traffic is kept per request: exchanges sent from a collection request stay with it and return when it is reopened. The list keeps the 500 most recent exchanges of the open request. Bodies larger than 2 MB are shown only up to 2 MB, with the full size displayed.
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
Captured exchanges are kept in memory and are not written to disk unless you export them. Secrets are masked in the list, details, HAR exports, generated code and the log until you choose Reveal or Include secrets. Clear in Capture's inspector removes captured exchanges without clearing Request Traffic. Export HAR and Send to client work as in the Traffic tab; Send to client loads a request for review before you send it. The MCP server cannot start or stop the proxy or list its exchanges unless you enable the matching MCP tool.
## Related utilities
- [Notes](devutils:open/notes)
- [URL Encoder and Decoder](devutils:open/url)
- [Text Compare](devutils:open/text-compare)
