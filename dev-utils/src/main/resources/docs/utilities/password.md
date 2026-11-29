# Password Generator

## What it does
Generates passwords from the secure random source of the JVM, in one of three modes: random characters, pronounceable passwords, or passphrases made of random words. It shows an estimated strength for each result.

## When to use it
Use it to create a password for an account, a token for a test environment, or a passphrase that you can type from memory.

## How to use it
1. Choose the Mode.
2. For Random characters or Pronounceable, set Length and the character classes. For Passphrase, set Passphrase words and the separator.
3. Set Number of passwords.
4. Press Run. The Auto-run toggle is off for this utility, so each press makes new passwords.
5. Read the estimated strength in the Details tab and use a longer password if it is low.

## Inputs
This utility has no input editor. Everything is set with the options.

## Options
### Mode
Values: Random characters, Pronounceable, Passphrase. Default: Random characters. Shown: always.

Random characters draws every character independently. Pronounceable alternates consonants and vowels. Passphrase joins random words from a word list.

### Length
Values: a whole number from 4 to 256. Default: 16. Shown: when Mode is Random characters or Pronounceable.

The number of characters in each password. It must be large enough to include every selected character class.

### Lowercase letters (a-z)
Values: on, off. Default: on. Shown: when Mode is Random characters or Pronounceable.

Includes lowercase letters.

### Uppercase letters (A-Z)
Values: on, off. Default: on. Shown: when Mode is Random characters or Pronounceable.

Includes uppercase letters. Pronounceable mode needs lowercase letters, uppercase letters, or both.

### Digits (0-9)
Values: on, off. Default: on. Shown: when Mode is Random characters or Pronounceable.

Includes digits. Pronounceable passwords end with two digits.

### Symbols
Values: on, off. Default: on. Shown: when Mode is Random characters or Pronounceable.

Includes characters from the Symbol set. Pronounceable passwords end with one symbol.

### Symbol set
Values: any punctuation or symbol characters. Default: `!@#$%^&*()-_=+[]{};:,.<>?/~`. Shown: when Symbols is on.

The symbols that may appear in the password. An empty set, or a character that is not a symbol, is reported.

### Exclude ambiguous characters (0 O o 1 l I |)
Values: on, off. Default: off. Shown: when Mode is Random characters or Pronounceable, or when Add a digit to one passphrase word is on.

Leaves out characters that are easy to confuse when read or typed.

### Passphrase words
Values: a whole number from 3 to 24. Default: 5. Shown: when Mode is Passphrase.

The number of words in each passphrase.

### Passphrase separator
Values: text of up to 8 characters without a line break. Default: `-`. Shown: when Mode is Passphrase.

The text placed between the words.

### Capitalize passphrase words
Values: on, off. Default: off. Shown: when Mode is Passphrase.

Starts each word with an uppercase letter.

### Add a digit to one passphrase word
Values: on, off. Default: off. Shown: when Mode is Passphrase.

Appends one random digit to one of the words.

### Number of passwords
Values: a whole number from 1 to 100. Default: 1. Shown: always.

How many passwords to generate, one per line.

## Output
| Tab | Shows |
|---|---|
| Output | One line per password, together with its estimated strength. The output is text. |
| Preview | A table with the mode, the number of passwords, and the values that went into the estimate. |
| Details | Mode, Passwords, Length, Character set size, Words, Word list size, Entropy per word (bits), Excluded characters, Possible combinations, Entropy (bits), and Strength. Strength is Very weak, Weak, Fair, Strong, or Very strong. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the passwords to the clipboard. Save Output writes them to a file. Send Output To passes them to another utility such as Hash Generator. A warning appears when the estimated strength is low, and it suggests more length, more character classes, or more words. Save the options as a Preset to reuse them. Passwords appear in the History tab, so clear the history if you do not want them kept.

## Examples
### Random characters
Input: none · Options: Mode = Random characters, Length = 20, Lowercase letters (a-z) = on, Uppercase letters (A-Z) = on, Digits (0-9) = on, Symbols = on, Number of passwords = 3

Output: three 20-character passwords. They differ on every run.

[Try this example](devutils:example/random-characters)

### Passphrase
Input: none · Options: Mode = Passphrase, Passphrase words = 5, Passphrase separator = `-`, Capitalize passphrase words = on, Number of passwords = 2

Output: two passphrases of five capitalized words joined by hyphens.

[Try this example](devutils:example/passphrase)

## Limits and errors
At least one character class must be on in Random characters mode. Length must be at least the number of selected classes. The symbol set cannot be empty while Symbols is on, and it cannot hold only ambiguous characters while Exclude ambiguous characters is on. The separator accepts at most 8 characters. The strength is an estimate from the number of possible results, not a check against known leaked passwords.

## Related utilities
- [UUID Generator](devutils:open/uuid)
- [Hash Generator](devutils:open/hash-generator)
- [Lorem Ipsum Generator](devutils:open/lorem)
