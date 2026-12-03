# PDF/A Repairer

## What it does
Repairs the structure and the PDF/A metadata of a PDF so that it moves toward a target PDF/A level, then validates the result with veraPDF and reports what stays non-compliant. The Plan action shows what would be done without writing a file.

## When to use it
Use it on a PDF that the PDF/A Validator rejects for fixable causes such as encryption, JavaScript, missing metadata, a missing output intent, or LZW compression.

## How to use it
1. Load the PDF.
2. Choose Plan to preview the fixes, or Repair to apply them.
3. Choose the Target flavour and the Fixes to apply.
4. Decide on Add sRGB output intent and the Document language (for example en-US).
5. If the PDF is encrypted, enter the Password.
6. Press Run and read the verdict and the remaining failures in the Details tab.

## Inputs
A PDF. The original is never changed. The repaired copy is a new file, and it is written to Output file path (optional) only when you set one. Set Input file path (optional, protects the input from being overwritten) to the location of the input so that the result cannot replace it.

## Options
### Action
Values: Plan, Repair. Default: Plan. Shown: always.

Plan lists the fixes that apply and writes nothing. Repair applies them and validates the result.

### Target flavour
Values: PDF/A-1a, PDF/A-1b, PDF/A-2a, PDF/A-2b, PDF/A-2u, PDF/A-3a, PDF/A-3b, PDF/A-3u, PDF/A-4, PDF/A-4e, PDF/A-4f. Default: PDF/A-2b. Shown: always.

The level to repair toward. The metadata identification of the result names this level.

### Fixes to apply
Values: encryption, javascript, attachments, lzw, transparency, fonts, marked, language, output-intent, metadata. Default: all selected. Shown: always.

The repairs to attempt. encryption removes encryption. javascript removes scripts and forbidden actions. attachments removes embedded files that the level does not allow. lzw replaces LZW compression. transparency removes transparency for levels that forbid it. fonts embeds fonts that can be found on the system. marked sets the tagged-document marker. language sets the document language. output-intent adds an output intent. metadata writes the XMP identification and basic properties.

### Add sRGB output intent
Values: on, off. Default: on. Shown: always.

Adds an sRGB output intent when the document has none and needs one.

### Document language (for example en-US)
Values: a language tag such as en-US. Default: empty. Shown: always.

The language written to the document when the language fix runs. An invalid tag is reported on the option.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted PDF. The entry is masked and is not written to the saved session. Removing encryption needs this password.

### Input file path (optional, protects the input from being overwritten)
Values: a file path. Default: empty. Shown: always.

The path of the input file. The output path is refused when it equals this path.

### Output file path (optional)
Values: a file path. Default: empty. Shown: always.

When set, the repaired PDF is also written to this path.

### Overwrite an existing output file
Values: on, off. Default: off. Shown: always.

Allows replacing a file that already exists at the output path.

### Best-effort statement
The repair is best-effort. It does not promise that the result is compliant. Problems such as fonts that are not embedded and cannot be found, or content that PDF/A forbids and that cannot be changed safely, can remain. The outcome is one of compliant, partially repaired, or not repairable, and the report lists the rules that still fail. Always read the re-validation result and do not assume conformance from a successful run.

## Output
| Tab | Shows |
|---|---|
| Output | The repaired PDF as a file, or the plan as text for Plan. |
| Preview | A preview when the result has one. |
| Details | The fixes that ran, the verdict, and the rules that still fail after re-validation. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... writes the repaired PDF. Run the PDF/A Validator on it to get the full report. veraPDF is used under its MPLv2+ licence option, as described on the PDF/A Validator page.

## Examples
### Preview the plan for PDF/A-2b
Input: a PDF Â· Options: Action = Plan, Target flavour = PDF/A-2b

Output: the list of fixes that apply, with no file written.

[Try this example](devutils:example/plan-pdfa-2b)

### Repair toward PDF/A-2b
Input: a PDF Â· Options: Action = Repair, Target flavour = PDF/A-2b, Add sRGB output intent = on

Output: a repaired PDF and a verdict of compliant, partially repaired, or not repairable.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. Repair is best-effort, as stated above. An unknown flavour, an invalid language tag, a wrong password, and a file that is not a readable PDF are reported with a message. The utility needs veraPDF and shows that it is unavailable when the library is missing.

## Related utilities
- [PDF/A Validator](devutils:open/pdf.pdfa-validator)
- [PDF Organizer](devutils:open/pdf.organizer)
- [PDF Security](devutils:open/pdf.security)
