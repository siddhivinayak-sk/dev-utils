# PDF/A Validator

## What it does
Checks a PDF against the PDF/A-1, PDF/A-2, PDF/A-3, and PDF/A-4 standards, or against PDF/UA-1 for accessibility, and reports each failed rule with its clause, its test number, and where it failed. The checks run in the veraPDF library, which runs inside the application.

## When to use it
Use it before you archive or submit a PDF that must conform to PDF/A, to find out why a file is rejected by another validator, or to check the result of the PDF/A Repairer.

## How to use it
1. Load the PDF.
2. Leave Flavour on Detect from document, or choose the standard and level to check against.
3. Set Maximum failures per rule to limit how many failures of one rule are listed.
4. Choose the Report format.
5. If the PDF is encrypted, enter the Password.
6. Press Run. The Valid or Invalid banner above the output gives the verdict.

## Inputs
A PDF. A file that cannot be parsed is reported with the parse error and the verdict is invalid. The validation runs offline and sends no network request.

## Options
### Flavour
Values: Detect from document, PDF/A-1a, PDF/A-1b, PDF/A-2a, PDF/A-2b, PDF/A-2u, PDF/A-3a, PDF/A-3b, PDF/A-3u, PDF/A-4, PDF/A-4e, PDF/A-4f, PDF/UA-1. Default: Detect from document. Shown: always.

The standard and conformance level to check. Detect from document reads the declaration in the XMP metadata of the PDF. A PDF with no declaration cannot be detected, so choose a level yourself.

### Maximum failures per rule
Values: a whole number from 1 to 1000. Default: 10. Shown: always.

Limits the failures listed for each rule. The totals still count every failure.

### Report format
Values: text, json, html. Default: text. Shown: always.

text is a readable report. json is structured for scripts. html is a page that you can save and open in a browser.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted PDF. The entry is masked and is not written to the saved session. Note that PDF/A forbids encryption, so an encrypted PDF is expected to fail.

### veraPDF and its licence
The validation uses veraPDF. veraPDF is available under GPLv3+ or MPLv2+. Dev Utils uses it under the MPLv2+ option. veraPDF, the chosen licence option, and its attribution are listed in the third-party licence notices. If the veraPDF libraries are missing or damaged, the utility shows that it is unavailable and tells you to reinstall Dev Utils.

## Output
| Tab | Shows |
|---|---|
| Output | The report in the chosen format. |
| Preview | A preview when the report has one. |
| Details | The flavour that was checked, the totals, and the failed rules. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the report. Use the failed rules to fix the PDF, or send the PDF to the PDF/A Repairer, which repairs what it can on a best-effort basis and validates again.

## Examples
### Check against PDF/A-2b
Input: a PDF · Options: Flavour = PDF/A-2b, Maximum failures per rule = 10, Report format = text

Output: a text report with the verdict and each failed rule. A conforming file gives a valid verdict.

[Try this example](devutils:example/check-pdfa-2b)

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. When validation does not finish in time it stops and reports a timeout. An unknown flavour or format, a wrong password, and a file that is not a readable PDF are reported with a message.

## Related utilities
- [PDF/A Repairer](devutils:open/pdf.pdfa-repairer)
- [PDF Extractor](devutils:open/pdf.extractor)
- [PDF Organizer](devutils:open/pdf.organizer)
