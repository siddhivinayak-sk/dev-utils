# PDF Organizer

## What it does
Changes the structure of a PDF. It merges PDFs, splits one by page ranges, by a fixed page count, or by bookmarks, and rotates, reorders, deletes, extracts, and inserts blank pages. It crops pages, places several pages on one sheet (n-up), adds stamps, watermarks, headers, footers, and page numbers, edits bookmarks, page labels, and metadata, optimizes and compresses the file, flattens forms, attaches or detaches files, and linearizes the file for fast web viewing with an optional external qpdf program.

## When to use it
Use it to assemble or cut documents, to prepare a PDF for sending, or to clean metadata and attachments before sharing.

## How to use it
1. Load the PDF. For merge, load the first PDF as the input and the other PDFs as the second input, as a ZIP archive.
2. Choose the Action.
3. Fill in the options that the action shows, such as Pages (for example 1-3,5,8-) or Rotate by degrees.
4. If the PDF is encrypted, enter the Password.
5. Optionally set Output file path (optional) to write the result to a file.
6. Press Run and save the result from the Output tab.

## Inputs
The PDF to change. For merge, the second input is a ZIP archive that holds the other PDFs in file order. For stamp and watermark, the second input can be an image used instead of text. For attach, the second input is the file to attach, or a ZIP archive of files. Actions that produce several files, such as the split actions, return a ZIP archive.

## Options
### Action
Values: merge, split-ranges, split-every, split-bookmarks, rotate, reorder, delete, extract, insert-blank, crop, n-up, stamp, watermark, header-footer, page-numbers, bookmarks, labels, metadata, remove-metadata, optimize, compress, flatten, attach, detach, linearize. Default: merge. Shown: always.

The operation to run. linearize needs the external qpdf program; see Installing the linearization engine. Every other action works without it.

### Pages (for example 1-3,5,8-)
Values: page numbers and ranges separated by commas; a range such as 8- runs to the last page. Default: empty. Shown: always.

The pages the action works on. For split-ranges each range becomes one file. A malformed range is reported with the text of the bad part.

### Rotate by degrees
Values: 90, 180, 270. Default: 90. Shown: when Action is rotate.

The clockwise rotation added to the selected pages.

### New page order (for example 3,1,2)
Values: page numbers separated by commas. Default: empty. Shown: when Action is reorder.

The new order. Pages that you do not list follow in their original order.

### Pages per file
Values: a whole number from 1 to 5000. Default: 1. Shown: when Action is split-every.

How many pages go into each output file.

### Crop margins in points (left,bottom,right,top)
Values: four numbers separated by commas. Default: 0,0,0,0. Shown: when Action is crop.

How much to cut from each page edge, in points.

### Columns per sheet
Values: a whole number from 1 to 6. Default: 2. Shown: when Action is n-up.

The number of pages across one output sheet.

### Rows per sheet
Values: a whole number from 1 to 6. Default: 1. Shown: when Action is n-up.

The number of pages down one output sheet.

### Text or template ({page}, {pages}, {file})
Values: any text. Default: empty. Shown: when Action is stamp, watermark, header-footer, or page-numbers.

The text to place. {page} is the page number, {pages} the page count, and {file} the File name used for output and {file}.

### Position
Values: center, top-left, top-center, top-right, bottom-left, bottom-center, bottom-right. Default: center. Shown: when Action is stamp, watermark, header-footer, or page-numbers.

Where the text or image goes on the page. A watermark is always placed at the center.

### Font size
Values: a whole number from 4 to 400. Default: 48. Shown: when Action is stamp, watermark, header-footer, or page-numbers.

The text size in points.

### Opacity (percent)
Values: a whole number from 1 to 100. Default: 50. Shown: when Action is stamp or watermark.

How strongly the stamp or watermark covers the page.

### Image width in points
Values: a whole number from 1 to 2000. Default: 200. Shown: when Action is stamp or watermark.

The width of a stamp image. It applies only when no text is given and an image is supplied as the second input.

### Bookmarks, one per line as title|page (prefix title with - per nesting level)
Values: lines of title|page. Default: empty. Shown: when Action is bookmarks.

The new bookmark tree. Start a title with one hyphen for each nesting level.

### Page labels, one per line as startPage|style|prefix|firstNumber (style D r R a A or empty)
Values: lines of startPage|style|prefix|firstNumber. Default: empty. Shown: when Action is labels.

The page label ranges, for example roman numerals for a preface.

### Metadata, one per line as key=value (title, author, subject, keywords, creator, producer)
Values: lines of key=value. Default: empty. Shown: when Action is metadata.

The document properties to set.

