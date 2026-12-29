# QR Code Generator and Reader

## What it does
Creates a PNG QR code from text or reads a QR code from an image offline.

## When to use it
Use it to share a short text or URL as a scannable image, or inspect a QR code without opening its contents in a browser.

## How to use it
1. Select Generate or Read.
2. For Generate, enter text and select the image size and error correction. For Read, select an image file, drop a file, or paste a copied image.
3. Run and save the PNG or inspect the decoded text.

## Inputs
Generate encodes text as UTF-8. Read accepts supported image files and clipboard image content; transparent pixels are composited onto white. Treat QR codes containing secrets as sensitive.

## Options
### Action
Values: Generate, Read. Default: Generate. Shown: always.

Choose whether to create an image or decode one.

### Image size
Values: 256 to 2048 pixels. Default: 512. Shown: for Generate.

The width and height of the square PNG, including the four-module quiet zone.

### Error correction
Values: L - low, M - medium, Q - quartile, H - high. Default: M - medium. Shown: for Generate.

Higher levels tolerate more damage but reduce text capacity.

## Output
Output contains a PNG file for Generate or decoded text for Read. Preview displays the generated image; Details shows its size and error correction or identifies the decoded QR format. History retains earlier runs.

## Using the output
Save generated output as a PNG. Ensure enough contrast and avoid cropping the white border. A decoded URL is not opened automatically; inspect it before visiting.

Image previews start fitted to the available space. Use Zoom in, Zoom out, Fit or Actual size to inspect the code. Copy raw image places the original-resolution image on the system clipboard using the native image format, so it can be pasted into Paint or another image editor. This is available both in the generated image preview and beside a loaded image in Read mode. Base64 and data URI copies remain available in the binary output controls and have distinct copy icons. Zooming never resamples the image placed on the clipboard.

## Examples
Generate a code containing `Hello, world!`.

[Try this example](devutils:example/hello)

## Limits and errors
Empty text and text exceeding QR capacity are rejected. Generate input is limited to 30,000 encoded bytes and must be valid in the selected character encoding. Read examines the first frame and returns one QR code; files above 20 MB or images above 20 million pixels are rejected. Unreadable images and codes, and decoded text that cannot be represented in the selected output encoding, are reported.

## Related utilities
The URL utilities can encode or inspect URLs before generating a QR code.
