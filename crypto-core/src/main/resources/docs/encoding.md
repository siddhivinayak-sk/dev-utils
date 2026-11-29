# Encoding Tool

## Purpose
Convert data between textual encodings: Base64, Base64URL, hexadecimal, and UTF-8 text. This is a reversible transform, not encryption.

## Inputs
- Source encoding of the input.
- Target encoding for the output.
- The data to convert, as text or a file.

## Outputs
- The same bytes re-expressed in the target encoding.

## Steps
1. Choose the source encoding that matches your input.
2. Choose the target encoding you want.
3. Paste the data or load a file.
4. Run the conversion and copy the result.

## Security warnings
- Encoding hides nothing: Base64 and hex are trivially reversible and provide no confidentiality.
- Base64 and Base64URL differ in their alphabet and padding; pick the one the consumer expects.
