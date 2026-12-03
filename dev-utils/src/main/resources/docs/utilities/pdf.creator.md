# PDF Creator

## What it does
Creates a PDF from text, images, Markdown, or HTML, and renders the pages of an existing PDF to PNG or JPEG images. Created PDFs carry the Title, Author, Subject, and Keywords you set.

## When to use it
Use it to turn notes or a Markdown or HTML document into a PDF, to combine scanned images into one document, or to get page images from a PDF for a preview or a report.

## How to use it
1. Choose the Mode: text, images, markdown, html, render, or render-all.
2. For a creating mode, set Page size and Margin (pt). For text, markdown, and html also set Font and Font size (pt).
3. Provide the source. Type or paste the text, Markdown, or HTML into the Input editor. For images mode list the image files in Image files (one path per line, in page order). For the render modes load the PDF.
4. For render, set Page and Resolution (dpi). For render-all, also choose the Output folder.
5. Press Run.
6. Save the PDF or image from the Output tab with Save As...

## Inputs
For text, markdown, and html the input is the source text. For images the input is not used and the files come from Image files. For render and render-all the input is the PDF. An empty source is rejected with a message.

## Options
### Mode
Values: text, images, markdown, html, render, render-all. Default: text. Shown: always.

text, markdown, and html create a PDF from the input text. images creates one page per image file. render writes one page of the loaded PDF as an image. render-all writes every page into the Output folder.

### Page size
Values: A3, A4, A5, Letter, Legal. Default: A4. Shown: when Mode is text, images, markdown, or html.

The page format of the created PDF. Images are scaled to fit the page.

### Margin (pt)
Values: a whole number from 0 to 200. Default: 36. Shown: when Mode is text, images, markdown, or html.

The space between the page edge and the content, in points (1/72 inch).

### Font
Values: a font name. Default: Helvetica. Shown: when Mode is text, markdown, or html.

The font used for the text. A warning lists characters that no available font covers, so that you can pick another font.

### Font size (pt)
Values: a whole number from 4 to 72. Default: 11. Shown: when Mode is text, markdown, or html.

The body text size in points.

### Image files (one path per line, in page order)
Values: file paths, one per line. Default: empty. Shown: when Mode is images.

The images that become pages, in order. Every path must be an existing file. The total size and the page count are checked against the document limits.

### Title
Values: any text. Default: empty. Shown: when Mode is text, images, markdown, or html.

Stored as the document title.

### Author
Values: any text. Default: empty. Shown: when Mode is text, images, markdown, or html.

Stored as the document author.

### Subject
Values: any text. Default: empty. Shown: when Mode is text, images, markdown, or html.

Stored as the document subject.

### Keywords
Values: any text. Default: empty. Shown: when Mode is text, images, markdown, or html.

Stored as the document keywords.

### Page
Values: a whole number from 1 to 5000. Default: 1. Shown: when Mode is render.

The page to render. A page outside the document is reported with the page count.

### Resolution (dpi)
Values: a whole number from 36 to 600. Default: 150. Shown: when Mode is render or render-all.

The rendering resolution. Higher values give larger images and take longer.

### Image format
Values: png, jpeg. Default: png. Shown: when Mode is render or render-all.

The format of the rendered page images.

### Output folder
Values: a folder path. Default: empty. Shown: when Mode is render-all.

The folder that receives one image per page. It is required for render-all.

### Password
Values: any text. Default: empty. Shown: always.

The password for an encrypted PDF in the render modes. The entry is masked and is not written to the saved session. An empty password is tried first. If the PDF needs one, the message asks you to enter it, and a wrong one is reported as a wrong password.

## Output
| Tab | Shows |
|---|---|
| Output | The created PDF as a binary file, or the rendered image for render. It has Save As. |
| Preview | The rendered page image for render. Created PDFs have no preview. |
| Details | The page count, the page size, and for render-all the folder and the pages written. Warnings list the characters no available font covers and note a rendered page that has no text layer. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the PDF or the image. For render-all the images are already in the Output folder. Send Output To passes the PDF to another PDF utility such as the PDF Organizer or the PDF Security utility.

## Examples
### Text to PDF
Input: a few lines of text · Options: Mode = text, Page size = A4, Margin (pt) = 36, Font = Helvetica, Font size (pt) = 11

Output: a one-page A4 PDF with the text.

[Try this example](devutils:example/text-to-pdf)

### Render page 1 as PNG
Input: a PDF · Options: Mode = render, Page = 1, Resolution (dpi) = 150, Image format = png

Output: a PNG image of the first page.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A PDF over a limit is rejected with a message that names the limit. A PDF that cannot be read is reported as not readable. A missing image file, an unknown page size, a margin or font size outside its range, and a missing Output folder are each reported on the option. Characters that no available font covers are drawn as a replacement glyph and a warning lists them.

## Related utilities
- [PDF Organizer](devutils:open/pdf.organizer)
- [PDF Extractor](devutils:open/pdf.extractor)
- [PDF OCR](devutils:open/pdf.ocr)
