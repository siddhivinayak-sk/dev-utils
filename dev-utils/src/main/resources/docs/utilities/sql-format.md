# SQL Formatter

## What it does
Formats SQL for ANSI SQL, MySQL, PostgreSQL, Transact-SQL, and Oracle PL/SQL with a chosen keyword case and indent. The order of the statements does not change.

## When to use it
Use it to read a long query copied from a log or an ORM, to make queries uniform before a review, or to change the case of keywords across a script.

## How to use it
1. Paste the SQL into the Input editor.
2. Choose the Dialect that matches the database.
3. Choose the Keyword case and the indent.
4. Press Run, or turn on Auto-run to format while you type.
5. Read the result in the Output tab.

## Inputs
One or more SQL statements typed or pasted into the Input editor. Statements are separated by semicolons.

## Options
### Dialect
Values: Standard SQL (ANSI), MySQL, PostgreSQL, Transact-SQL (SQL Server), PL/SQL (Oracle). Default: Standard SQL (ANSI). Shown: always.

The SQL dialect whose quoting, comments, and keywords the formatter recognizes.

### Keyword case
Values: Uppercase, Lowercase, Keep as written. Default: Uppercase. Shown: always.

The letter case applied to SQL keywords such as `SELECT` and `FROM`.

### Indent with
Values: Spaces, Tabs. Default: Spaces. Shown: always.

Indents clauses with spaces or with tab characters.

### Indent width
Values: a whole number from 0 to 16. Default: 2. Shown: when Indent with is Spaces.

The number of spaces for each indentation level.

## Output
| Tab | Shows |
|---|---|
| Output | The formatted SQL, shown with SQL highlighting. The output is text. |
| Preview | Nothing for this utility. |
| Details | Dialect, Keyword case, Indent with, Indent width, the number of statements, the input length, and the output length in characters. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the result to the clipboard. Save Output writes it to a file. Use as Input is not available for this utility. Send Output To passes the output to another utility such as Text Compare or Escape and Unescape, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Format a SELECT statement
Input: `select u.id,u.name,count(o.id) as orders from users u left join orders o on o.user_id=u.id where u.active=1 group by u.id,u.name order by orders desc` · Options: Dialect = Standard SQL (ANSI), Keyword case = Uppercase, Indent with = Spaces, Indent width = 2

Output: the statement with the keywords in uppercase and each clause (`SELECT`, `FROM`, `LEFT JOIN`, `WHERE`, `GROUP BY`, `ORDER BY`) on its own line.

[Try this example](devutils:example/format-select)

## Limits and errors
An unclosed quote, identifier, block comment, or parenthesis is reported with its line and column. Select the dialect that matches the input if quoting or comments look wrong. Inputs above the size limit of the tab are rejected with a message that names the limit.

## Related utilities
- [Escape and Unescape](devutils:open/escape)
- [Text Compare](devutils:open/text-compare)
- [JSON Formatter and Validator](devutils:open/json-format)
