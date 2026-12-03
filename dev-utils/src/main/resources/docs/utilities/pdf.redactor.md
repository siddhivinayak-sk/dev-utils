# PDF Redactor

## What it does
Permanently removes text, images, and graphics from areas of a PDF, and from text that you search for, and fills those areas with a colour. After applying it checks that the removed content is gone. It can also remove hidden data such as metadata, attachments, and comments.

## When to use it
Use it to hide personal data, secrets, or confidential passages before you share a PDF. Covering text with a black box in another tool does not remove it. This utility removes the content from the file.

## How to use it
1. Load the PDF.
2. Mark what to remove, with Regions, with Search text or regular expression, one per line, or both.
3. Keep Action on preview. The preview shows the marked areas and the matches and changes nothing.
4. Check every match. Adjust the Regions or the search until the preview shows exactly what you want removed.
5. Turn on Rasterize redacted pages if you want the guaranteed method, and turn on Remove hidden data if the metadata must go too.
6. Set Action to apply, turn on I understand that the removal is irreversible, and press Run.
7. Save the result as a new file. Keep the original.

## Inputs
A PDF. The original file is not changed by the utility. The redacted copy is a new output.

## Options
### Action
Values: preview, apply. Default: preview. Shown: always.

preview marks the areas and matches without changing the document. apply removes the content and builds the redacted PDF.

### Regions, one per line as page|x|y|width|height in points from the lower left corner (page may be all)
Values: lines of page|x|y|width|height. Default: empty. Shown: always.

The areas to remove. The page can be a number or all. A page outside the document is reported with the page count.

### Search text or regular expression, one per line
Values: one text or pattern per line. Default: empty. Shown: always.

Text to find and remove wherever it appears. Each line is a separate search.

### Search mode
Values: literal, regex. Default: literal. Shown: always.

literal matches the text as typed. regex treats each line as a regular expression. A regular expression that takes too long is stopped after a few seconds.

### Match case
Values: on, off. Default: off. Shown: always.

Makes the search case sensitive.

### Whole word
Values: on, off. Default: off. Shown: always.

Matches only whole words.

### Fill colour (hex RRGGBB)
Values: six hexadecimal digits. Default: 000000. Shown: always.

The colour of the box that replaces the removed content.

### Overlay text (optional)
Values: any text. Default: empty. Shown: always.

Text written on the box, for example REDACTED.

### Rasterize redacted pages
Values: on, off. Default: off. Shown: always.

Turns each redacted page into an image, so nothing underneath can be recovered. This is the guaranteed method. The page then has no selectable text.

### Rasterize resolution (dpi)
Values: a whole number from 72 to 600. Default: 200. Shown: when Rasterize redacted pages is on.

The resolution of the page images. Higher values are sharper and make a larger file.

### Remove hidden data
Values: on, off. Default: off. Shown: always.

Removes the items you choose in Hidden data to remove.

### Hidden data to remove
Values: document-information, xmp-metadata, attachments, hidden-layers, javascript, comments, thumbnails, bookmarks. Default: none selected. Shown: when Remove hidden data is on.

The hidden items that are deleted together with the redaction. Metadata, comments, and bookmarks can repeat the text that you remove from the page.

### I understand that the removal is irreversible
Values: on, off. Default: off. Shown: when Action is apply.

Required to apply. Without it the run is refused and nothing is written.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted PDF. The entry is masked and is not written to the saved session.

### Input file path (optional, protects the input from being overwritten)
Values: a file path. Default: empty. Shown: always.

The path of the input file. An output path equal to it is refused.

### Output file path (optional)
Values: a file path. Default: empty. Shown: always.

When set and the action is apply, the redacted PDF is also written to this path.

### Overwrite an existing output file
Values: on, off. Default: off. Shown: always.

Allows replacing a file that already exists at the output path.

### Redaction is irreversible
Applying a redaction cannot be undone. The removed text, images, and graphics are deleted from the saved PDF, not hidden. No copy of them stays in it. Keep the original file if you may need the content again. Set Input file path (optional, protects the input from being overwritten) and Output file path (optional) so that the result cannot replace your original. Applying is refused unless you confirm that you understand this. Always open the result and search it to check that the content is gone before you share it.

## Output
| Tab | Shows |
|---|---|
| Output | For preview, the report of marked areas and matches. For apply, the redacted PDF as a file. |
| Preview | The pages with the marked areas highlighted for preview. |
| Details | The number of areas and matches per page, and the result of the check that the content is gone. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the redacted PDF. Open it and search for the removed text before sharing. Save the options as a Preset to repeat a routine, but do not store the sensitive search text in a Preset you share.

## Examples
### Preview a search for an email address
Input: a PDF · Options: Action = preview, Search text or regular expression, one per line = \b[\w.]+@[\w.]+\b, Search mode = regex

Output: a report and a preview of every match. Nothing is changed.

[Try this example](devutils:example/preview-email)

### Apply a redaction of a region
Input: a PDF · Options: Action = apply, Regions = 1|50|700|200|40, Rasterize redacted pages = on, I understand that the removal is irreversible = on

Output: a PDF in which the area on page 1 is removed and the page is an image.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A region with the wrong number of parts, a page outside the document, a colour that is not six hexadecimal digits, a wrong password, and applying without confirmation are reported with a message. Removing content from the page content streams cannot cover every PDF construct, which is why Rasterize redacted pages is the guaranteed method. Text inside images is not found by a search. Use the PDF OCR utility on the PDF first if you need to search scanned text. A very large rasterized page is refused when it exceeds the pixel limit.

## Related utilities
- [PDF OCR](devutils:open/pdf.ocr)
- [PDF Extractor](devutils:open/pdf.extractor)
- [PDF Security](devutils:open/pdf.security)
