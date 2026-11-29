# Import and Export

## Purpose
Move configurations in and out of the application as portable documents, so a setup can be backed up, shared, or transferred between machines.

## Inputs
- For export, the configurations to include and the format, JSON or YAML.
- For import, a JSON or YAML document produced by the app.

## Outputs
- An exported document in the chosen format.
- Imported configurations added to the application, with conflicts reported.

## Steps
1. Choose Import or Export.
2. For export, select the configurations and the format and save the file.
3. For import, select the document to load.
4. Review the summary of added or skipped configurations.

## Security warnings
- Exported documents can contain references to secret material; store and share them carefully.
- Inspect an imported document before use, because it may reference keys or algorithms from another source.
