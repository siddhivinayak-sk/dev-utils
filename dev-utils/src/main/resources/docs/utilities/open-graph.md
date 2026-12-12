# Open Graph Metadata Generator

## What it does
Generates Open Graph `meta` tags for an HTML page without contacting a server.

## When to use it
Use it to prepare page metadata for social sharing.

## How to use it
1. Enter a title, object type, canonical URL and image URL.
2. Add optional description, site name, locale and image alternative text.
3. Run and copy the generated tags into the page's `head`.

## Inputs
Use the fields in Options. URL fields require absolute HTTP or HTTPS URLs with ASCII or Punycode hostnames, valid ports and no embedded credentials.

## Options
### Title
Enter the title displayed in the social preview.

### Object type
Enter a lowercase type such as `website`, `article` or `video.movie`. Some types require additional properties that this generator does not provide.

### Canonical URL
Enter the absolute canonical page URL.

### Image URL
Enter the absolute URL of the representative image.

### Image alternative text
Optionally describe the image for accessibility.

### Description
Optionally enter a short description of the page.

### Site name
Optionally enter the website name.

### Locale
Optionally enter a language and region such as `en_US`.

## Output
The Output tab contains escaped HTML meta tags. Preview has no separate rendering, Details shows the number of properties, and History holds earlier runs.

## Using the output
Paste the tags into the HTML `head` and add any type-specific Open Graph properties required by your content.

## Examples
Generate metadata for an example page with an image and description.

[Try this example](devutils:example/page)

## Limits and errors
Fields are limited to 8192 characters. Invalid controls, malformed URLs, invalid object type identifiers and unsupported locale formats are rejected. This utility does not verify that URLs are reachable or that images meet a particular crawler's requirements.

## Related utilities
- [HTML Entity Encoder and Decoder](devutils:open/html-entity)
