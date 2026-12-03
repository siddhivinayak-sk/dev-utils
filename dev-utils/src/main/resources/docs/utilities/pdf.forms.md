# PDF Forms

## What it does
Works with the AcroForm fields of a PDF. It lists the fields, fills them from JSON, exports the values as JSON, FDF, or XFDF, imports values from such data, flattens the form into fixed page content, and creates new fields.

## When to use it
Use it to see what a form asks for, to fill a form from a script or a data file, to move form data between systems, or to freeze a filled form before sharing.

## How to use it
1. Load the PDF.
2. Choose the Action.
3. For fill, enter the values as JSON in Field values as JSON object (name: value), or supply the JSON as the second input.
4. For import, supply the FDF, XFDF, or JSON data as the second input and pick the Data format.
5. For create, describe the new fields in Fields to add.
6. If the PDF is encrypted, enter the Password.
7. Press Run.

## Inputs
The PDF. For fill and import the data can come as the second input. A PDF with no form fields is reported as having no form. XFA forms are not supported. Only the AcroForm fields are processed and a warning says so.

## Options
### Action
Values: list, fill, export, import, flatten, create. Default: list. Shown: always.

list shows each field with its type and value. fill sets values from JSON. export writes the values. import reads values from data. flatten turns the fields into page content. create adds fields.

### Data format
Values: json, fdf, xfdf. Default: json. Shown: when Action is export or import.

The format of the exported or imported field data.

### Field values as JSON object (name: value)
Values: a JSON object. Default: empty. Shown: when Action is fill.

The field names with their new values. A check box takes true, false, or its on value. A list box can take an array when it allows several selections. A value that the field does not allow is reported with the allowed values.

### Fields to add, one per line as name|type|page|x,y,width,height|default|options (types text checkbox radio combo list button signature)
Values: lines of name|type|page|x,y,width,height|default|options. Default: empty. Shown: when Action is create.

The fields to create. The type is one of text, checkbox, radio, combo, list, button, or signature. The rectangle is in points from the lower left corner.

### File name used for output
Values: any text. Default: document. Shown: always.

The base name of the result file.

### Password
Values: any text. Default: empty. Shown: always.

The password that opens an encrypted PDF. The entry is masked and is not written to the saved session.

### Output file path (optional)
Values: a file path. Default: empty. Shown: always.

When set, the result is also written to this path.

### Overwrite an existing output file
Values: on, off. Default: off. Shown: always.

Allows replacing a file that already exists at the output path.

## Output
| Tab | Shows |
|---|---|
| Output | The field list or exported data as text, or the changed PDF as a file. |
| Preview | A preview when the result has one. |
| Details | The field count and the facts of the action. Warnings say when the PDF has XFA data or is signed. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy exported data or save it with Save As.... Save the changed PDF with Save As.... Send Output To passes the PDF to the PDF Security utility to sign it after you fill it.

## Examples
### Fill two fields
Input: a PDF with the fields name and agree · Options: Action = fill, Field values as JSON object (name: value) = {"name": "Ada", "agree": "true"}

Output: the PDF with both fields set.

### Add a text field and a checkbox
Input: a PDF without fields · Options: Action = create, Fields to add = two lines, name|text|1|50,700,200,20 and agree|checkbox|1|50,660,15,15

Output: the PDF with the fields name and agree on page 1.

[Try this example](devutils:example/create-fields)

### Export the values as XFDF
Input: a filled PDF · Options: Action = export, Data format = xfdf

Output: the field values as XFDF text.

## Limits and errors
The input size, the page count, and the processing time are limited to 200 MB, 5000 pages, and 120 seconds by default. A PDF without form fields, an unknown action, malformed JSON, a value that the field does not allow, and a missing second input for import are reported with a message. Changing a signed PDF invalidates its existing signatures, and a warning says so. XFA form data is not processed.

## Related utilities
- [PDF Security](devutils:open/pdf.security)
- [PDF Organizer](devutils:open/pdf.organizer)
- [PDF Extractor](devutils:open/pdf.extractor)
