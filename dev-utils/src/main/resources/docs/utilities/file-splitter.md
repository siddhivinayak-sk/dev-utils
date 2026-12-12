# File Splitter and Reassembler

## What it does
Splits a file into consecutive byte-sized parts inside a ZIP archive, or reassembles an archive produced by this utility.

## When to use it
Use it to divide a small file into fixed-size pieces and verify that the pieces reconstruct the original bytes.

## How to use it
1. Select **Split file**, open a file and set the maximum part size in bytes.
2. Press Run and save the ZIP from Output. The archive contains `manifest.txt` and numbered part files.
3. To reconstruct the file, select **Reassemble archive**, open the ZIP and press Run.
4. Save the resulting binary output with the original filename and extension.

## Inputs
A file of up to 64 MiB for splitting, or a parts ZIP of up to 66 MiB for reassembly. Empty files are supported.

## Options
### Action
Choose Split file or Reassemble archive. Split file is the default.

### Part size in bytes
For splitting, choose a whole number from 1 to 67,108,864. The default is 1,048,576 bytes. The last part may be shorter. The limit is 1,000 parts.

## Output
Output is a ZIP when splitting and the reconstructed binary file when reassembling. Preview and Details show the original byte count, number of parts and SHA-256 checksum. History shows earlier manual runs.

## Using the output
Save Output writes a file only when you choose a destination. To use the individual pieces, extract the ZIP with a ZIP tool. Concatenating the numbered files in order recreates the input. The manifest allows this utility to verify the part order, lengths and SHA-256 checksum during reassembly.

## Examples
The sample splits a short text file into five-byte parts. [Try this example](devutils:example/sample).

## Limits and errors
Both input and output are held in memory. The application's normal large-input confirmation also applies. The original filename, extension, timestamps and other file metadata are not stored. Reassembly accepts only this utility's archive format and refuses missing, extra, reordered, oversized or altered parts. It does not extract paths or overwrite files.

SHA-256 detects accidental corruption but is not an authenticity guarantee: anyone who can alter the archive can also replace the manifest and checksum. The output is not encrypted. Avoid using it as a secure transfer format. Input, output and history may be retained by the application session.

## Related utilities
- [Checksum](devutils:open/checksum)
- [Media Type and Extension](devutils:open/media-type)
