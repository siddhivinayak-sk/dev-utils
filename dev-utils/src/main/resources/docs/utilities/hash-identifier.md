# Hash Identifier

## What it does
Identifies the likely algorithms behind a hash value from its length, character set, and format prefix. It lists candidates ranked by likelihood, and reports the encoding and the bit length. It recognizes plain hexadecimal and Base64 digests, modular crypt strings such as bcrypt, and LDAP-style `{SCHEME}` values. It carries over the checks of the former crypto Hash Identifier.

This is a security tool. See the authorized-use notice below.

## When to use it
Use it when you find a hash in a dump, a database, or a log and need to know what produced it before you pick a tool to verify or test it.

## How to use it
1. Paste one hash per line into the Input editor.
2. Press Run. Auto-run is on by default, so the result updates as you type.
3. Read the ranked candidates in the Output or Preview tab.
4. Open the suggested Hash Generator algorithm to compute the same hash from known text.

Authorized-use notice: because this is a security tool, a banner at the top of the tab reads "Use this tool only on systems and data you are authorized to test." It asks you to work only on hashes you have permission to analyze. Dismiss hides the banner for this tool. The choice is remembered in later sessions.

## Inputs
One hash value per line. Blank lines are skipped and each line is trimmed. An empty input is rejected.

## Options
This utility has no options.

## Output
| Tab | Shows |
|---|---|
| Output | For each line: the input, its encoding (hexadecimal in lower, upper, or mixed case, Base64, Base64URL, modular crypt format, or LDAP scheme), the format prefix when there is one, the bit length, and the candidates ranked by likelihood with their group, likelihood percentage, and matching rule. Output is text. |
| Preview | A table for a single hash, or one group per line for several hashes. |
| Details | The line count, how many lines were identified, and for the first line the digest, bit length, encoding, format prefix, top candidate, candidate count and names, and the matching Hash Generator algorithm. With several lines, each line adds its own entries. |
| History | The earlier runs of this tab, each restorable. |

A line with no match shows "No algorithm identified." and a warning that lists what to check.

## Using the output
Copy Output copies the report. Save Output writes it to a file. Use as Input moves the report into the Input editor. Send Output To passes the result on. From this tool the Hash Generator suggestion carries the matching algorithm names so you can hash a guess with the same algorithm. A pipeline chains several steps, and a Preset saves your setup.

## Examples
### Identify an MD5 digest
Input: `5d41402abc4b2a76b9719d911017c592` · Options: none

Output: a lowercase hexadecimal value of 128 bits, with MD5 among the ranked candidates.

[Try this example](devutils:example/md5-digest)

### Identify a bcrypt hash
Input: `$2b$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy` · Options: none

Output: modular crypt format with the prefix `$2b$`, with bcrypt as the top candidate.

[Try this example](devutils:example/bcrypt-hash)

## Limits and errors
The result is a ranked guess. Many digests of the same length look alike, so several candidates can appear. The tool does not test a plaintext against the hash. To check a guess, compute the digest in Hash Generator and compare. Empty input reports "Enter a hash value to identify."

## Related utilities
- [Hash Generator](devutils:open/hash-generator)
- [Magic Decoder](devutils:open/magic-decoder)
- [JWT Security Inspector](devutils:open/jwt-inspector)
