# Lorem Ipsum Generator

## What it does
Generates placeholder Lorem Ipsum text as words, sentences, or paragraphs. The text can be plain, an HTML list, or HTML paragraphs.

## When to use it
Use it to fill a layout, a template, or a test record with text of a known size.

## How to use it
1. Choose the Unit: words, sentences, or paragraphs.
2. Set Count.
3. Choose the Output form.
4. Adjust the sentence and word limits if they are shown.
5. Press Run. The Auto-run toggle is off for this utility, so each press makes new text.

## Inputs
This utility has no input editor. Everything is set with the options.

## Options
### Unit
Values: Words, Sentences, Paragraphs. Default: Paragraphs. Shown: always.

What Count measures.

### Count
Values: a whole number from 1 to 500. Default: 3. Shown: always.

How many words, sentences, or paragraphs to generate.

### Start with Lorem ipsum dolor sit amet
Values: on, off. Default: on. Shown: always.

Begins the text with the classic opening words. When the count is too small to hold them, the opening is shortened and a warning says so.

### Output form
Values: Plain text, HTML unordered list, HTML ordered list, HTML paragraphs. Default: Plain text. Shown: always.

Plain text, or HTML markup with each item in a list entry or a paragraph.

### Minimum sentences per paragraph
Values: a whole number from 1 to 20. Default: 3. Shown: when Unit is Paragraphs.

The fewest sentences in each paragraph.

### Maximum sentences per paragraph
Values: a whole number from 1 to 20. Default: 7. Shown: when Unit is Paragraphs.

The most sentences in each paragraph. It must not be smaller than the minimum.

### Minimum words per sentence
Values: a whole number from 1 to 40. Default: 5. Shown: when Unit is Sentences or Paragraphs.

The fewest words in each sentence.

### Maximum words per sentence
Values: a whole number from 1 to 40. Default: 15. Shown: when Unit is Sentences or Paragraphs.

The most words in each sentence. It must not be smaller than the minimum.

## Output
| Tab | Shows |
|---|---|
| Output | The generated text, or the HTML markup for the chosen Output form. The output is text. |
| Preview | A preview of the generated text. |
| Details | Unit, Form, Words, Sentences, and Paragraphs. |
| History | The earlier runs of this tab, each restorable. |

## Using the output
Copy Output copies the text to the clipboard. Save Output writes it to a file. Send Output To passes it to another utility. Save the options as a Preset to reuse a layout.

## Examples
### Two paragraphs
Input: none · Options: Unit = Paragraphs, Count = 2, Start with Lorem ipsum dolor sit amet = on, Output form = Plain text

Output: two paragraphs that begin with "Lorem ipsum dolor sit amet".

[Try this example](devutils:example/paragraphs)

### Twelve words as HTML
Input: none · Options: Unit = Words, Count = 12, Output form = HTML paragraphs

[Try this example](devutils:example/html-words)

## Limits and errors
A maximum smaller than its minimum is reported. Count accepts 1 to 500. A warning appears when the opening sentence is longer than the maximum words per sentence.

## Related utilities
- [UUID Generator](devutils:open/uuid)
- [Password Generator](devutils:open/password)
- [Text Compare](devutils:open/text-compare)
