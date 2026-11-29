# JOSE Decoder

## What it does
Decodes any JOSE token, whether a JWS, a JWE, or an unsecured JWT, and shows its structure without a key. It lists the token type and serialization, the header, the payload of a signed token, the claim times with their relative age, the segments with their sizes, and the signature in Base64URL and Hex. Compact and JSON serializations are supported.

## When to use it
Use it to look inside a token you received, to see which algorithm and key id it names before you pick a key, or to check the sizes of the IV and tag segments of a JWE.

## How to use it
1. Paste the token into the Input editor.
2. Press Run.
3. Read the type, header, payload, claims, and segments in the Output tab.
4. To check the signature or decrypt the token, open JWS, JWE, or JWT with the proper key.

## Inputs
A JOSE token as text: three dot-separated parts for a JWS or JWT, five for a JWE, or a JSON serialization. Decoding needs no key, so there are no key fields.

## Options
### Algorithm
Values: jose-decode. Default: jose-decode. Shown: always.

JOSE Decoder has one operation, so the list has a single entry.

### Input encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.
 Automatic uses the text as typed, like Raw.
How the text in the Input editor becomes bytes. Keep Raw for a token.

### Output encoding
Values: Automatic, Raw, Hex, Base64, Base64 URL-safe, Base32. Default: Automatic. Shown: always.

How the report bytes are written. Automatic writes the report as text.

## Output
| Tab | Shows |
|---|---|
| Output | A text report: the type and serialization, the algorithm (alg), the encryption (enc), the key id (kid), the header, the payload, the claim timestamps, the segments with their sizes, and the signature. |
| Preview | Nothing separate. JOSE Decoder has no preview. |
| Details | The type, the serialization, and when present the algorithm, the encryption, and the key id. |
| History | The earlier runs of this tab, each restorable. |

Output encoding values are Automatic, Raw, Hex, Base64, Base64 URL-safe, and Base32. JOSE Decoder generates nothing. For a JWE, the segments list shows the Initialization Vector and the Authentication Tag that the encrypting tool generated, with their sizes in bytes.

## Using the output
Copy Output copies the report. Save Output writes it to a file. Send Output To passes the report to JSON Formatter and Validator. A pipeline chains several steps. Save the options as a Preset. Decoding does not verify the signature or decrypt the content, so do not trust a decoded payload.

## Examples
### Decode a signed token
Input: a sample HS256 token · Options: Algorithm = jose-decode

Output: a report that starts with `Type: JWS (Compact)` and `Algorithm (alg): HS256`, followed by the header, the payload, the claim timestamps, the segment sizes, and the signature.

[Try this example](devutils:example/decode-token)

## Limits and errors
A token that is not well formed, for example one with the wrong number of parts or a segment that is not valid Base64URL or JSON, is reported with the name of the segment and the reason. An empty input is rejected. JOSE Decoder has no verify operation, so it never shows the Valid or Invalid banner. Use JWS, JWE, or JWT with the key to confirm authenticity.

## Related utilities
- [JWS](devutils:open/crypto.jws)
- [JWE](devutils:open/crypto.jwe)
- [JWT](devutils:open/crypto.jwt)
- [JWT Security Inspector](devutils:open/jwt-inspector)
- [JSON Formatter and Validator](devutils:open/json-format)
