# Getting Started

Dev Utils is a set of developer utilities such as encoders, formatters, converters, and crypto tools. Each utility opens in its own tab. This page shows the main parts of the window. Shortcuts use Ctrl on Windows and Linux and Cmd on macOS.

## Tabs

- Open a utility from the catalog or the command palette. **File > New Tab** (Ctrl+T) opens another tab of the utility you are using.
- Click a tab to switch to it. Drag a tab to reorder it. Double-click it or press F2 to rename it. Middle-click it or press Ctrl+W to close it.
- Right-click a tab for Rename..., Duplicate, Close, Close Others, Close Tabs to the Right, Close All, and Reopen Closed Tab. **View > Tab List...** lists all open tabs.
- Closing a tab never asks for confirmation. **File > Reopen Closed Tab** (Ctrl+Shift+T) brings back the most recent closed tab with its input, options, and last result. Dev Utils remembers the last 20 closed tabs while it is running.
- Open tabs and their input are restored the next time you start Dev Utils. Keys and passwords are not. They are never saved with the session. Save them in a preset (see below) and re-apply the preset.

## Catalog and command palette

- The catalog on the left lists the utilities by category. Double-click a utility, or select it and press Enter, to open it in a new tab. Show or hide the catalog with **View > Utility Catalog**.
- The catalog search box matches the name, summary, category, and keywords of each utility. Press Enter to open the first match.
- The command palette opens with Ctrl+Shift+P (**View > Command Palette...**). Type part of a name or keyword. It lists utilities, presets (shown as `<utility> > <preset>`), and menu actions. Press Enter to run the highlighted entry and Esc to close it.
- Type `help` in the palette to list `Help: <utility name>` entries that open the help page of a utility.

## Working in a tab

1. Type or paste input, or use **Open...** above the input to load a file. You can also drop a file onto the input.
2. Set the options. Only the options that apply to the current mode are shown.
3. Click **Run** (Ctrl+Enter), or let auto-run do it.
4. Read the result in the Output, Preview, Details, and History tabs.

Other buttons in the toolbar and the editors:

- **Load Example** fills the input and options with a sample so you can see what the utility does. The help page of each utility also has "Try this example" links.
- **Copy Output** (Ctrl+Shift+C) and **Save Output...** (Ctrl+S) are above the output. Binary results such as images are saved byte for byte with **Save As...** in the output panel. **Save Input As...** (Ctrl+Shift+S) is in the File menu.
- **Format** above the output pretty-prints a JSON, XML, or YAML result.
- **Close All Tabs** is the button at the right end of the tab strip, next to the list of open tabs. The button at the left end of the status bar shows or hides the utility list.
- When the second input of a utility is optional, such as the JSON Schema of the JSON Formatter, a toggle above the input shows or hides its editor. Hidden text is kept and still used.
- **Use as Input** (Ctrl+Shift+U) moves the output into the input and runs the utility again. For utilities that have two directions, such as Base64 or JSON to YAML, it also flips the direction. Base64 set to Encode becomes Decode, for example.

## Presets

A preset saves the option values of a utility under a name, and can also save the input text. Use it for setups you repeat, such as building a JWT with the same algorithm and claims.

- The preset bar in the tab has a selector, **Save**, **Save As...**, and **Revert**. A bullet marks a preset whose options you have changed since you loaded it.
- The **Presets** menu has Save Preset (Ctrl+Alt+S), Save Preset As..., Load Preset... (Ctrl+Alt+O), Revert to Preset, Manage Presets..., Import Presets..., and Export Presets....
- A preset key is 1 to 64 characters and must be unique for its utility, ignoring case. In the save dialog, "Include input text" also stores the input.
- **Manage Presets...** lists all presets with their utility, key, description, last change, last use, and whether they hold secrets. You can Open, Rename..., Duplicate, Delete..., Export Selected..., and Import... from there.
- Presets also appear in the command palette.

Keys, key passwords, and HMAC keys are secret options. They are masked or shown as a summary, kept out of the session, and stored only in presets. See the Master_Password section below for how they are protected.

## Import and export

Use **File > Export Presets...** or **Presets > Export Presets...** to move your presets to another computer.

1. Pick the presets to export. You can also include your pipeline recipes and your secrets.
2. If you include secrets, enter a passphrase of at least 8 characters twice. Each secret is encrypted with it. Without the passphrase, secrets are left out and marked as excluded.
3. Choose a file. The default name is `dev-utils-presets-<yyyyMMdd>.yaml`.

