# Number Base Converter

## What it does
Converts an integer between bases 2 to 36 and shows its bit pattern, its signed and unsigned values, and its hexadecimal pattern at 8, 16, 32, or 64 bits.

## When to use it
Use it to read a hexadecimal or binary value from a register, a log, or a protocol, to see how a negative number is stored in two's complement, or to write one number in several bases at once.

## How to use it
1. Type or paste the integer into the Input editor.
2. Set the Source base to the base the number is written in.
3. List the Target bases to show, separated by commas.
4. Pick the Bit width and the Interpretation that the value must fit in.
5. Press Run, or turn on Auto-run to convert while you type, and read the result in the Output tab.

## Inputs
One integer typed or pasted into the Input editor. Digits may be grouped with spaces or underscores. A leading minus sign marks a negative value, and common prefixes such as `0x` are accepted for the matching base. Digits above 9 are letters, so base 16 uses `A` to `F` and base 36 uses `A` to `Z`.

## Options
### Source base
Values: a whole number from 2 to 36. Default: 10. Shown: always.

The base the input number is written in.

### Target bases
Values: one or more bases from 2 to 36, separated by commas, spaces, or semicolons. Default: `2, 8, 10, 16`. Shown: always.

The bases the number is written in on the Output tab, one line per base. Repeated bases are written once.

### Bit width
Values: 8, 16, 32, 64. Default: 32. Shown: always.

The number of bits that the value must fit in. It controls the bit pattern, the hexadecimal pattern, and the range check.

### Interpretation
Values: Signed, Unsigned. Default: Signed. Shown: always.

Whether the input is read as a signed two's complement integer or as an unsigned integer when it is checked against the Bit width.

## Output
| Tab | Shows |
|---|---|
| Output | One line per target base, such as `Binary (base 2): 11111111` for bases 2, 8, 10, and 16, and `Base 36: 73` for other bases. Letters are uppercase. The output is text. |
| Preview | A table with the Source base, Bit width, Interpretation, Bits (grouped by four), Bit pattern (hexadecimal), Signed value (two's complement), and Unsigned value. |
| Details | The same values as the Preview table. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the lines to the clipboard. Save Output writes them to a file. Use as Input is not available for this utility, because the output has one line for each base. Send Output To passes the output to another utility such as Text Compare, and a pipeline chains several steps. Save the options as a Preset to reuse them later. Auto-run is on by default.

## Examples
### Decimal to other bases
Input: `255` · Options: Source base = 10, Target bases = `2, 8, 10, 16`, Bit width = 32, Interpretation = Signed

Output:
```
Binary (base 2): 11111111
Octal (base 8): 377
Decimal (base 10): 255
Hexadecimal (base 16): FF
```

[Try this example](devutils:example/decimal-to-others)

### Hexadecimal to binary
Input: `ff` · Options: Source base = 16, Target bases = `2, 10`, Bit width = 32, Interpretation = Unsigned

Output: `Binary (base 2): 11111111` and `Decimal (base 10): 255`.

[Try this example](devutils:example/hex-to-binary)

## Limits and errors
A digit that is not valid in the Source base is reported with its line and column. An input with more than 64 significant digits, or a value outside the range of the chosen Bit width and Interpretation, is rejected, and the message lists the range and, where one fits, a wider Bit width. A negative value cannot be read as unsigned; choose Signed. Signed 64-bit values run from -9223372036854775808 to 9223372036854775807, and unsigned 64-bit values from 0 to 18446744073709551615.

## Related utilities
- [Unix Timestamp Converter](devutils:open/timestamp)
- [Hash Generator](devutils:open/hash-generator)
- [Base64 Encoder/Decoder](devutils:open/base64)
