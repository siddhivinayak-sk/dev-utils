# Text Suite
## What it does
Runs one editor-style text action on your text: change case, rearrange lines, clean up whitespace, sort, convert and encode, find and replace, extract lines and values, comment and indent, and count. The actions are grouped in a searchable menu. An action works on the selected part of the Input, or on the whole Input when nothing is selected, and the result appears in the output so that you can run the next action on it.
## When to use it
Use it for the small edits you would otherwise do in Notepad++, Visual Studio Code or Sublime Text: sort and de-duplicate a list, join lines with a separator, turn text into `snake_case`, number lines, extract all e-mail addresses, or convert a file to LF line endings. Use it when you do not want to open an editor for it.

To detect duplicate lines, use Count Occurrences per Line or Keep Only Duplicate Lines; the latter includes each repeated occurrence. To delimit text, use Split Lines at Delimiter, Join Lines with Separator, Prefix Lines, Suffix Lines or Extract Between Delimiters. These operate on text, not on duplicate files.
## How to use it
1. Type or paste the text into the Input editor. Select a part of it to limit the action to the selection. The Scope line above the actions shows Selection or Whole text before you run.
2. Find the action in the action menu. Type in the filter (Ctrl+K moves the focus there) to search the name, id, description and keywords. Exact name matches come first, then names that start with the text, then keyword matches. The top of the menu lists your favourite and recently used actions.
3. Set the parameters of the action, if it has any. Only the parameters of the chosen action are shown.
4. Press Run. The output shows the result and a summary such as how many lines and characters changed.
5. Press Replace input with output to continue with another action on the result. Press Undo to bring the previous input back.

Use All case formats to convert the whole input into separate output tabs. Select a tab before replacing the input with that format.
### The action menu
The menu groups the actions as Case, Lines, Blank and Whitespace, Sort and Order, Encode and Convert, Search and Replace, Selection and Extraction, Comment and Indent, and Statistics. Each entry shows its name, a one-line description, and its keyboard shortcut if it has one. Use Add to favorites and Remove from favorites to pin an action. Favourites and recent actions are stored by action id and come back the next time you start Dev Utils. The menu can be used with the keyboard alone. If two actions have the same shortcut, neither shortcut is bound and the conflict is listed.
### Scope, line endings and undo
The line ending of the Input (LF, CRLF or CR) is kept in the output, except for the actions that convert line endings. Every action counts as one undo step. Preview diff before apply shows the difference between the input and the result in the Text Compare view, and the result is applied only after you confirm.
### Actions that delete
When nothing is selected, an action that deletes, removes or merges content asks you to confirm that it runs on the whole text. These are the blank and whitespace operations, removing or deleting lines, removing duplicates, joining lines and the delete-by-pattern actions. The confirmation can be turned off with Confirm whole-text deletions.
### Actions by group
Each entry is the name of the action. The id used by the Action option and by the MCP tool is in parentheses.
**Case.** UPPERCASE (`case.upper`, Ctrl+Shift+U), lowercase (`case.lower`, Ctrl+U), Title Case (`case.title`), Sentence case (`case.sentence`), Proper Case (`case.proper`), Invert Case (`case.invert`), Swap Case (`case.swap`), Random Case (`case.random`, optional Seed), camelCase (`case.camel`), PascalCase (`case.pascal`), snake_case (`case.snake`), SCREAMING_SNAKE_CASE (`case.screamingsnake`), kebab-case (`case.kebab`), Train-Case (`case.train`), dot.case (`case.dot`), path/case (`case.path`), CONSTANT_CASE (`case.constant`), Capitalize first letter of each line (`case.firstletterperline`).