To import, choose **Import Presets...** and select a bundle file. A preview lists each preset as New, Conflict, Unknown utility, or Invalid. For each conflict, choose Skip (the default), Overwrite, or Rename. If the file has encrypted secrets, Dev Utils asks for the passphrase. You can retry or choose Import Without Secrets. When the import ends, a summary shows how many presets were created, overwritten, renamed, skipped, and invalid, and how many secrets were not imported. A file that is not a valid bundle, or that comes from a newer format version, is rejected and nothing is imported.

## Auto-run

Auto-run runs the utility 400 ms after your last change to the input or options, so you do not need to click Run.

- It is on by default for quick text utilities: encoders and decoders such as [Base64 Encoder/Decoder](devutils:open/base64), formatters and validators such as [JSON Formatter and Validator](devutils:open/json-format), converters such as [JSON, YAML, TOML and XML Converter](devutils:open/json-yaml), plus [Regex Tester](devutils:open/regex), [Text Compare](devutils:open/text-compare), [Magic Decoder](devutils:open/magic-decoder), and Unix Timestamp Converter. [JWT Builder and Decoder](devutils:open/jwt) auto-runs only in Decode mode.
- It is off for generators, image tools, and crypto tools. Click **Run** for those.
- Turn it on or off for a tab with the **Auto-run** toggle in the toolbar or **Tools > Auto-run**. Errors found during auto-run appear only in the notice strip above the output. They are not added to History.

## Send Output To

**Tools > Send Output To** opens the output of the current tab in a new tab of another utility. Pick the target by category. For example, decode text with [Magic Decoder](devutils:open/magic-decoder), then send the result to [JSON Formatter and Validator](devutils:open/json-format).

- Text output is sent as text.
- Binary output, such as a converted image or decompressed data, is sent as a file. Utilities that accept only text are greyed out with the tooltip "Accepts text only".
- If there is no output yet, the menu shows "There is no output to send."

## Pipelines

A pipeline runs several utilities in a row. The output of each step is the input of the next.

1. Put the starting input in the active tab, then choose **Tools > Pipeline...**. The pipeline starts with that tab's input.
2. Choose a utility in "Utility to add" and click **Add Step**. Select a step to edit its options. **Move Up**, **Move Down**, and **Remove** change the order. A pipeline needs at least 2 steps.
3. Click **Run Pipeline**. The Step results list shows the size and time of each step. The Final output tab shows the last result. If a step fails, the pipeline stops there and names the step.
4. To reuse the steps, type a name next to "Recipe:" and click **Save Recipe**. **Load** and **Delete** manage saved recipes. Recipes can be included in a preset export.

## Master_Password

The Master_Password is an optional password that encrypts the secrets stored in presets and crypto configurations.

- Without it, stored secrets are kept unencrypted in the local database on your computer. The Save Preset dialog says so and links to the setting.
- Turn it on in **Settings > Security** (Ctrl+,) with **Enable...**. The password must be at least 12 characters. The tab shows "Protection: Off", "Protection: On — Locked", or "Protection: On — Unlocked". **Change...**, **Disable...**, and **Lock now** are in the same place.
- When protection is on, Dev Utils asks for the password once per session, the first time you open a preset with secrets. If you cancel, the preset is applied without its secrets.
- The Master_Password cannot be recovered. If you forget it, the secrets it protects cannot be read.
- The Master_Password is separate from the export passphrase. The passphrase protects one export file.

## Getting help

- Click the `?` button at the right end of the toolbar, or press F1, to open the help page of the current utility beside the tab. Click `?` or press F1 again to close it. The panel has a search box that searches all help pages.
- The **Help** menu has Help for Current Utility (F1), Getting Started (this page), Keyboard Shortcuts, Open Log Folder, Check for Updates, About Your Device, and About Dev Utils. About Your Device shows information available to the Java runtime; values can reflect container limits. Update checks use the public GitHub release API. Automatic checks run in the background and can be suppressed permanently in the update popup; manual checks remain available. The release page opens in your browser and installation remains your choice.
- Each help page ends with related utilities and runnable examples. For a first try, load [a Base64 example](devutils:example/base64/encode-text), [a JSON example](devutils:example/json-format/pretty-print), or [a JWT example](devutils:example/jwt/decode-token).
- Other places to start: [Hash Generator](devutils:open/hash-generator), [Key Generator](devutils:open/crypto.keygen), and [Symmetric Encryption](devutils:open/crypto.symmetric).
