# Chmod Calculator

## What it does
Converts Unix file mode bits between octal and permission strings, or calculates them from checkboxes. It does not change any files.

## When to use it
Use it to understand or prepare permission bits before applying them yourself.

## How to use it
1. Choose Text or Checkboxes as the input mode.
2. Enter a mode or choose the desired permission bits.
3. Run and inspect the resulting octal and permission string.

## Inputs
Text mode accepts three or four octal digits such as `755` or `4755`, or a nine-character permission string such as `rwsr-xr-x`. An optional file-type character from an `ls` listing is accepted and ignored.

## Options
### Input mode
Choose Text to enter a mode, or Checkboxes to select mode bits independently.

### Permission mode
Enter three or four octal digits or an `ls`-style permission string. The value is used only in Text mode.

### Owner read
Allow the owner to read.

### Owner write
Allow the owner to write.

### Owner execute
Allow the owner to execute or search.

### Group read
Allow the group to read.

### Group write
Allow the group to write.

### Group execute
Allow the group to execute or search.

### Other read
Allow others to read.

### Other write
Allow others to write.

### Other execute
Allow others to execute or search.

### Set user ID
Set the setuid bit.

### Set group ID
Set the setgid bit.

### Sticky bit
Set the sticky or restricted-deletion bit.

## Output
The Output tab contains the four-digit octal and nine-character permission string. Preview summarizes both, Details provides their values, and History holds earlier runs.

## Using the output
Copy the octal mode into a command such as `chmod 0755 your-file`. The calculator does not run commands or inspect files. Setuid, setgid and sticky semantics vary with the platform and file type.

## Examples
`0755` corresponds to `rwxr-xr-x`.

[Try this example](devutils:example/mode)

`rwsr-xr-x` corresponds to `4755`.

[Try this example](devutils:example/special)

## Limits and errors
Symbolic change expressions such as `u+x`, ACL indicators and paths are not accepted. The optional `ls` file-type prefix is not retained. ACLs, mount settings and platform policies can affect actual access independently of these bits.

## Related utilities
- [Temperature and Length Converter](devutils:open/measurement)
