# IOC Extractor

## What it does
Pulls indicators of compromise out of free text: URLs, domains, IPv4 and IPv6 addresses, email addresses, and MD5, SHA-1, SHA-256, and SHA-512 hashes. It also finds defanged indicators such as `hxxps://evil[.]com` and groups the results by type with duplicates removed.

This is a security tool. See the authorized-use notice below.

## When to use it
Use it on incident notes, threat reports, emails, or logs when you need a clean list of indicators to share, block, or search for.

## How to use it
1. Paste text into the Input editor, or open a file with Open... above the input.
2. Choose the Export format.
3. Turn on Keep defanged form if you want indicators written the way they appeared in defanged text.
4. Press Run. Auto-run is off for this utility.
5. Read the grouped list in the Output or Preview tab.

Authorized-use notice: because this is a security tool, a banner at the top of the tab reads "Use this tool only on systems and data you are authorized to test." It asks you to work only on data you have permission to analyze. Dismiss hides the banner for this tool. The choice is remembered in later sessions.

## Inputs
Text typed or pasted into the Input editor, or the text of a file opened with Open... above the input.

## Options
### Export format
Values: Plain text, CSV. Default: Plain text. Shown: always.

Plain text writes one block per indicator type with a count and one indicator per line. CSV writes a `type,indicator` header followed by one row per indicator.

### Keep defanged form
Values: on, off. Default: off. Shown: always.

Off writes every indicator in its normal, refanged form. On writes indicators that were defanged in the input exactly as they appeared there.

## Output
| Tab | Shows |
|---|---|
| Output | The extracted indicators in the chosen export format. The output is text. |
| Preview | One group per type (URLs, Domains, IPv4 addresses, IPv6 addresses, Email addresses, and the hash types) with a count. Defanged indicators show both forms. |
| Details | The total number of indicators, how many were defanged, the export format, Keep defanged form, and a count for each type. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the list. Save Output writes it to a file, which suits the CSV format. Use as Input moves the list into the Input editor. Send Output To passes it to another tool such as Defang and Refang to make it safe to share, and a pipeline chains several steps. Save the options as a Preset to reuse them.

## Examples
### Extract indicators from incident notes
Input: a few lines of notes that mention `hxxps://malicious[.]example[.]com/payload`, two IPv4 addresses, an email address, an MD5 hash, a URL, and a CVE number. Options: Export format = Plain text, Keep defanged form = off

Output: grouped lists of URLs, Domains, IPv4 addresses, Email addresses, and MD5 hashes. The CVE number is not an indicator and is ignored.

[Try this example](devutils:example/incident-notes)

## Limits and errors
Domains are accepted only for known top-level domains, and file-like names such as `run.py` are skipped unless they are defanged. Hashes are recognized by length only, so any 32, 40, 64, or 128 character hexadecimal string is counted. When nothing is found the tool warns that no indicators were found. Very large inputs are scanned with a time guard, and a scan that takes too long is stopped with a message.

## Related utilities
- [Defang and Refang](devutils:open/defang)
- [Hash Identifier](devutils:open/hash-identifier)
- [Regex Tester](devutils:open/regex)
