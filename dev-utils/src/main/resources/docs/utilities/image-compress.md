# Image Compressor

## What it does
Reduces the file size of a PNG or JPEG image. PNG images are recompressed without loss. JPEG images are re-encoded at the quality you choose. It can also remove metadata and keep the original when compression would make the file larger.

## When to use it
Use it to shrink images before you attach them to a page or an email, or to remove EXIF and color profile data from a photo before sharing it.

## How to use it
1. Load a PNG or JPEG image: drop a file on the image panel, press Open Image, or press Paste.
2. For a JPEG, set JPG quality. The option is hidden for other formats.
3. Turn on Strip metadata to remove EXIF, color profile, and text data.
4. Press Run. The Auto-run toggle is off for this utility.
5. Compare the original and the compressed image in the Preview tab and read the size change.
6. Press Save As... in the output panel to write the file.

## Inputs
A PNG or JPEG image. The image panel replaces the text editor. It accepts a dropped file, a file chosen with Open Image, or an image pasted from the clipboard, and shows a thumbnail with the format, dimensions, and size. GIF, BMP, TIFF, and WebP images are not compressed by this utility. Convert them first with the Image Format Converter.

## Options
### JPG quality
Values: a whole number from 0 to 100. Default: 80. Shown: unless the loaded image is a PNG, GIF, BMP, TIFF, or WebP file. It is shown for a JPEG and while no image is loaded.

The quality of the re-encoded JPEG. Lower values give smaller files with more visible artifacts. PNG images are always compressed without loss, so the option is hidden for them.

### Strip metadata
Values: on, off. Default: off. Shown: always.

Removes EXIF, color profile, and text metadata from the result.

### Keep original when it is smaller
Values: on, off. Default: on. Shown: always.

When the compressed file is larger than the original, the output is the original bytes. With the option off, the larger compressed file is written and a warning reports the sizes.

## Output
| Tab | Shows |
|---|---|
| Output | A binary output file panel with the file type, the dimensions, and the size. It has Save As, Copy as Base64, Copy as Data URI, and Show as Hex. |
| Preview | A before and after comparison of the Original and the Result with their formats, dimensions, and sizes, and the size change as a percentage in the header. Fit scales both images to the panel. 100% shows both at actual size and scrolls them together. |
| Details | Format, Width (pixels), Height (pixels), Original size, Compressed size, Size reduction, Original kept because compression did not help, Output size, Metadata, and Quality for a JPEG. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Save As... in the output panel writes the compressed file with the extension of the input format. The suggested file name is the input file name without its extension followed by that extension, for example `photo.jpg` for `photo.jpg`. A pasted image with no file name is suggested as `image-compress-output` with the extension. Copy as Base64 and Copy as Data URI copy the bytes as text, and Show as Hex shows a hex dump. Send Output To passes the image to another utility. Save the options as a Preset to reuse them.

## Examples
### Compress a JPEG
Input: the sample JPEG image · Options: JPG quality = 60, Strip metadata = on, Keep original when it is smaller = on

Output: a JPEG file. The Details tab shows the size reduction.

[Try this example](devutils:example/compress-jpeg)

### Compress a PNG
Recompress the sample PNG without loss, keeping the original if it is smaller.

[Try this example](devutils:example/compress-png)

## Limits and errors
An image larger than 40,000,000 pixels is rejected. An empty input or an image that is not a complete PNG or JPEG is reported with a message. When a PNG changes its pixel layout during compression, a warning shows the old and new layout because the file can grow. When the source metadata cannot be written to the output, a warning says it was removed. When a preview cannot be built, a warning says so and the output file is still written.

## Related utilities
- [Image Format Converter](devutils:open/image-convert)
- [Base64 Encoder/Decoder](devutils:open/base64)
- [Gzip Compressor](devutils:open/gzip)
