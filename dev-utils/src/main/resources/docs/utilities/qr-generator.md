# QR Code Generator

## What it does
Creates a PNG QR code from text offline.

## When to use it
Use it to share a short text or URL as a scannable image.

## How to use it
1. Enter text in the input editor.
2. Select the image size and error correction.
3. Run and save the PNG.

## Inputs
The text is encoded as UTF-8. Treat QR codes containing secrets as sensitive.

## Options
### Image size
Values: 256 to 2048 pixels. Default: 512. Shown: always.

The width and height of the square PNG, including the four-module quiet zone.

### Error correction
Values: L - low, M - medium, Q - quartile, H - high. Default: M - medium. Shown: always.

Higher levels tolerate more damage but reduce text capacity.

## Output
Output contains a PNG file. Preview displays the image; Details shows its size and error correction. History retains earlier runs.

## Using the output
Save the output as a PNG. Ensure enough contrast and avoid cropping the white border.

## Examples
Generate a code containing `Hello, world!`.

[Try this example](devutils:example/hello)

## Limits and errors
Empty text and text exceeding QR capacity are rejected. Input is limited to 30,000 encoded bytes and must be valid in the selected character encoding.

## Related utilities
- [QR Code Reader](devutils:open/qr-reader)