Slugify (`case.slugify`) normalizes each line using NFKC, lowercases it, retains Unicode letters, marks and numbers, and replaces other runs with hyphens. It does not transliterate to ASCII or percent-encode URLs. Like other content-removing actions, it asks for confirmation when applied to the whole input.
**Lines.** Duplicate Line (`lines.duplicate`), Delete Line (`lines.delete`), Delete Line Before Current (`lines.delete.before`), Delete Line After Current (`lines.delete.after`), Join Lines (`lines.join`), Join Lines with Separator (`lines.join.separator`), Split Lines at Delimiter (`lines.split.delimiter`), Split Lines at Column (`lines.split.column`), Move Line Up (`lines.move.up`), Move Line Down (`lines.move.down`), Transpose Lines (`lines.transpose`), Reverse Lines (`lines.reverse`), Reverse Characters per Line (`lines.reverse.chars`), Insert Line Above (`lines.insert.above`), Insert Line Below (`lines.insert.below`), Number Lines (`lines.number`, Start, Step, Padding, Separator), Remove Line Numbers (`lines.number.remove`), Prefix Lines (`lines.prefix`), Suffix Lines (`lines.suffix`), Wrap Lines (`lines.wrap`), Unwrap Paragraphs (`lines.unwrap`), Shuffle Lines (`lines.shuffle`), Align Columns (`lines.align.columns`), Pad Lines (`lines.pad`), Truncate Lines (`lines.truncate`). Actions that work on a line without a selection use the Current line parameter.
**Blank and Whitespace.** Trim Leading Whitespace (`blank.trim.leading`), Trim Trailing Whitespace (`blank.trim.trailing`), Trim Both (`blank.trim.both`), Collapse Multiple Spaces (`blank.collapse.spaces`), Remove Empty Lines (`blank.remove.empty`), Remove Blank Lines (`blank.remove.blank`), Collapse Consecutive Empty Lines (`blank.collapse.empty`), Trim and Remove Empty Lines (`blank.trim.removeempty`), Tabs to Spaces (`blank.tabs.to.spaces`), Spaces to Tabs (`blank.spaces.to.tabs`, leading or all), Remove All Whitespace (`blank.remove.whitespace`), Add Final Newline (`blank.final.newline.add`), Remove Final Newline (`blank.final.newline.remove`).
**Sort and Order.** Sort Lines Ascending (`lines.sort.asc`), Descending (`lines.sort.desc`), Case-insensitive (`lines.sort.ci`), Numerically (`lines.sort.numeric`), by Length (`lines.sort.length`, `lines.sort.length.asc`, `lines.sort.length.desc`), by Column or Field (`lines.sort.column`), Natural Sort (`lines.sort.natural`), Sort IPs (`lines.sort.ip`), Sort by Reverse (`lines.sort.reverse`), Sort Lines as Integers (`lines.sort.integer`), as Decimals (`lines.sort.decimal`, dot or comma), Sort Randomly (`lines.sort.random`), Unique Lines (`lines.unique`, keeps the first), Remove Duplicate Lines (`lines.duplicates.remove`, removes all copies), Keep Only Duplicate Lines (`lines.duplicates.keep`), Remove Duplicate Consecutive Lines (`lines.duplicates.consecutive`), Count Occurrences per Line (`lines.count`), Permute Lines (`lines.permute`, rotate, reverse or shuffle).

Pick Random Lines (`lines.sample`) selects 1 to 10,000 line occurrences without replacement and rejects counts greater than the available lines. Blank lines and repeated text count as separate occurrences. Set an optional seed for repeatable results. This is not cryptographically secure; use Random Bytes and Keys for security-sensitive randomness. Like other content-removing actions, this asks for confirmation on the whole input.
**Encode and Convert.** Text to HTML (`convert.text.html`), HTML to Text (`convert.html.text`), Text to Hex (`convert.text.hex`), Hex to Text (`convert.hex.text`), Text to Binary (`convert.text.binary`), Binary to Text (`convert.binary.text`), Text to Decimal Code Points (`convert.text.codepoints`), Text to Unicode Escapes (`convert.text.unicode`), Unicode Escapes to Text (`convert.unicode.text`), Text to ASCII (`convert.text.ascii`), Text to Base64 (`convert.text.base64`), Base64 to Text (`convert.base64.text`), URL Encode (`convert.url.encode`), URL Decode (`convert.url.decode`), Text to Morse (`convert.text.morse`), Morse to Text (`convert.morse.text`), Escape and Unescape for JSON, Java, CSV, regular expressions and XML (`escape.json`, `unescape.json`, `escape.java`, `unescape.java`, `escape.csv`, `unescape.csv`, `escape.regex`, `unescape.regex`, `escape.xml`, `unescape.xml`), and Convert Line Endings to LF, CRLF or CR (`lineending.lf`, `lineending.crlf`, `lineending.cr`). The hex, binary, code point, Base64 and URL actions take a Charset parameter that defaults to UTF-8.

