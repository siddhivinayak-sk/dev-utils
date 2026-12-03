# MCP Tool Selector
## What it does
Chooses which Dev Utils tools the MCP server offers to MCP clients such as an AI assistant. It sits under the server controls in Settings, on the MCP Server tab, with the title "Tools exposed to MCP clients". It lists every tool with a checkbox, a description and labels for what the tool can do. It also holds the folders and hosts the tools may use, the maximum result size, and the private-address setting.
## When to use it
Use it to keep the tool list short, because every enabled tool adds its definition to the context of the assistant. Use it to switch on a tool that is off by default, such as the HTTP client or Notes. Use it to limit what an assistant can read, write and contact.
## How to use it
1. Open Settings and select the MCP Server tab. The selector is below the server controls. The server does not have to be running.
2. Pick a Profile for a quick start, or tick the tools you want. The line above the list shows how many tools are enabled and the estimated size of their definitions.
3. To use tools that read or write files, add folders to the file allow-list. For tools that contact the network, add hosts to the host allow-list.
4. Check the tool list again. Changes apply to the next `tools/list` and `tools/call` request and need no restart. Connected clients get a notification that the list changed.
5. Press Help at any time to open this page.
### The tool list
Tools are grouped by category, for example Cryptography operations, Crypto, PDF, Text and Network. A group checkbox selects or clears every tool of the group, and shows how many tools of the group are enabled. The Text tool `text_transform` has its action groups as entries of their own, such as Case or Lines, each with a checkbox. When you clear an action group, the server rejects the actions of that group with the "tool is disabled" error and leaves them out of `text_list_actions`. The search box filters the list by name and description. Select all and Select none change every tool. Reset to defaults returns to the default selection.
### Profiles
A profile sets the enabled tools in one step.
- Minimal: `hash`, `encode`, `decode`, `text_transform` and `text_list_actions`.
- Crypto: the cryptography operations and the Crypto and Security utilities.
- PDF: the PDF utilities.
- Text: the Text utilities and `encode` and `decode`.
- All: every tool that is on by default.
- Custom: shown as soon as you change a checkbox after applying a profile.
A profile never enables a tool that is off by default. You have to tick that tool yourself.
### Annotations
Each tool shows labels taken from its MCP annotations: read-only, destructive, network (open world), reads or writes files, and off by default. Pure transformation and cryptographic tools are read-only and closed-world. The HTTP client and JWKS tools are open-world because they contact servers. Tools that write or delete Notes, write files or overwrite files are not read-only and are destructive. Every tool has all five annotation fields (title, read-only, destructive, idempotent and open-world hints).
Annotations are hints. A client may ignore them or may not trust them, and a server that mislabels a tool can mislead a client. They do not protect you. The Dev Utils MCP server enforces the enabled state, the file allow-list and the host allow-list on every call, whatever the annotations say.
### Tools that are off by default
These tools are off until you select them:
- The HTTP client tools, including `http_import_postman`, and the JWKS tools, because they use the network.
- The Notes tools, because they read and write private notes.
- The PDF security tools, because they handle signing keys and passwords.
- `pdf_ocr`, `http_capture_start`, `http_capture_stop` and `http_capture_list`, because they run an external program or record the traffic of other applications.
- `pdf_redact` and `pdf_a_repair`, because they change documents irreversibly.
All other tools that existed in version 1.0.0 stay on by default, and their names and schemas are unchanged. When you select a tool that carries a warning (destructive, network, file access or off by default), or press Select all, a confirmation dialog names what the tool can do before the change is made. If you decline, nothing changes.
### Saving
The selection is saved to the local configuration database when you change it and is restored when Dev Utils starts. A tool that is new in a later version starts with its default state. If saving fails, the error is shown below the list and your checkboxes stay as you set them for this session. If no tool is enabled, the server answers `tools/list` with an empty list.
### Context size
The counter shows the enabled tools and an estimate of the tokens in their definitions, calculated from the names, descriptions and input schemas. Every enabled tool uses part of the context of the assistant on every request, so fewer tools mean more room for the conversation and fewer wrong tool choices. Enabling all tools costs the most.
## Inputs
The selector has no Input editor. You choose tools with checkboxes and enter folders and hosts as text.
## Options
### Profile
Values: Minimal, Crypto, PDF, Text, All, Custom. Shown: always.
Applying a profile replaces the current selection with the members of the profile.
### Search tools
Values: text. Default: empty. Shown: always.
Filters the list by name and description. A group shows only the tools that match.
### Select all, Select none and Reset to defaults
Values: three buttons. Shown: always.
Select all asks for confirmation when it would enable a tool that has a warning.
### Tool and group checkboxes
Values: on or off for each tool, group and action group. Shown: always.
A disabled tool returns the "tool is disabled" error and runs nothing.
### File allow-list
Values: a list of folders. Default: empty. Shown: always.
File tools can read from and write to paths inside these folders only. Symbolic links and relative segments are resolved before the check, and any other path is refused with an invalid-params error that names the argument. While the list is empty, no file path is accepted and binary input is accepted only as Base64. Enter a folder path and press Add, or choose Browse. Remove deletes the selected folder. A binary result that is larger than the maximum result size is written inside the allow-list and its path and size are returned instead of the data. The tools `pdf_redact`, `pdf_a_repair` and `pdf_ocr` write a new file and never overwrite their input.
### Host allow-list
Values: a list of host names, addresses or patterns such as `*.example.com`. Default: empty. Shown: always.
Network tools contact only these hosts. Enter the host without a scheme, a path or spaces. While the list is empty, network tools are refused. Each network call also has a maximum response size and a maximum duration, and returns a timeout or size error when one is exceeded.
### Maximum result size (MiB)
Values: a whole number from 1 to 1024. Default: 1. Shown: always.
Limits the size of each tool result. A large value shows a warning because large results use a lot of memory and tokens.
### Allow private and local network addresses
Values: on or off. Default: off. Shown: always.
With this off, the network tools refuse every private, loopback and link-local address. Turning it on asks for confirmation and shows the warning that tools can reach internal network addresses, which lets an MCP client reach services on your local network. Turn it on only when you need it.
## Output
The selector has no Output, Preview, Details or History tabs, because it is a settings panel and not a utility. It shows the counter line, the labels of each tool, an error line when saving fails, and the list of unavailable tools with the reason.
## Using the output
There is no output to copy. The effect is on the MCP server, and a client sees it in the next 	ools/list response. The activity log of the MCP server does not contain secret argument values.
## Examples
### Offer only text tools to an assistant
Profile = Text. File allow-list and Host allow-list stay empty.
Result: the assistant sees the text and encoding tools only. It can read and write no files and contact no hosts. Open the Text Suite utility to try the actions yourself.
### Let an assistant fetch one JWKS
Tick the JWKS tool and confirm the warning. Add `login.example.com` to the Host allow-list. Leave Allow private and local network addresses off.
Result: the tool can reach that host and no other, and not internal addresses.
## Limits and errors
Some utilities need an interactive prompt and cannot run without a person. They are listed under Unavailable tools with the reason, or offer an argument for the missing value. The server accepts no argument that sets the path of the OCR program, that enables HTTPS interception for the capture proxy, that changes its bind address or Bypass hosts, that creates, exports or deletes the interception CA, or that reveals secrets in captured traffic. The capture tools use only the settings you saved in the application. Tool descriptions are limited to 200 characters. A call that takes longer than the utility execution time limit is cancelled and returns a timeout error. The server is off by default and accepts connections from this computer only.
## Related utilities
- [Text Suite](devutils:open/text-suite)
- [JWKS to PEM Converter](devutils:open/jwks-convert)
- [HTTP Client](devutils:open/http-client)
- [Notes](devutils:open/notes)
