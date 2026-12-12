# Basic Auth Header Generator

## What it does
Generates an HTTP `Authorization: Basic` header offline from a username and password.

## When to use it
Use it when an HTTP client or service requires a Basic authentication header.

## How to use it
1. Enter the username and password.
2. Run the generator and copy the Output header.
3. Use the header only over a trusted TLS connection.

## Inputs
Both credential fields are masked and excluded from session persistence. Empty values are allowed. The generated header is itself a credential.

## Options
### Username
Enter the user ID. A colon and ASCII control characters are not allowed.

### Password
Enter the password. Colons are allowed; ASCII control characters are not.

## Output
The Output tab contains the complete header. Base64 is reversible and does not encrypt credentials. Preview and Details contain no credential values. History retains earlier results and credentials in memory until cleared or the tab is closed.

## Using the output
Copy the header into a trusted HTTP client. Do not commit it, share it, or send it over an unencrypted connection.

## Examples
Generate a header using non-secret example credentials.

[Try this example](devutils:example/sample)

## Limits and errors
Each field is limited to 4096 UTF-16 code units. Malformed Unicode, ASCII control characters and colons in usernames are rejected. Values are NFC-normalized and encoded as UTF-8 before Base64 encoding. Servers that expect a different character encoding or Unicode handling may not accept non-ASCII credentials. No network request is made.

## Related utilities
- [Base64](devutils:open/base64)
- [HTTP Client](devutils:open/http-client)
