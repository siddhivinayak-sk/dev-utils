# Glob Tester

## What it does
Tests a glob pattern against a list of candidate paths, one per line, and marks each path as matched or not matched. It shows the regular expression that the glob translates to.

## When to use it
Use it to check an include or exclude pattern from a build file, `.gitignore`, or a file watcher before relying on it.

## How to use it
1. Type the Glob pattern, for example `**/*.kt`.
2. Choose the Path semantics that match your system.
3. Enter the candidate paths in the Input editor, one per line.
4. Results update as you type. Press Run if Auto-run is off.
5. Read the marks in the Output tab and the two lists in the Preview tab.

## Inputs
Candidate paths in the Input editor, one per line. Empty lines are ignored.

## Options
### Glob pattern
Values: a glob such as `**/*.txt`. Default: `**/*.txt`. Shown: always.

The pattern is required. A syntax error is reported with its position in the pattern.

### Path semantics
Values: Unix, Windows. Default: Unix. Shown: always.

Unix uses `/` as the separator and matches case-sensitively. Windows uses `\` as the separator and matches case-insensitively, and `/` in candidates is treated as `\`.

## Output
| Tab | Shows |
|---|---|
| Output | One line per candidate with a `[match]` or `[no match]` mark. The output is text. |
| Preview | Two lists: Matched and Not matched. |
| Details | Glob pattern, Glob dialect, Equivalent regular expression, Case sensitive, Candidate paths, Matched, and Not matched. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the marked list. Save Output writes it to a file. Use as Input moves the output into the Input editor. Glob Tester auto-runs 400 ms after each change. Send Output To passes the result to another utility such as Regex Tester, which can use the equivalent regular expression shown in Details. Save the pattern as a Preset to reuse it.

## Examples
### Select Kotlin sources
Input: five paths, `src/main/App.kt`, `src/test/AppTest.kt`, `README.md`, `build/output.txt`, `docs/guide.md` · Options: Glob pattern = `**/*.kt`, Path semantics = Unix

Output: the two `.kt` files are marked `[match]` and the others `[no match]`.

[Try this example](devutils:example/kotlin-sources)

## Limits and errors
An empty glob pattern is an error. A malformed pattern, such as an unclosed bracket or brace, is reported with its position. When the input has no candidate paths, a warning asks you to enter one path per line.

## Related utilities
- [Regex Tester](devutils:open/regex)
- [Cron Expression Builder](devutils:open/cron)
- [Text Compare](devutils:open/text-compare)
