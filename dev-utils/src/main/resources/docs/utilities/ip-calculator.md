# IP Subnet and Address Calculator
## What it does
Calculates IPv4 and IPv6 subnets, converts address representations and expands bounded address ranges without network access.
## When to use it
Use it to inspect a CIDR prefix, convert an address to decimal, hexadecimal or binary, or list a small range.
## How to use it
1. Select an action and enter an address, CIDR or range.
2. For numeric conversion, select IPv4 or IPv6.
3. Run the utility and copy the output.
## Inputs
Calculate accepts a literal address with an optional prefix, such as `192.0.2.7/24` or `2001:db8::1/64`. A missing prefix means `/32` or `/128`. Convert accepts a literal or an unsigned decimal, `0x` hexadecimal or `0b` binary integer. Expand accepts a CIDR or inclusive range such as `192.0.2.1 - 192.0.2.10`.
## Options
### Action
Calculate subnet displays the network, mask, last address and count. Convert address displays the address and numerical representations. Expand range lists every address including its endpoints.
### Numeric address family
Choose IPv4 or IPv6 for numeric conversion. Literal addresses determine their own family.
## Output
The Output tab contains the report or address list; Preview shows the report as a table. Details shows the report values, and History holds earlier runs. For IPv4 prefixes shorter than /31, the report includes the broadcast address and conventional usable range. For /31 it treats both addresses as usable on a point-to-point link; for /32 it shows the single address. IPv6 has no broadcast. Expand outputs one address per line.
## Using the output
Copy or save the output. The mask and address values are representations, not a check that a network is assigned or reachable.
## Examples
`192.0.2.7/24` has network `192.0.2.0/24` and 256 addresses. `2001:db8::1/64` has 18446744073709551616 addresses.

[Try this example](devutils:example/ipv4)
## Limits and errors
Expansion is limited to 4096 addresses. Ranges must be ordered and use the same address family. Hostnames, IPv6 zone identifiers and IPv4 octets with leading zeroes are rejected. Numeric inputs must fit the selected address width.
## Related utilities
- [HTTP Client](devutils:open/http-client)
