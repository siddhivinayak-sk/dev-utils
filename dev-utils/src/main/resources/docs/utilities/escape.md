# Escape and Unescape

## What it does
Escapes text so it can sit inside a string or field of a chosen language or format, and unescapes escape sequences back into characters. The contexts are Java, Kotlin, JSON, CSV field, XML, HTML, SQL string literal, Shell (POSIX), Regular expression, and Unicode (`\uXXXX`).

## When to use it
Use it to paste text with quotes, backslashes, or line breaks into source code or a config file, to quote a CSV field, to escape a value for a shell command or a regular expression, or to read a string full of `\n` and `\u00e9` sequences.

## How to use it
1. Choose the Context that matches where the text will go, or came from.
2. Choose the Direction: Escape to add escape sequences, Unescape to remove them.
3. Paste the input into the Input editor.
4. For CSV field, set the CSV delimiter and CSV quote character. For Unicode, decide whether to escape only non-ASCII characters.
5. Press Run, or turn on Auto-run to convert while you type, and read the result in the Output tab.

## Inputs
Text typed or pasted into the Input editor. When unescaping, the text is a string body written with the escape rules of the chosen Context, without the surrounding quotes.

## Options
### Context
Values: Java, Kotlin, JSON, CSV field, XML, HTML, SQL string literal, Shell (POSIX), Regular expression, Unicode (\uXXXX). Default: Java. Shown: always.

The language or format whose escaping rules are applied.

### Direction
Values: Escape, Unescape. Default: Escape. Shown: always.

Escape makes text safe to embed in the chosen context. Unescape turns escape sequences back into characters.

### CSV delimiter
Values: one character, or `\t` for a tab. Default: `,`. Shown: when Context is CSV field.

The character that separates CSV fields. A value that contains it is quoted. A line break is not allowed.

### CSV quote character
Values: one character. Default: `"`. Shown: when Context is CSV field.

The character that encloses a quoted CSV field. Quote characters inside the field are doubled. It must differ from the CSV delimiter.

### Unicode: escape only non-ASCII characters
Values: on, off. Default: on. Shown: when Context is Unicode (\uXXXX) and Direction is Escape.

When on, only non-ASCII characters and backslashes become `\uXXXX` escapes. When off, every character does.
Each escape represents one UTF-16 code unit; supplementary characters use a pair of escapes.

## Output
| Tab | Shows |
|---|---|
| Output | The escaped or unescaped text. The output is text. |
| Preview | Nothing for this utility. |
| Details | Context, Direction, the input length, and the output length in characters. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input moves the output into the Input editor and switches Direction between Escape and Unescape, so you can check a round trip. Send Output To passes the output to another utility such as HTML Entity Encoder/Decoder or URL Encoder and Decoder, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Escape for JSON
Input: a two-line text, `He said "hello"` then `C:\temp\file.txt` · Options: Context = JSON, Direction = Escape

Output: `He said \"hello\"\nC:\\temp\\file.txt`

[Try this example](devutils:example/escape-json)

### Unescape a Java string
Input: `Hello\tWorld\nCaf\u00e9` · Options: Context = Java, Direction = Unescape

Output: `Hello`, a tab, `World`, a line break, and `Café`.

[Try this example](devutils:example/unescape-java)

### Text to Unicode escapes
Convert text containing a supplementary character into Unicode escapes.

[Try this example](devutils:example/escape-unicode)

### Unicode escapes to text
Convert Unicode escapes, including a surrogate pair, back into text.

[Try this example](devutils:example/unescape-unicode)

## Limits and errors
Unescape reports an incomplete or unknown escape sequence, a missing hexadecimal digit, an undefined entity, an unclosed quote, or an invalid CSV quote with its line and column. Select the Context that matches the input and correct or remove the sequence. CSV delimiter and CSV quote character must each be one character and must differ. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [HTML Entity Encoder/Decoder](devutils:open/html-entity)
- [URL Encoder and Decoder](devutils:open/url)
- [Regex Tester](devutils:open/regex)
