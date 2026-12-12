# Duplicate File Detector

## What it does
Finds byte-identical files from explicit paths without modifying them. Duplicate paths are grouped by size and SHA-256, then compared byte by byte.

## When to use it
Use it to identify duplicate files before deciding what to keep. This utility never deletes or moves files.

## How to use it
1. Enter one absolute file or folder path per line. Replace the placeholder example with paths that exist.
2. Select Include subdirectories if needed.
3. Press Run and review the JSON report. Scans never run automatically.

## Inputs
Absolute file or folder paths, one per line. Leading and trailing whitespace is removed. Paths must be entered manually; this workflow does not provide a multi-file picker. Input is limited to 64 KiB.

## Options
### Include subdirectories
Values: on, off. Default: off. Shown: always.

When enabled, scan subdirectories up to 64 levels. Without it, scan files directly inside selected folders. Symbolic links are skipped, not followed.

## Output
| Tab | Shows |
|---|---|
| Output | JSON file count, skipped-link count, bytes read, and duplicate groups with size, SHA-256 and paths. |
| Preview | File count, duplicate-group count and bytes read. |
| Details | File count, duplicate-group count and bytes read. |
| History | Earlier runs. |

## Using the output
Copy or save the report. Review the paths independently before taking any action. Hard-linked paths are reported separately if both are selected.

## Examples
### Replace with a folder path
Load a placeholder folder path, then replace it with an existing absolute path before running.

[Try this example](devutils:example/paths)

## Limits and errors
At most 10,000 file and non-traversed directory entries and 10,000 visited folders are scanned, with a combined path-size limit. Skipped links encountered inside folders and repeated visits count toward the entry limit. At most 1 GiB is read for hashing and byte comparisons; the report is limited to 4 MiB. Inaccessible paths, unsupported entries, changed files, excessive depth and exceeded limits fail the scan rather than returning partial results. The filesystem is not a snapshot, so changes that cannot be observed through file metadata may still affect the results. Filesystem and network-drive operations may not stop immediately on cancellation.

## Related utilities
- [Checksum Calculator](devutils:open/checksum)
- [Text Suite](devutils:open/text-suite)
