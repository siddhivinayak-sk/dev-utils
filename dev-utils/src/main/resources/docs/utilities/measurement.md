# Temperature and Length Converter

## What it does
Converts temperatures, temperature differences and lengths offline.

## When to use it
Use it to convert a measurement without mixing absolute temperature and temperature-interval calculations.

## How to use it
1. Select the measurement and units.
2. For temperature, select Absolute or Difference.
3. Enter a number and run the conversion.

## Inputs
Enter a decimal number, optionally in scientific notation, using a dot as the decimal separator. Signed length values and temperature differences are allowed.

## Options
### Measurement
Choose Temperature or Length.

### Temperature mode
Choose Absolute for temperatures or Difference for temperature intervals. Absolute values below zero kelvin are rejected.

### From temperature unit
Choose Celsius, Fahrenheit, Kelvin or Rankine.

### To temperature unit
Choose Celsius, Fahrenheit, Kelvin or Rankine.

### From length unit
Choose nm, um, mm, cm, m, km, in, ft, yd, mi or nmi.

### To length unit
Choose nm, um, mm, cm, m, km, in, ft, yd, mi or nmi.

## Output
The Output tab contains the converted number. Preview summarizes the units and result; Details identifies the units and whether rounding occurred. History holds earlier runs.

## Using the output
Copy or save the number. The foot, inch, yard and mile use international definitions, not the historical U.S. survey foot. `um` means micrometre and `nmi` means international nautical mile.

## Examples
100 Celsius is 212 Fahrenheit.

[Try this example](devutils:example/temperature)

One mile is 1.609344 kilometres.

[Try this example](devutils:example/length)

## Limits and errors
Input is limited to 256 characters, 128 significant digits and decimal scale from -128 to 128. Results are rounded once to 34 significant digits using half-even rounding when necessary. The warning identifies rounded results. NaN, infinity, locale-specific separators and values below absolute zero are rejected.

## Related utilities
- [Timestamp Converter](devutils:open/timestamp)
