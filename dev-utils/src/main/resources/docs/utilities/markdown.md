# Markdown Preview

## What it does
Renders GitHub-Flavored Markdown (tables, task lists, strikethrough, autolinks) as HTML. It can also export a self-contained HTML page that draws Mermaid diagrams in a browser.

## When to use it
Use it to check how a README or note will look, to produce a standalone HTML page from Markdown, or to check Mermaid diagram blocks.

## How to use it
1. Paste or type Markdown into the Input editor, or open a `.md` file with Open... above the input.
2. Choose Output: Preview or Export HTML.
3. The preview updates as you type. Press Run if Auto-run is off.
4. Read the rendered page in the Preview tab. In Export HTML, copy or save the HTML from the Output tab.

## Inputs
Markdown text from the Input editor or a file. Raw HTML in the input is escaped, and `javascript:`, `vbscript:`, and non-image `data:` links are removed.

## Options
### Output
Values: Preview, Export HTML. Default: Preview. Shown: always.

Preview produces HTML for the preview pane. Export HTML produces a full page with a title taken from the first heading, and embeds the Mermaid script when the document has valid Mermaid blocks.

## Output
| Tab | Shows |
|---|---|
| Output | The HTML text. In Preview it is the preview page; in Export HTML it is the complete page. The output is text, and you can save it as an `.html` file. |
| Preview | The rendered document. |
| Details | Mode, Mermaid diagrams, Malformed Mermaid diagrams, Mermaid script embedded (Export HTML only), and Output length (characters). |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the HTML. Save Output writes it to a file, which is the usual way to use Export HTML. Use as Input moves the HTML into the Input editor. Markdown Preview auto-runs 400 ms after each change. Send Output To passes the HTML to another utility, and a pipeline chains several steps. Save the mode as a Preset to reuse it.

## Examples
### Preview release notes
Input: a heading, a bullet list, and a small table · Options: Output = Preview

Output: an HTML page with a heading, list, and table; the Preview tab shows it rendered.

[Try this example](devutils:example/preview-notes)

### Export as an HTML page
Input: the same release notes · Options: Output = Export HTML

Output: a complete HTML document titled "Release notes".

[Try this example](devutils:example/export-html)

## Limits and errors
A Mermaid block that looks malformed produces a warning with its line number and is shown as a code block. If the bundled Mermaid script is missing, Export HTML warns and shows Mermaid blocks as code. Input that cannot be read in the selected character set is rejected.

## Related utilities
- [Text Compare](devutils:open/text-compare)
- [HTML Entity Encoder and Decoder](devutils:open/html-entity)
- [Regex Tester](devutils:open/regex)
