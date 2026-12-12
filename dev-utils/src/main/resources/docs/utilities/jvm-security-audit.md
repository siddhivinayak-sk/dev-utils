# JVM TLS Security Audit

## What it does
Displays the running application's default SSL context, TLS protocols and cipher suites, relevant live Java security properties, and TLS system-property overrides. It runs locally without a network connection and does not change settings.

## When to use it
Use it to inspect this Dev Utils JVM's TLS defaults and algorithm-constraint policy while troubleshooting. It does not inspect another process, machine, server, or individual connection.

## How to use it
1. Open JVM TLS Security Audit.
2. Optionally select Include supported protocols and cipher suites.
3. Press Run and review Output and warnings.

## Inputs
No input is required. Values are read from the current JVM when the utility runs.

## Options
### Include supported protocols and cipher suites
When enabled, include the provider's supported protocols and cipher suites as well as its defaults. Supported does not mean enabled or negotiable.

## Output
| Tab | Shows |
|---|---|
| Output | JSON containing the default SSL context provider, protocols, cipher suites, selected live security and system properties, and warnings. An absent property is `null`. |
| Preview | A summary of the provider, default protocols, cipher count, and warnings. |
| Details | Provider, default protocols, and default cipher count. |
| History | Earlier runs in this tab. |

## Using the output
Copy or save the JSON report for inspection. It includes local JVM configuration and should be shared only when appropriate. The corresponding MCP tool is disabled by default.

## Examples
### Inspect JVM defaults
Run the utility with Include supported protocols and cipher suites off.

[Try this example](devutils:example/defaults)

## Limits and errors
The security properties are current runtime values, not necessarily the original `java.security` file. Missing or empty constraint properties do not by themselves establish whether an algorithm can be negotiated. Warnings cover selected obsolete protocol and cipher names and are not exhaustive. A default-listed algorithm can still be restricted; application settings, providers, peers, trust configuration, certificates and per-connection choices affect actual handshakes. This is not a compliance assessment, trust validation or remote server scan.

## Related utilities
- [Certificate Decoder](devutils:open/certificate-decoder)
- [Keystore Inspector](devutils:open/keystore)
