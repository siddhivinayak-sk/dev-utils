# Text Compare

## What it does
Compares a left text with a right text and shows the differences side by side or inline. Changed lines can be highlighted by word or by character, and you can ignore whitespace and case.

## When to use it
Use it to see what changed between two versions of a configuration, a query, a response, or a document.

## How to use it
1. Put the original text in the Left editor and the changed text in the Right editor. You can type, paste, or open a file into each.
2. Choose the View and what to Compare by.
3. Turn on Ignore whitespace or Ignore case if those differences do not matter.
4. Read the result in the Output tab. Auto-run is on by default for this utility, so the comparison updates while you type. Press Run if you turn it off.
5. Move between differences with Previous difference and Next difference (Shift+F7 and F7).

## Inputs
Two texts. The Left editor holds the original text and the Right editor holds the changed text. Both are required, and the comparison asks for the missing one if either is empty or absent. Both texts are read with the character set of the tab.

## Options
### View
Values: Side by side, Inline. Default: Side by side. Shown: always.

Side by side shows the left and right texts in two columns. Inline shows one list in which removed lines start with `-` and added lines start with `+`.

### Compare by
Values: Line, Word, Character. Default: Line. Shown: always.

The unit used to highlight changes inside a changed line. Line marks whole lines only. Word and Character mark the changed parts inside a line.

### Ignore whitespace
Values: on, off. Default: off. Shown: always.

Treats runs of whitespace as equal.

### Ignore case
Values: on, off. Default: off. Shown: always.

Treats uppercase and lowercase letters as equal.

## Output
| Tab | Shows |
|---|---|
| Output | The inline diff as text, with `-` before removed lines, `+` before added lines, and a space before unchanged lines. The output is text. |
| Preview | The difference viewer in the chosen View, with the counts of added, removed, and changed lines and the position of the current difference. |
| Details | Lines added, Lines removed, Lines changed, Differences, Identical, Lines on the left, Lines on the right, View, Change granularity, Whitespace ignored, and Case ignored. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the inline diff to the clipboard, and Save Output writes it to a file. Use the viewer to step through the differences. Send Output To passes the diff text to another utility. Save the options as a Preset to reuse them.

## Examples
### Compare two versions of a configuration
Input: Left = `name = dev-utils`, `version = 1.0`, `mode = debug`, `port = 8080`. Right = `name = dev-utils`, `version = 1.1`, `mode = release`, `port = 8080`, `logging = on` · Options: View = Side by side, Compare by = Word, Ignore whitespace = off, Ignore case = off

Output: the `version` and `mode` lines are changed and the `logging` line is added.

[Try this example](devutils:example/changed-config)

## Limits and errors
Both texts must be present. A text that is not valid in the chosen character set is reported. A very large comparison can time out. If it does, compare by line instead of by word or character, compare smaller texts, or increase the operation timeout in Settings. Cancel stops a comparison in progress.

## Related utilities
- [JSON Formatter and Validator](devutils:open/json-format)
- [Regex Tester](devutils:open/regex)
- [Lorem Ipsum Generator](devutils:open/lorem)
