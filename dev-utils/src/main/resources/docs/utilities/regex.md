# Regex Tester

## What it does
Tests a Java regular expression against text. It lists every match with its offsets, line and column, and capture groups, previews replacements, offers ready-made patterns, and can explain the pattern token by token.

## When to use it
Use it to build or debug a pattern before putting it in code, to check which parts of a text a pattern captures, or to preview a search-and-replace.

## How to use it
1. Paste the text to search into the Input editor.
2. Type the Pattern, or pick one from Pattern library.
3. Choose Mode: List matches, or Replace matches and type the Replacement.
4. Turn flags on or off as needed, and turn on Explain the pattern for a breakdown.
5. Results update as you type. Press Run if Auto-run is off.
6. Read the matches in the Output tab and the grouped view in the Preview tab.

## Inputs
The text to search, typed or pasted into the Input editor. The pattern itself is an option, not the input.

## Options
### Pattern
Values: a Java regular expression. Default: empty. Shown: when Pattern library is None (use my pattern).

The pattern is required. A syntax error is reported with its line and column in the pattern.

### Pattern library
Values: None (use my pattern), Email address, Hex color, Host name, Integer, IPv4 address, IPv6 address, ISO 8601 date, ISO 8601 date and time, MAC address, Number, Semantic version, URL, UUID. Default: None (use my pattern). Shown: always.

Uses a ready-made pattern instead of typing one. While a library pattern is selected, the Pattern option is hidden.

### Mode
Values: List matches, Replace matches. Default: List matches. Shown: always.

List matches writes each match and its groups. Replace matches writes the input with each match replaced.

### Replacement
Values: replacement text. Default: empty. Shown: when Mode is Replace matches.

Use `$1` or `${name}` to insert a group, and a backslash before a literal `$` or backslash. A reference to a group that does not exist is reported.

### Global (find every match)
Values: on, off. Default: on. Shown: always.

When off, only the first match is listed or replaced.

### Case-insensitive
Values: on, off. Default: off. Shown: always.

Matches letters regardless of case.

### Multiline (^ and $ match at line breaks)
Values: on, off. Default: off. Shown: always.

Makes `^` and `$` match at the start and end of every line.

### Dot-all (. matches line breaks)
Values: on, off. Default: off. Shown: always.

Makes `.` also match line breaks.

### Comments (ignore whitespace and # comments)
Values: on, off. Default: off. Shown: always.

Ignores whitespace in the pattern and treats `#` to the end of the line as a comment.

### Unicode-aware case folding
Values: on, off. Default: off. Shown: always.

Folds case with Unicode rules when Case-insensitive is on.

### Unicode character classes
Values: on, off. Default: off. Shown: always.

Makes `\w`, `\d`, `\s`, and POSIX classes follow Unicode definitions.

### Literal (match the pattern as plain text)
Values: on, off. Default: off. Shown: always.

Treats the pattern as plain text, so special characters have no meaning.

### Explain the pattern
Values: on, off. Default: off. Shown: always.

Adds a token-by-token explanation of the pattern to the output and the Preview tab.

## Output
| Tab | Shows |
|---|---|
| Output | In List matches mode, one line per match with its number, offsets, line and column, and text, with its groups indented below. In Replace matches mode, the input with the replacements applied. The output is text. |
| Preview | Matches grouped by match number with their capture groups, and the explanation when it is on. |
| Details | Mode, Pattern, Regex library, Flags, Global search, Capture groups, Named groups, Matches, Results truncated, Input length, Replacements (Replace mode), and Explanation steps (when explaining). |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result. Save Output writes it to a file. Use as Input moves the replaced text into the Input editor so you can test a second pattern on it. Regex Tester auto-runs 400 ms after each change. Send Output To passes the result to another utility, and a pipeline chains several steps. Save the pattern and flags as a Preset to reuse them.

## Examples
### Find email addresses
Input: `Contact: alice@example.com, bob@test.org` · Options: Mode = List matches, Pattern library = None (use my pattern), Pattern = `(\w+)@(\w+\.\w+)`, Global = on, Explain the pattern = on

Output: two matches, each with the user and the domain as capture groups, followed by the explanation.

[Try this example](devutils:example/match-emails)

### Collapse whitespace
Input: `too    many     spaces   here` · Options: Mode = Replace matches, Pattern = `\s+`, Replacement = a single space, Global = on

Output: `too many spaces here`

[Try this example](devutils:example/replace-whitespace)

### Use a library pattern
Input: `2024-03-15` · Options: Mode = List matches, Pattern library = ISO 8601 date, Global = off

Output: one match covering the whole date.

[Try this example](devutils:example/library-iso-date)

## Limits and errors
A missing or invalid pattern is reported next to the Pattern option. A match listing stops at 100,000 matches and shows a warning, and the Preview tab shows the first 1,000. A pattern that takes too long on the input is stopped. Replace mode warns when nothing matched.

## Related utilities
- [Glob Tester](devutils:open/glob)
- [Cron Expression Builder](devutils:open/cron)
- [Text Compare](devutils:open/text-compare)
