# PDF Extractor

## What it does
Reads a PDF and extracts its information, XMP metadata, text, images, attachments, bookmarks, links, annotations, fonts, and page labels. It can also save one or all images or attachments, and report everything as one JSON document.

## When to use it
Use it to inspect what a PDF contains, to copy its text, or to pull out embedded images and files. Pages without a text layer are reported so that you can send them to the PDF OCR utility.

## How to use it
1. Load the PDF: drop a file, press Open, or paste it.
2. Choose what to Extract.
3. Optionally limit the work with Pages (for example 1-3,5).
4. For save-image and save-attachment, set Item number or all.
5. If the PDF is encrypted, enter the Password.
6. Press Run and read the Output tab.

## Inputs
A PDF. An empty input, a file that is not a readable PDF, and an encrypted PDF without the right password are reported with a message.

## Options
### Extract
Values: info, xmp, text, images, attachments, bookmarks, links, annotations, fonts, labels, json, save-image, save-attachment. Default: info. Shown: always.

info shows the document properties and page count. xmp shows the XMP metadata. text extracts the text. images, attachments, bookmarks, links, annotations, fonts, and labels list those items. json reports the results as JSON. save-image and save-attachment write the chosen items as files.

### Pages (for example 1-3,5)
Values: page numbers and ranges separated by commas. Default: empty, meaning all pages. Shown: always.

Limits the extraction to those pages. A page outside the document is reported with the page count.

### Item number or all
Values: a number from the list, or all. Default: all. Shown: when Extract is save-image or save-attachment.

Which image or attachment to save. Use the images or attachments list first to find the number.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted PDF. The entry is masked and is not written to the saved session. The PDF is opened in memory only and is not changed.

## Output
| Tab | Shows |
|---|---|
| Output | The extracted text or list, or the saved files for save-image and save-attachment. |
| Preview | A preview when the action produces one. |
| Details | Key facts of the run, such as the pages without a text layer. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy the text from the Output tab or save it with Save As.... Send Output To passes the result to another utility, for example the JSON formatter after the json action. When the Details tab lists pages without a text layer, open the PDF in the PDF OCR utility.

## Examples
### List the document properties
Input: a PDF · Options: Extract = info

Output: the document properties and the page count.

[Try this example](devutils:example/document-info)

### Extract the text of pages 1 to 3
Input: a PDF · Options: Extract = text, Pages (for example 1-3,5) = 1-3

Output: the text of pages 1 to 3.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A wrong or missing password and an invalid page range are reported on the option. Scanned pages have no text layer, so text returns nothing for them and the Details tab names those pages.

## Related utilities
- [PDF OCR](devutils:open/pdf.ocr)
- [PDF Organizer](devutils:open/pdf.organizer)
- [PDF Security](devutils:open/pdf.security)