### Attachment name (comma-separated, or all)
Values: names separated by commas, or all. Default: empty. Shown: when Action is attach, detach, or remove-metadata.

Which attachments to name, detach, or remove.

### Per-file page ranges
Values: on, off. Default: off. Shown: when Action is merge.

Turn it on to take only some pages of each file.

### Page range of each file, one per line in file order
Values: one range per line. Default: empty. Shown: when Action is merge and Per-file page ranges is on.

The ranges for the first file and then for each file of the ZIP archive, in order.

### Add bookmarks per file
Values: on, off. Default: off. Shown: when Action is merge.

Adds one bookmark for the start of each merged file.

### Password of each file, one per line in file order
Values: one password per line. Default: empty. Shown: when Action is merge.

The passwords of encrypted files to merge. The field is not masked and is not a secret entry, so use it only for passwords you accept to see on screen.

### File name used for output and {file}
Values: any text. Default: document. Shown: always.

The base name of the result and the value of {file} in templates.

### qpdf executable path (optional; searched automatically when empty)
Values: a file path. Default: empty. Shown: when Action is linearize.

The qpdf executable to use. When empty, the PATH and the standard installation folders are searched.

### qpdf executable path (optional; searched automatically when empty)
Values: a file path. Default: empty. Shown: when Action is linearize.

The qpdf executable to use. When empty, the PATH and the standard installation folders are searched.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted input PDF. The entry is masked and is not written to the saved session.

### Output file path (optional)
Values: a file path. Default: empty. Shown: always.

When set, the result is also written to this path.

### Overwrite an existing output file
Values: on, off. Default: off. Shown: always.

Allows replacing a file that already exists at the output path. Without it an existing file is not overwritten.

### Installing the linearization engine
Dev Utils does not include a linearization engine, because the PDF library it uses cannot write linearized files. The linearize action calls an external qpdf executable (Apache License 2.0) that you install, and it sends nothing over the network. On Windows, run winget install QPDF.QPDF or unpack the release zip from github.com/qpdf/qpdf. On macOS, run brew install qpdf. On Linux, install the qpdf package with your package manager. Then run the action again, or enter the executable in qpdf executable path. The program must answer qpdf --version within 10 seconds. The action copies the PDF into a private temporary folder, runs qpdf --linearize, checks the result with qpdf --check, deletes the folder, and leaves your input unchanged. The Details tab shows the size before and after and whether the result is linearized. An encrypted PDF stays encrypted with the same password, which is passed to qpdf through a temporary file and never on the command line.

### Installing the linearization engine
Dev Utils does not include a linearization engine, because the PDF library it uses cannot write linearized files. The linearize action calls an external qpdf executable (Apache License 2.0) that you install, and it sends nothing over the network. On Windows, run winget install QPDF.QPDF or unpack the release zip from github.com/qpdf/qpdf. On macOS, run brew install qpdf. On Linux, install the qpdf package with your package manager. Then run the action again, or enter the executable in qpdf executable path. The program must answer qpdf --version within 10 seconds. The action copies the PDF into a private temporary folder, runs qpdf --linearize, checks the result with qpdf --check, deletes the folder, and leaves your input unchanged. The Details tab shows the size before and after and whether the result is linearized. An encrypted PDF stays encrypted with the same password, which is passed to qpdf through a temporary file and never on the command line.
## Output
| Tab | Shows |
|---|---|
| Output | The resulting PDF, or a ZIP archive for actions that give several files. |
| Preview | A preview when the result has one. |
| Details | The pages processed and the facts of the action, such as the number of stamped pages. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the result. Send Output To passes the PDF to another utility, for example the PDF Security utility to encrypt or sign it. Save the options as a Preset to repeat a routine such as page numbering.

## Examples
### Rotate page 2
Input: a PDF with two pages · Options: Action = rotate, Pages (for example 1-3,5,8-) = 2, Rotate by degrees = 90

Output: the PDF with page 2 turned 90 degrees clockwise.

[Try this example](devutils:example/rotate-pages)

### Number the pages
Input: a PDF · Options: Action = page-numbers, Text or template = Page {page} of {pages}, Position = bottom-center

Output: the PDF with the page number at the bottom of every page.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A malformed page range, an unknown action, a missing text and image for a stamp, and a ZIP archive that is missing for merge or attach are reported with a message. Editing a signed PDF breaks its signatures, and linearizing a signed PDF does too, which is reported as a warning. Linearization is available only when the external qpdf program is installed; without it only the linearize action is reported as unavailable and the other actions are not affected.

## Related utilities
- [PDF Extractor](devutils:open/pdf.extractor)
- [PDF Security](devutils:open/pdf.security)
- [PDF Creator](devutils:open/pdf.creator)
