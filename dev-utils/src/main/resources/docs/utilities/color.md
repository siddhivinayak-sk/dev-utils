# Color Picker and Converter

## What it does
Picks an sRGB color and converts between hex, RGB and HSL representations, including alpha.

## When to use it
Use it to choose a color or translate between supported CSS color formats without sending values to a service.

## How to use it
1. Select a color in the chooser or enter a supported color value.
2. Read and copy a representation from the output area.
3. Change the alpha channel in the chooser or use an alpha-bearing input to control opacity.

## Inputs
Enter `#RGB`, `#RGBA`, `#RRGGBB`, `#RRGGBBAA`, or a comma-separated `rgb()`, `rgba()`, `hsl()` or `hsla()` value. RGB components are whole numbers from 0 to 255. HSL hue is a number in degrees and saturation and lightness are percentages from 0% to 100%. Alpha is a number from 0 to 1.

## Options
The color utility has no configurable options.

## Output
The desktop panel shows HEX, HEXA, RGB, RGBA, HSL and HSLA values. In callable use, Output and Preview list these values, Details records them, and History holds manual runs.

## Using the output
Copy a representation to your code. HEX, RGB and HSL omit transparency; HEXA, RGBA and HSLA include it.

## Examples
`#33669980` is a translucent blue. [Try this example](devutils:example/color).

## Limits and errors
Only the syntax listed above is supported: named colors, percentage RGB components, space-separated and relative CSS colors are not accepted. Inputs outside component ranges are rejected instead of clamped. Hues wrap around the color wheel. Components are quantized to 8 bits and decimal output is rounded to three decimal places. Color picking does not sample the screen.

## Related utilities
- [Open Graph Metadata](devutils:open/open-graph)
