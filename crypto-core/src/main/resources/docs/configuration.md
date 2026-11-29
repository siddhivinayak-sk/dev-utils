# Configuration Window

## Purpose
Manage saved configurations: named bundles of algorithm, parameters, and key references that let you reuse a setup across sessions and tools.

## Inputs
- A configuration name and the tool it belongs to.
- The algorithm, parameters, and key references to store.
- Import files in JSON or YAML when loading configurations.

## Outputs
- A saved configuration available for selection in its tool.
- Exported configuration documents in JSON or YAML.

## Steps
1. Open the Configuration window.
2. Create a configuration or select one to edit.
3. Set the algorithm, parameters, and key references.
4. Save the configuration.
5. Use Import or Export to move configurations between files.

## Security warnings
- Secret material in a configuration is protected by the master password; keep exports safe because they may contain sensitive references.
- Review an imported configuration before running it, since it can reference keys and algorithms you did not choose.
