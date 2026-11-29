# Image Format Converter

## What it does
Converts an image between PNG, JPEG, GIF, BMP, TIFF, and WebP. It can set the quality of lossy formats and scale the image to a new width or height before writing it.

## When to use it
Use it to turn a screenshot into a smaller JPEG, to produce a WebP for a web page, to make a GIF or BMP for a tool that accepts only those formats, or to resize an image to a known size.

## How to use it
1. Load an image: drop a file on the image panel, press Open Image, or press Paste to take an image from the clipboard.
2. Choose the Target format.
3. Set Quality for lossy formats, or turn on Resize and enter a Width or a Height.
4. Press Run. The Auto-run toggle is off for this utility, so nothing converts until you press Run.
5. Compare the original and the result in the Preview tab.
6. Press Save Output to write the converted file.

## Inputs
An image file in PNG, JPG, GIF, BMP, TIFF, or WebP format. The image panel replaces the text editor. It accepts a dropped file, a file chosen with Open Image, or an image pasted from the clipboard. After an image loads, the panel shows a thumbnail with its format, its dimensions in pixels, and its size. Replace and Clear change or remove the loaded image. If the file holds several frames, only the first frame is converted and a warning says so.

## Options
### Target format
Values: PNG, JPEG, GIF, BMP, TIFF, WebP. Default: PNG. Shown: always.

The format of the output file. Formats without transparency, such as JPEG and BMP, place transparent areas on a white background. GIF reduces the colors to a palette of at most 256. A format that this computer cannot write is reported as unavailable, with the formats that are available.

### Quality
Values: a whole number from 0 to 100. Default: 85. Shown: when Target format is JPEG or WebP, and not when Lossless WEBP is on.

Controls the trade-off between file size and visible artifacts. Lower values give smaller files.

### Lossless WEBP
Values: on, off. Default: off. Shown: when Target format is WebP.

Writes WebP without quality loss. The file is usually larger than a lossy WebP, and Quality is hidden while this is on.

### Resize
Values: on, off. Default: off. Shown: always.

Scales the image before it is converted. With Resize on, set at least one of Width or Height.

### Width (0 for automatic)
Values: a whole number from 0 to 16384. Default: 0. Shown: when Resize is on.

The target width in pixels. 0 keeps the source width, or derives it from the height when Preserve aspect ratio is on.

### Height (0 for automatic)
Values: a whole number from 0 to 16384. Default: 0. Shown: when Resize is on.

The target height in pixels. 0 keeps the source height, or derives it from the width when Preserve aspect ratio is on.

### Preserve aspect ratio
Values: on, off. Default: on. Shown: when Resize is on.

Keeps the width-to-height ratio. When both Width and Height are set, the image is scaled to fit inside them. With the option off, each side takes exactly the value you enter.

## Output
| Tab | Shows |
|---|---|
| Output | A binary output file panel with the file type, the dimensions, and the size. It has Save As, Copy as Base64, Copy as Data URI, and Show as Hex. |
| Preview | A before and after comparison. The Original and the Result are shown with their formats, dimensions, and sizes, and the header shows the size change as a percentage. Fit scales both images to the panel. 100% shows both at actual size and scrolls them together. |
| Details | Source format, Source width (pixels), Source height (pixels), Source size, Target format, Result width (pixels), Result height (pixels), Result size, Quality when it was applied, and Compression for WebP. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save Output in the toolbar writes the converted file. The suggested file name is the input file name without its extension, followed by the new extension, for example `photo.jpg` for `photo.png` converted to JPEG. When the image was pasted and has no file name, the suggestion is `image-convert-output` followed by the extension. Save As in the output panel does the same. Copy as Base64 and Copy as Data URI copy the bytes as text, and Show as Hex displays a hex dump. Send Output To passes the image to another utility, for example Image Compressor or Base64 Encoder/Decoder. Save the options as a Preset to reuse them.

## Examples
### Convert a PNG to JPEG
Input: the sample PNG image Â· Options: Target format = JPEG, Quality = 85, Resize = off

Output: a JPEG file. The Preview tab shows the original and the result.

[Try this example](devutils:example/png-to-jpeg)

### Resize a PNG
Input: the sample PNG image Â· Options: Target format = PNG, Resize = on, Width (0 for automatic) = 48, Height (0 for automatic) = 32, Preserve aspect ratio = on

Output: a PNG file that fits inside 48 by 32 pixels.

[Try this example](devutils:example/resize-png)

## Limits and errors
An image larger than 40,000,000 pixels is rejected, and so is a resize target above that size. Width and Height accept 0 to 16384. With Resize on, a Width and Height of 0 are reported as an error. An empty input, an unreadable file, or a damaged image is reported with a message that names the problem. Animated GIF and multi-frame TIFF inputs keep only the first frame.

## Related utilities
- [Image Compressor](devutils:open/image-compress)
- [Base64 Encoder/Decoder](devutils:open/base64)
