# Defang and Refang

## What it does
Rewrites URLs, domains, IPv4 and IPv6 addresses, and email addresses into a non-clickable form for safe sharing, for example `hxxps[://]example[.]com`. The reverse direction restores defanged indicators to their original form. Other text is left unchanged.

This is a security tool. See the authorized-use notice below.

## When to use it
Use it before pasting indicators into a ticket, chat, or report so nobody clicks them by accident. Use the reverse direction to turn a shared list back into usable indicators.

## How to use it
1. Paste the text into the Input editor.
2. Choose the Direction: Defang to make indicators safe, Refang to restore them.
3. Press Run. Auto-run is on by default, so the result updates as you type.
4. Read the result in the Output tab. To undo it, press Use as Input. The Direction switches to the opposite value automatically.

Authorized-use notice: because this is a security tool, a banner at the top of the tab reads "Use this tool only on systems and data you are authorized to test." It asks you to work only on data you have permission to handle. Dismiss hides the banner for this tool. The choice is remembered in later sessions.

## Inputs
Text typed or pasted into the Input editor. Any text is accepted, and only the indicators in it are changed.

## Options
### Direction
Values: Defang, Refang. Default: Defang. Shown: always.

Defang rewrites indicators into the safe form. Refang restores them. Use as Input swaps the value, so the next run reverses the last one.

## Output
| Tab | Shows |
|---|---|
| Output | The input text with indicators rewritten. The output is text. |
| Preview | A table with the count of changed indicators per type: URLs, Email addresses, IPv4 addresses, IPv6 addresses, Domains, and, when refanging, Other defanged text. |
| Details | The direction, Indicators found, Indicators changed, and a changed count for each type. |
| History | The earlier runs of this tab, each restorable. |

A warning appears when nothing changed: no indicators found, all already defanged, or no defanged indicators found when refanging.

## Using the output
Copy Output copies the text. Save Output writes it to a file. Use as Input moves the output into the Input editor and swaps the Direction, so you can round-trip the text. Send Output To passes it to another tool such as IOC Extractor, and a pipeline chains several steps. Save the Direction as a Preset.

## Examples
### Defang a URL, email, and IP address
Input: `Visit https://malicious.example.com/login and mail attacker@bad.example.org from 203.0.113.42` · Options: Direction = Defang

Output: the same sentence with the URL, email address, and IP address in defanged form, such as `hxxps[://]malicious[.]example[.]com/login`.

[Try this example](devutils:example/defang-indicators)

### Restore defanged indicators
Input: `hxxps://malicious[.]example[.]com/login attacker[@]bad[.]example[.]org 203[.]0[.]113[.]42` · Options: Direction = Refang

Output: the same text with the original URL, email address, and IP address.

[Try this example](devutils:example/refang-indicators)

## Limits and errors
Only the forms the tool knows are restored, such as `hxxp`, `[.]`, `[@]`, and `[://]`. Text with no indicators is returned unchanged with a warning. An invalid Direction value is rejected with the allowed values.

## Related utilities
- [IOC Extractor](devutils:open/ioc-extractor)
- [Magic Decoder](devutils:open/magic-decoder)
- [URL Encoder and Decoder](devutils:open/url)
