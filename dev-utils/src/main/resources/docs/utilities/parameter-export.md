# DH, EC and DSA Parameter Exporter

## What it does
Exports public RFC 7919 finite-field Diffie-Hellman groups or named NIST elliptic-curve identifiers, or generates fresh DSA parameters, as PEM or DER.

## When to use it
Use it when software requires a public DH, EC or DSA parameter file. To generate a key pair, use Key Generator instead.

## How to use it
1. Select the parameter type and standard group or curve.
2. Select PEM or DER and run.
3. Save the output.

## Inputs
No input file or secret is required.

## Options
### Parameter type (DSA is legacy; generation can be slow and cannot be interrupted)
Choose DH for finite-field Diffie-Hellman, EC for an elliptic curve, or DSA to generate a fresh 2048-bit modulus with a 256-bit subgroup. DSA is legacy and is not recommended for new signatures.

### FFDHE group
Choose an RFC 7919 group: ffdhe2048, ffdhe3072, ffdhe4096, ffdhe6144 or ffdhe8192.

### EC curve
Choose P-256, P-384 or P-521.

### Output format
Choose PEM for a text-armored file or DER for binary ASN.1.

## Output
The Output tab contains DH output as a PKCS#3 `DHParameter` containing the standard prime and generator, EC output as the named curve's ASN.1 object identifier, or DSA output as a `Dss-Parms` sequence containing p, q and g. PEM labels are `DH PARAMETERS`, `EC PARAMETERS`, and `DSA PARAMETERS`, respectively. Details and Preview identify the selection; History contains previous runs.

## Using the output
Save it as a new file and configure compatible software to use it.

## Examples
Export the standard ffdhe2048 group.

[Try this example](devutils:example/ffdhe)

## Limits and errors
Parameters are public and are not private keys. Selecting a standard DH group or EC curve does not generate a fresh prime. DSA generation is manual and can take a long time; cancellation cannot interrupt a provider already generating parameters, and only one DSA generation can run at a time in this application. Custom DH prime generation and arbitrary curves are not supported. PKCS#3 DH, named-curve EC and DSA parameter inspection are available in Certificate Decoder; explicit EC parameter inspection is not supported. Compatibility and security depend on the consuming application and its configuration.

## Related utilities
- [Key Generator](devutils:open/crypto.keygen)
