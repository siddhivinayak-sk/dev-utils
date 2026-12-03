# PDF OCR

## What it does
Recognizes the text in scanned PDF pages and in images with the Tesseract OCR engine. It writes a searchable PDF, where the recognized text sits invisibly behind the page image, or plain text.

## When to use it
Use it when a PDF is a scan with no text layer, so that you can search, select, or extract its text. The PDF Extractor names the pages without a text layer.

## How to use it
1. Install Tesseract and its language data if the utility says the engine is unavailable. See the installation steps below.
2. Load a PDF or an image.
3. Choose the Output: Searchable PDF or Plain text.
4. Enter the Languages as installed Tesseract codes, for example eng+deu.
5. Optionally limit the Pages, raise the Resolution (dpi), or turn on Deskew pages before recognition.
6. If the PDF is encrypted, enter the Password.
7. Press Run. The run can be cancelled. Progress shows the page being recognized.

## Inputs
A PDF or an image. The type is detected from the content. An empty input is rejected with a message.

## Options
### Output
Values: Searchable PDF, Plain text. Default: Searchable PDF. Shown: always.

Searchable PDF keeps the page images and adds the recognized text as an invisible layer. Plain text returns only the text.

### Languages (installed Tesseract codes separated by + or comma, for example eng+deu)
Values: language codes such as eng or eng+deu. Default: eng. Shown: always.

The recognition languages. Each code must be installed. A code that is not installed is reported with the list of installed languages.

### Pages (for example 1-3,5; empty for all)
Values: page numbers and ranges separated by commas. Default: empty, meaning all pages. Shown: always.

The pages to recognize.

### Resolution (dpi)
Values: a whole number from 72 to 600. Default: 300. Shown: always.

The resolution at which pages are rendered for recognition. Higher values can improve accuracy and take longer and more memory.

### Deskew pages before recognition
Values: on, off. Default: off. Shown: always.

Straightens tilted scans before recognition.

### Skip pages that already have text
Values: on, off. Default: on. Shown: always.

Pages that already have a text layer are left unchanged and reported as skipped.

### Timeout per page (seconds)
Values: a whole number from 5 to 3600. Default: 120. Shown: always.

The time that one page may take. A page that exceeds it is reported as failed.

### Tesseract executable path (optional; searched automatically when empty)
Values: a file path. Default: empty. Shown: always.

The tesseract executable to use. When empty, the PATH and the standard installation folders are searched.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted PDF. The entry is masked and is not written to the saved session.

### Installing the OCR engine
Dev Utils does not include an OCR engine. It calls an external Tesseract executable that you install, and it sends nothing over the network. On Windows, use the UB Mannheim installer or run winget install UB-Mannheim.TesseractOCR, and select the language data you need. On macOS, run brew install tesseract, and add tesseract-lang for more languages. On Linux, install tesseract-ocr and one tesseract-ocr-LANG package for each language with your package manager. Then run the utility again, or enter the executable in Tesseract executable path. The engine must answer as Tesseract and must have at least one language installed. If TESSDATA_PREFIX points to a folder without .traineddata files, the engine is reported as unusable. Each language data file adds roughly 4 to 15 MB. Until an engine is found, the utility shows as unavailable with the install hint.

## Output
| Tab | Shows |
|---|---|
| Output | The searchable PDF as a file, or the recognized text. |
| Preview | A preview when the result has one. |
| Details | For each page, whether it was recognized, skipped, or failed, with the engine version and languages. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the PDF or the text. Send Output To passes the searchable PDF to the PDF Extractor to copy its text, or to the PDF/A Validator. Recognition is never perfect, so check important text against the page image.

## Examples
### Make a scan searchable
Input: a scanned PDF · Options: Output = Searchable PDF, Languages = eng, Resolution (dpi) = 300

Output: a PDF with the same pages and a text layer.

### Read the text of a photo
Input: a PNG image of a printed page · Options: Output = Plain text, Languages = eng

Output: the recognized text.

[Try this example](devutils:example/read-image-text)

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A page is limited by its pixel count at the chosen resolution. A missing engine, a language that is not installed, a wrong password, and a failed page are reported with a message. A page that fails does not stop the others and is listed in the Details tab. Handwriting and very low quality scans are recognized poorly.

## Related utilities
- [PDF Extractor](devutils:open/pdf.extractor)
- [PDF/A Validator](devutils:open/pdf.pdfa-validator)
- [PDF Creator](devutils:open/pdf.creator)
