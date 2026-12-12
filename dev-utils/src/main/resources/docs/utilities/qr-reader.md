# QR Code Reader

## What it does
Reads one QR code from an image offline.

## When to use it
Use it to inspect a QR code without opening its contents in a browser.

## How to use it
1. Select an image file, drop a file, or paste a copied image.
2. Run the reader.
3. Inspect the decoded text.

## Inputs
The image input accepts supported image files and clipboard image content. Transparent pixels are composited onto white.

## Options
No options are required.

## Output
Output contains the decoded text. Preview has no separate image, Details identifies the QR format, and History holds earlier runs.

## Using the output
Copy the text as needed. A decoded URL is not opened automatically; inspect it before visiting.

## Examples
Read a sample code containing `Hello, world!`.

[Try this example](devutils:example/hello)

## Limits and errors
The reader examines the first frame and returns one QR code. Files above 20 MB or images above 20 million pixels are rejected. Unreadable images and codes are reported. Text that cannot be represented in the selected output encoding is rejected.

## Related utilities
- [QR Code Generator](devutils:open/qr-generator)
