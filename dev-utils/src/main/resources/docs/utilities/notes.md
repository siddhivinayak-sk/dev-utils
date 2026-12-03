# Notes
## What it does
Keeps notes inside Dev Utils so they are still there the next time you start it. Notes are stored in the same local database as your other settings. The utility has a note list on the left and an editor on the right, and a form that other utilities and the MCP server use to create, update, search, delete, export and import notes.
## When to use it
Use it for snippets, tokens, checklists and reminders that you want next to your tools, and to send a note or part of it to another utility.
## How to use it
1. Select New note. The note is created with an empty body and the title Untitled.
2. Type in the editor. Changes are saved within 2 seconds after your last edit, and everything unsaved is saved when you close Dev Utils.
3. Rename the note, pick its Mode, and add Tags and a Folder.
4. Use the search box to find notes by title and body, and the tag filter to narrow the list.
5. Use Send to utility on a note or a selection to put its text into another utility.
### Notes modes
Plain text is a simple editor. Markdown adds a preview. JSON edits and checks JSON. Checklist shows each line that starts with `- [ ]` or `- [x]` as a checkbox that you toggle. The mode is stored with the note.
### Organising notes
Pin keeps a note at the top. The list is sorted by pinned state first, then by Last modified (newest first) or by Title, as chosen in Sort. Duplicate copies a note. Delete asks for confirmation and moves the note to the Trash, where Restore brings it back and Delete permanently removes it.
### Protected notes
Mark a note as Protected to store its body encrypted with the Dev Utils master password. While the master password is locked, a protected note cannot be read, and exports leave it out and report how many were skipped. Unlock the master password to read and edit it. If you lose the master password, protected notes cannot be recovered.
### Export, import, backup and restore
Export writes the selected notes as a Markdown or JSON file. Import reads notes from a JSON file written by Export. Backup writes a copy of your notes to a file you choose. Restore reads such a file and first asks you to confirm, because existing notes with the same identifier are replaced. The Markdown format is for reading and is not imported.
## Inputs
Create and update: the note body. Search: the search term. Import: the exported notes JSON. Other operations ignore the Input editor.
## Options
### Operation
Values: Create, Update, Search, Delete, Export, Import. Default: Search. Shown: always.
Selects what the form does. Search lists matching notes by title and body.
### Note id
Values: the identifier of an existing note. Default: empty. Shown: when Operation is Update, Delete or Export.
### Title
Values: any text. Default: empty. Shown: when Operation is Create or Update.
### Mode
Values: empty (keep or use Plain), Plain, Markdown, Json, Checklist. Default: empty. Shown: when Operation is Create or Update.
Json is shown as JSON in the Notes panel.
### Tags (comma separated)
Values: tag names separated by commas. Default: empty. Shown: when Operation is Create or Update.
### Folder
Values: a folder name. Default: empty. Shown: when Operation is Create or Update.
### Export format
Values: Json, Markdown. Default: Json. Shown: when Operation is Export.
## Output
| Tab | Shows |
|---|---|
| Output | The result as text: the matching notes, the created or updated note, or the exported file content. |
| Preview | The same result as a table or formatted text where the content allows it. |
| Details | Operation, Note id, Notes (the count) and Notes left out. |
| History | The earlier runs of this tab, each restorable. |
## Using the output
Copy Output copies the text. Save Output writes it to a file. Use as Input moves the output into the Input editor, which is how an exported JSON file is fed back to Import. Send Output To passes the text to another utility. The note text is treated as sensitive input and is not kept in saved sessions unless you opt in.
## Examples
### Search notes
Input: `release` · Options: Operation = Search
Output: the notes whose title or body contains the term. The result depends on the notes you have.
[Try this example](devutils:example/search-notes)
## Limits and errors
If the notes database cannot be opened or written, an error notice appears, the unsaved text stays in the editor, and Retry saves it again. If another Dev Utils instance holds the database, Notes opens read-only and shows the reason. Editing is available again after the next start. A corrupt database file is left unchanged until you confirm moving it aside and creating a new one. A protected note that is locked is reported as locked and left out of exports. A note id that is not valid, or that does not exist, is reported with the id.
## Related utilities
- [HTTP Client](devutils:open/http-client)
- [Text Compare](devutils:open/text-compare)