Obfuscate Text (`convert.text.obfuscate`) replaces Unicode characters with one visible mask character. Set the number of characters to leave visible at the start and end of the selected text and choose whether to preserve whitespace; line boundaries are always preserved. The counts apply to Unicode code points, not displayed grapheme clusters. This is not encryption or guaranteed anonymization: length, whitespace and explicitly visible text can reveal information. The original remains in the input and history and may be saved in the session; do not use this as a secure redaction tool.
**Comment and Indent.** Toggle Line Comment (`comment.toggle`), Block Comment (`comment.block`), Remove Comment (`comment.remove`) with the syntax c, hash, sql, html, python, lua or batch, and Indent (`indent.add`), Outdent (`indent.remove`) and Auto-indent (`indent.auto`) with spaces or tabs.
**Search and Replace.** Find (`search.find`), Find Next (`search.find.next`), Find Previous (`search.find.previous`), Find All (`search.find.all`), Count Matches (`search.count`), Find in Selection (`search.find.selection`), Replace (`search.replace`), Replace All (`search.replace.all`), Go to Line (`search.goto.line`), Remove Marked Lines (`marks.remove.marked`), Remove Unmarked Lines (`marks.remove.unmarked`) and Copy Marked Lines (`marks.copy.marked`). The search modes are normal, extended (`\n`, `\r`, `\t`, `\0`, `\xNN`) and regex, with Match case, Whole word, Dot matches newline and Wrap around. In regex mode, the replacement can use capture groups and the case modifiers `\U`, `\L` and `\E`. Find All and Count Matches list every match with line, column and the matching line. The marked lines are given as a list such as `1,3,5-7`.
**Selection and Extraction.** Copy Matching Lines (`extract.lines.copy.matching`), Copy Non-matching Lines (`extract.lines.copy.nonmatching`), Delete Matching Lines (`extract.lines.delete.matching`), Delete Non-matching Lines (`extract.lines.delete.nonmatching`), Extract Matches (`extract.matches`), Extract Column (`extract.column`), Extract Between Delimiters (`extract.between`), Extract Emails (`extract.emails`), Extract URLs (`extract.urls`), Extract Numbers (`extract.numbers`), Extract Words (`extract.words`), Invert Selection of Lines (`select.invert.lines`) and Column Insert (`select.column.insert`, numbers, text or date sequences).
**Statistics.** All Statistics (`stats.all`) computes the statistics together. Individual actions include Character Count (`stats.characters`), Word Count (`stats.words`), Line Count (`stats.lines`), Byte Count (`stats.bytes`, per charset), Average Line Length (`stats.line.average`), Longest Line (`stats.line.longest`) and Word Frequency (`stats.word.frequency`).
### Editor action inventory
This table lists the Edit and Search menu actions of Notepad++, Visual Studio Code and Sublime Text. An action is Provided, Provided under another name, or Excluded because it depends on something an editor has and this utility has not: tabs, split views, cursors and multiple selections, bookmarks and highlighting, language services, or the file system.
| Editor | Action | Status | Text Suite action or reason |
|---|---|---|---|
| Notepad++ | Undo, Redo, Cut, Copy, Paste, Delete, Select All | Excluded | Editing commands of the Input editor itself. The Text Suite has its own Undo for Replace input with output. |
| Notepad++ | Begin/End Select, Select and Find Next, Find (Volatile) | Excluded | Depend on the caret and on selection state. |
| Notepad++ | Insert Date Time, Copy Current Path, Copy Filename | Excluded | Depend on the clock of the editor or on the open file. Column Insert can write a date sequence. |
| Notepad++ | Duplicate Current Line | Provided | Duplicate Line |
| Notepad++ | Delete Current Line | Provided | Delete Line |
| Notepad++ | Split Lines, Join Lines | Provided | Split Lines at Delimiter, Split Lines at Column, Join Lines |
| Notepad++ | Move Up Current Line, Move Down Current Line | Provided | Move Line Up, Move Line Down |
| Notepad++ | Insert Blank Line Above/Below Current | Provided | Insert Line Above, Insert Line Below |
| Notepad++ | Reverse Line Order | Provided | Reverse Lines |
| Notepad++ | Randomize Line Order | Provided under another name | Shuffle Lines, Sort Randomly |
| Notepad++ | Remove Duplicate Lines | Provided | Unique Lines, Remove Duplicate Lines |
| Notepad++ | Remove Consecutive Duplicate Lines | Provided | Remove Duplicate Consecutive Lines |
| Notepad++ | Remove Empty Lines, Remove Empty Lines (Containing Blank Characters) | Provided | Remove Empty Lines, Remove Blank Lines |
| Notepad++ | Sort Lines Lexicographically, Integer, Decimal (dot or comma), ascending and descending | Provided | The Sort and Order group |
| Notepad++ | UPPERCASE, lowercase, Proper Case, Sentence case, Invert Case, Random Case | Provided | The Case group. The "blend" variants are covered by Proper Case and Sentence case. |
| Notepad++ | Trim Trailing Space, Trim Leading Space, Trim Leading and Trailing Space | Provided | Trim Trailing Whitespace, Trim Leading Whitespace, Trim Both |
| Notepad++ | EOL to Space | Provided under another name | Join Lines with Separator |
| Notepad++ | Trim Trailing Space and Remove Unnecessary Blank and EOL | Provided under another name | Trim and Remove Empty Lines |
| Notepad++ | TAB to Space, Space to TAB (all, leading) | Provided | Tabs to Spaces, Spaces to Tabs |
| Notepad++ | Paste Special, Copy Binary Content | Excluded | Depend on the system clipboard. |
| Notepad++ | Column Mode, Column Editor | Provided under another name | Column Insert for numbers, text and date sequences. The interactive column selection is excluded. |
| Notepad++ | Single Line Comment, Block Comment, Block Uncomment | Provided | Toggle Line Comment, Block Comment, Remove Comment |
| Notepad++ | Auto-Completion, Function Completion | Excluded | Language services. |
| Notepad++ | EOL Conversion (Windows, Unix, Old Mac) | Provided | Convert Line Endings to LF, CRLF, CR |
| Notepad++ | Read-Only, Set Read-Only | Excluded | Depend on the file. |
| Notepad++ | Find, Find Next, Find Previous, Replace | Provided | Find, Find Next, Find Previous, Replace, Replace All |
| Notepad++ | Find in Files, Find in Projects | Excluded | Depend on the file system. |
| Notepad++ | Incremental Search | Excluded | Interactive editor search. Find All and Count Matches list all matches. |
| Notepad++ | Search Modes Normal, Extended, Regular Expression | Provided | The Search mode parameter |
| Notepad++ | Go To (line) | Provided | Go to Line |
| Notepad++ | Go to Matching Brace, Select All Between Matching Braces | Excluded | Depend on the caret position. |
| Notepad++ | Mark All, Style All Occurrences | Excluded | Depend on editor highlighting. Find All lists the matches. |
| Notepad++ | Mark (Bookmark) lines, Next/Previous Bookmark | Excluded | Depend on editor bookmarks. Copy Matching Lines extracts the lines instead. |
| Notepad++ | Cut, Copy, Remove Bookmarked Lines, Remove Unmarked Lines | Provided under another name | Copy Marked Lines, Remove Marked Lines, Remove Unmarked Lines with a list of line numbers |
| Notepad++ | Inverse Bookmark | Provided under another name | Invert Selection of Lines |
| Notepad++ | Delete Matching Lines (Mark dialog) | Provided | Delete Matching Lines, Delete Non-matching Lines |
| Visual Studio Code | Find, Replace, Replace All | Provided | Find, Replace, Replace All |
| Visual Studio Code | Find in Files, Replace in Files | Excluded | Depend on the file system. |
| Visual Studio Code | Toggle Line Comment, Toggle Block Comment | Provided | Toggle Line Comment, Block Comment |
| Visual Studio Code | Emmet: Expand Abbreviation | Excluded | Language service. |
| Visual Studio Code | Copy Line Up/Down | Provided under another name | Duplicate Line |
| Visual Studio Code | Move Line Up/Down | Provided | Move Line Up, Move Line Down |
| Visual Studio Code | Add Cursor, Select All Occurrences, Expand and Shrink Selection | Excluded | Depend on multiple cursors and the editor selection. |
| Visual Studio Code | Trim Trailing Whitespace | Provided | Trim Trailing Whitespace |
| Visual Studio Code | Sort Lines Ascending, Descending | Provided | Sort Lines Ascending, Sort Lines Descending |
| Visual Studio Code | Transform to Uppercase, Lowercase, Title Case, Snake Case, Camel Case, Pascal Case, Kebab Case | Provided | The Case group |
| Visual Studio Code | Join Lines, Delete Line, Insert Line Above/Below | Provided | Join Lines, Delete Line, Insert Line Above, Insert Line Below |
| Visual Studio Code | Indent Line, Outdent Line | Provided | Indent, Outdent |
| Visual Studio Code | Format Document, Format Selection | Excluded | Language services. Use JSON, XML, YAML or SQL formatter utilities. |
| Visual Studio Code | Change End of Line Sequence | Provided | Convert Line Endings to LF, CRLF, CR |
| Visual Studio Code | Change File Encoding | Excluded | Depends on the file. The conversion actions take a Charset parameter. |
| Visual Studio Code | Go to Line, Go to Bracket | Provided and Excluded | Go to Line is provided. Go to Bracket depends on the caret. |
| Sublime Text | Indent, Unindent, Reindent | Provided | Indent, Outdent, Auto-indent |
| Sublime Text | Swap Line Up, Swap Line Down | Provided under another name | Move Line Up, Move Line Down |
| Sublime Text | Delete Line, Join Lines, Duplicate Line | Provided | Delete Line, Join Lines, Duplicate Line |
| Sublime Text | Wrap Paragraph at Ruler | Provided under another name | Wrap Lines |
| Sublime Text | Sort Lines, Sort Lines (Case Sensitive) | Provided | Sort Lines Ascending, Sort Lines Case-insensitive |
| Sublime Text | Permute Lines: Reverse, Unique, Shuffle | Provided | Permute Lines, Reverse Lines, Unique Lines, Shuffle Lines |
| Sublime Text | Convert Case: Title Case, Upper Case, Lower Case, Swap Case | Provided | Title Case, UPPERCASE, lowercase, Swap Case |
| Sublime Text | Comment | Provided | Toggle Line Comment, Block Comment |
| Sublime Text | Convert Indentation to Spaces or Tabs | Provided | Tabs to Spaces, Spaces to Tabs |
| Sublime Text | Transpose | Provided under another name | Transpose Lines |
| Sublime Text | Delete to End of Word or Line, Delete Word | Excluded | Depend on the caret. |
| Sublime Text | Quick Add Next, Split into Lines, Add Previous or Next Line | Excluded | Depend on multiple selections. |
| Sublime Text | Find, Quick Find, Replace, Incremental Find | Provided and Excluded | Find and Replace are provided. Incremental and Quick Find are interactive editor features. |
| Sublime Text | Find in Files | Excluded | Depends on the file system. |
| Sublime Text | Goto Anything, Goto Symbol | Excluded | Depend on the project and on language services. |
| Sublime Text | Text Pastry, Insert Nums | Provided under another name | Column Insert and Number Lines |
## Inputs
The text to change. The Input editor can load a file, and the text is read and written as UTF-8 unless you choose another charset.
## Options
### Action
Values: the id of one action, such as `case.upper`. Default: `case.upper`. Shown: always.
The action to run. The ids are listed in Actions by group, and the action menu sets this option for you.
### Action parameters (key=value, one per line)
Values: lines of the form `key=value`. Default: empty. Shown: always.
The parameters of the chosen action, for example `delimiter=,` for Split Lines at Delimiter or `pattern=error` and `mode=regex` for Find. Keys that are not given use the default of the action. A line without `=` is refused. An invalid value is refused and the first problem is named.
### Selection start offset
Values: a whole number of 0 or more. Default: empty, which means no selection. Shown: always.
The offset in characters where the selected part of the Input starts.
### Selection end offset
Values: a whole number of 0 or more. Default: empty. Shown: always.
The offset where the selected part ends. The action works on the selection only when the end is greater than the start. Otherwise it works on the whole Input.
### Confirm input larger than 5 MB
Values: on or off. Default: off. Shown: always.
An Input above 5 MB is refused unless this is on.
### Confirm whole-text scope for delete actions
Values: on or off. Default: off. Shown: always.
Needed when an action that deletes, removes or merges content runs without a selection. In the Text Suite panel you answer a prompt instead.
## Output
| Tab | Shows |
|---|---|
| Output | The text after the action. For search and statistics actions, the list of matches or the numbers. |
| Preview | The result as formatted text where it allows. |
| Details | The action id, the scope (selection or whole text), the number of changed lines and characters, and the line ending that was kept. |
| History | The earlier runs of this tab, each restorable. |
## Using the output
Replace input with output puts the result into the Input editor so that you can chain actions. Undo restores the previous input. Copy Output copies the result and Save Output writes it to a file. Use as Input moves the output into the Input editor. Send Output To passes the result to another utility.
## Examples
### Convert text to upper case
Input: `hello world` · Options: Action = `case.upper`
Output: `HELLO WORLD`, with 1 changed line in Details.
[Try this example](devutils:example/uppercase)
## Limits and errors
An Input above 5 MB needs a confirmation. Find All, mark and extraction actions on large input run in the background, show progress, and can be cancelled. A regular expression that is not valid is reported with its message and position, and nothing is replaced. A regular expression that runs longer than 5 seconds is stopped and reported as a timeout. A decoding action that receives invalid input, for example hex text with an odd length, reports the position of the first bad character and leaves the output unchanged. The actions are functions of the text, the selection and their parameters only. Their ids do not change in later releases. The MCP server offers the Text Suite as two tools, `text_transform` and `text_list_actions`, and not one tool per action. In the MCP tool selector each action group has its own checkbox, and a cleared group is rejected and left out of the action list.
## Related utilities
- [Text Compare](devutils:open/text-compare)
- [Regex Tester](devutils:open/regex)
- [Escape and Unescape](devutils:open/escape)
