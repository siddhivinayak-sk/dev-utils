# Hash Identifier

## Purpose
Suggest which algorithm produced an unknown hash by matching its length and format against known digest and password-hash patterns.

## Inputs
- A hash value pasted as text, such as a hex digest or an encoded password hash.

## Outputs
- A ranked list of candidate algorithms with the reason each matched.
- The detected format, such as a 64-character hex string or a bcrypt prefix.

## Steps
1. Paste the unknown hash.
2. Run the identify operation.
3. Review the candidates from most to least likely.
4. Open the matching tool to work with the hash.

## Security warnings
- Identification is a best guess from format alone; several algorithms share the same length.
- A recognizable format does not reveal the original input.
