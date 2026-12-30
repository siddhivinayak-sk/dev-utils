# Dev Utils

Dev Utils is a desktop toolbox for developers. It is a Kotlin Swing application (Gradle module `:dev-utils`, main class `com.sk.devutils.app.MainKt`) that keeps common encoding, formatting, conversion, inspection, security, and cryptography tasks in one window, with tabs, drag and drop, and a saved session.

Every download carries its own trimmed Java 25 runtime, so you do not need to install Java.

## Contents

- [Utility categories](#utility-categories)
- [Certificate and keystore capabilities](#certificate-and-keystore-capabilities)
- [Download](#download)
- [Verify the download](#verify-the-download)
- [Install and start](#install-and-start)
  - [Windows](#windows)
  - [macOS](#macos)
  - [Linux](#linux)
- [Opening unsigned downloads](#opening-unsigned-downloads)
- [Uninstall and user data](#uninstall-and-user-data)
- [Platform support notes](#platform-support-notes)
- [Command-line options](#command-line-options)
- [Run from source or from the shaded JAR](#run-from-source-or-from-the-shaded-jar)
- [Build the packages locally](#build-the-packages-locally)
- [Publish a release](#publish-a-release)
- [License](#license)
- [Support This Project](#support-this-project)

## Utility categories

The utility catalog groups tools into twelve categories (`UtilityCategory` in `dev-utils/src/main/kotlin/com/sk/devutils/util/spi`).

| Category | Utilities |
|---|---|
| Encoding | Base64 encoder/decoder, URL encoder/decoder, HTML entity encoder/decoder, escape and unescape, number base converter, gzip compress/decompress |
| Formatting | JSON formatter and validator, XML formatter, SQL formatter, JSON to YAML converter |
| Conversion | Image format converter, image compressor, Unix timestamp converter |
| Generation | UUID generator, ULID generator, QR code generator and reader, password generator, Lorem Ipsum generator |
| Inspection | Hash generator, checksum generator, certificate and PKI tools, JWT encoder and decoder, regex tester, glob tester, cron expression builder, Markdown preview, XML validator, YAML validator |
| Comparison | Text compare |
| Security | JWT security inspector, hash identifier, IOC extractor, defang and refang, magic decoder |
| Crypto | Hashing, MAC, password hashing, key derivation, symmetric and asymmetric encryption, key agreement, key encapsulation, digital signatures, JWE, JWS, JWT, JWK, JOSE decoder, encoding, hash identifier, JWT analyzer, certificate viewer, random generator, JOSE combo (unwrap a JWE and verify the inner JWT, or build a JWT and JWE), JWKS to PEM converter |
| PDF | PDF creator, extractor, organizer (split, merge, watermark, bookmarks), forms, security and digital signatures (PAdES), redactor, OCR, PDF/A validator and repairer |
| Text | Text utilities with a searchable, grouped action menu (case, sort, line, whitespace, search and replace actions) |
| Network | HTTP/HTTPS client with traffic inspector, capturing proxy, OAuth 2.0, WebSocket and Server-Sent Events, Postman, OpenAPI, cURL and HAR import and export; IPv4/IPv6 subnet calculator, address converter and bounded range expander |
| Data | Notes stored in the configuration database |

Catalog search includes utility option names and actions, such as XPath. Text Suite includes a single Statistics action with all text statistics, searchable action groups, and an All case formats button that shows each conversion in a separate output tab. JWT numeric-date hover shows UTC and the system time zone. The QR utility generates images or reads a loaded or pasted image; existing reader tabs and presets migrate to read mode. The HTTP client provides editable query, header and form tables, multipart and binary uploads, styled HTML/CSS previews with JavaFX WebView, Digest, AWS Signature V4, Akamai EdgeGrid, OAuth 1 (HMAC-SHA1, HMAC-SHA256 and PLAINTEXT), Hawk request authentication, signed JWT Bearer, and Atlassian ASAP, and an editable raw content-type list. Raw JSON/XML use the shared rich editor with non-blocking parsing warnings. Ctrl+Enter sends the request. Collections support nested folders with distinct collection, folder and request icons, and selected-node create, rename, move, duplicate, export and delete. An opened request shows its collection path and Saved/Unsaved state; Save writes edits back to it, and unsaved changes prompt before switching. Hawk response authentication is not verified. JWT and ASAP signing keys are not saved in exported collections and must be supplied again after import.

HTTP Client has shared, persistent environment, collection, history and OAuth-profile management. Request selects an environment and switches between HTTP, WebSocket and SSE with radio buttons, preserving each draft. One grouped Import/Export pair includes a rich cURL import dialog; Generate code still provides cURL. Request-local Traffic is kept per opened request, records actual redirect hops and retains failed chains separately from Capture. Clear request/response actions do not delete the shared workspace.

The sidebar order is Collection, History, Environment, OAuth 2.0. Environment and OAuth 2.0 list saved setups with management icons on the left and show the selected editor on the right; Collection and History show Request, Traffic and Capture. Environment drafts auto-save as variables change and survive navigation and renaming; secret flags immediately mask values and table copies. Empty request selectors display No environment or No OAuth profile. Shared updates preserve collection/history selections, and Capture has its own inspector with HAR transfer and request replay.

The OAuth tab supports discovery, authorization code with or without PKCE, token exchange, externally supplied refresh tokens and additional request parameters. A dedicated OAuth 2.0 auth type selects a global profile, acquiring or refreshing a shared token before Send; plain Bearer remains separate. Literal OAuth credentials and secret environment values are masked in the workspace file and sealed in the Dev Utils database; tokens and browser cookies are memory-only; variable references persist and exports mask secrets by default. Choose IP, localhost or a locally mapped loopback hostname for the callback. Stop/Restart authorization, Clear OAuth, Copy access token and the local raw OAuth console help diagnose browser and server failures. HTTP/OAuth warning dialogs are optional and off by default; TLS validation stays enabled. HTML previews disable scripts, navigation and external resources. Browser based Cookie authentication reuses the isolated JavaFX helper for redirect-protected APIs, including App Service/Functions Easy Auth, with a safe GET check before the actual request. See the [HTTP Client guide](dev-utils/src/main/resources/docs/utilities/http-client.md) for behavior, limits and the grounded Postman feature comparison.

For browser-SSO-protected identity providers and APIs, the optional **Enable gateway session cookies** checkbox reveals memory-only cookie settings. **Use managed browser login**, directly below it and selected by default, uses the existing issuer field to acquire cookies through interactive SSO/MFA. Uncheck it to enter manual cookies and a cookie path. A comma-separated allowlist of exact HTTPS origins lets the same cookies accompany both OAuth endpoint calls and HTTP Client requests, without adding them to saved requests or exports.

Utility screens use a shared action-icon vocabulary. Primary actions retain a label and an icon; secondary toolbar actions are icon-only, with descriptive tooltips, accessible names and keyboard focus. Copy, paste, open, save, clear, import and export use the same icons throughout the catalog. HTTP Client distinguishes Save (saves into the opened request), Save to collection (folder with an incoming arrow) and Export (outgoing arrow). Notes and Text Suite toolbars wrap on smaller windows, and Color uses the shared output editor for copying and saving color formats. Empty output and note screens provide guidance without inserting placeholder text into saved or copied content.

Editor toolbars wrap when space is limited, keeping every action available in narrow side-by-side editors and at increased UI zoom.

Use the return-arrow beside text output to reuse it as input; reversible utilities also switch direction and run the reverse operation. The HTTP Client Environment and OAuth 2.0 tabs provide create, save, rename, clone and delete controls. OAuth callback ports can change on each run or remain fixed, including an automatically chosen port reused until cleared; configuration starts with 60% of the split space. Key dialogs show public-key controls and Use Key Pair only for asymmetric selections. Image previews and loaded images offer fit, actual size, zoom in/out and raw-image clipboard copy; image comparisons zoom both sides together. Public/private key, Base64, data URI and raw-image copy buttons use distinct variants of the shared copy icon.

The icon treatment follows [icon usability guidance](https://www.nngroup.com/articles/icon-usability/) and the existing [FlatLaf toolbar-button style](https://www.formdev.com/flatlaf/components/button/).

## Certificate and keystore capabilities

These features are distributed among Certificate and PKI Tools, Keystore, Key Generator, Parameter Export, and the crypto utilities. They are not complete replacements for OpenSSL or keytool.

| Capability | Coverage and limitations |
|---|---|
| Certificate export | PEM or DER; certificate chains are exported as PEM. |
| Keystore migration | Copies individual entries or keystores between supported JKS and PKCS#12 stores. |
| Password import | Stores passwords as secret entries in PKCS#12, not JKS. |
| Entry listing | Lists aliases, dates and entry types, with optional chains and PEM. |
| Standalone inspection | Inspects certificates, CSRs and CRLs and can fetch a remote TLS certificate. |
| Security audit | Reports the current JVM's TLS settings, security properties and warnings; it is not an audit of every installed runtime. |
| Password and entry management | Changes store or key passwords and deletes or renames entries. |
| Key generation | Generates RSA, EC, DSA, Ed25519, Ed448, X25519 and X448 keys, with supported encrypted output. |
| Algorithm-specific operations | Includes key conversion and RSA, EC and DSA consistency checks. Parameter Export supports standard FFDHE groups, P-256/P-384/P-521 and DSA 2048/256; arbitrary OpenSSL parameter generation is not supported. |
| PKCS#8 | Supports PKCS#8 and selected traditional PEM key formats; not every OpenSSL format and encryption option is available. |
| CSR and self-signed certificates | Key Generator can create a CSR or self-signed certificate; Certificate and PKI Tools can inspect and verify CSRs. |
| Certificate display and signing | Inspects certificates, converts PEM/DER, and signs CSRs. |
| Stateful CA | Supports issuance records, serial allocation, revocation and CRL generation using the application's ledger and policies, not the full OpenSSL CA configuration and index format. |
| Trust chain verification | Validates certificate chains against supplied trust material. |
| CRL, OCSP and rehash | Supports CRL inspection, OCSP queries and hash-directory rehash. |
| PKCS#12 | Creates bundles, inspects bags and extracts keys and certificates. |
| PKCS#7 | Creates and extracts certificate and CRL containers. |
| Store inspection | Inspects PKCS#12 bags and supported URI stores; URI schemes are limited to `file`, `http` and `https`. |

## Download

Download the files from the GitHub release named `Dev Utils <version>` on the [releases page](https://github.com/siddhivinayak-sk/dev-utils/releases). Release tags are named `dev-utils-v<version>`.

Every file is named `dev-utils-<version>-<platform>.<extension>`. Each platform has one portable archive, which runs after extraction, and two native installers. The release also contains one checksum file, `dev-utils-<version>-SHA256SUMS.txt`, that covers every file.

The table uses version `1.5.0` as an example.

| Platform | Portable archive | Native installers | Supported OS versions (Java 25 runtime) |
|---|---|---|---|
| `windows-x64` | `dev-utils-1.5.0-windows-x64.zip` | `dev-utils-1.5.0-windows-x64.msi`, `dev-utils-1.5.0-windows-x64.exe` | Windows 11; Windows Server 2016, 2019, 2022, 2025 |
| `macos-x64` (Intel) | `dev-utils-1.5.0-macos-x64.zip` | `dev-utils-1.5.0-macos-x64.dmg`, `dev-utils-1.5.0-macos-x64.pkg` | macOS 15 ¹ |
| `macos-arm64` (Apple silicon) | `dev-utils-1.5.0-macos-arm64.zip` | `dev-utils-1.5.0-macos-arm64.dmg`, `dev-utils-1.5.0-macos-arm64.pkg` | macOS 15 ¹, macOS 26 |
| `linux-x64` | `dev-utils-1.5.0-linux-x64.tar.gz` | `dev-utils-1.5.0-linux-x64.deb`, `dev-utils-1.5.0-linux-x64.rpm` | Ubuntu 24.04 LTS, 26.04 LTS; RHEL 8, 9, 10; Oracle Linux 8, 9, 10; SLES 15, 16 ² |
| `linux-arm64` | `dev-utils-1.5.0-linux-arm64.tar.gz` | `dev-utils-1.5.0-linux-arm64.deb`, `dev-utils-1.5.0-linux-arm64.rpm` | RHEL 8, 9, 10; Oracle Linux 8, 9, 10 ²; built and smoke-tested on Ubuntu 24.04 |

The OS versions come from the [Oracle JDK 25 Certified System Configurations](https://www.oracle.com/java/technologies/javase/products-doc-jdk25certconfig.html). Dev Utils bundles an OpenJDK 25 runtime (Eclipse Temurin in release builds), so other recent versions of these systems usually work but are not certified.

1. Oracle certifies macOS 15 up to 15.6 and marks macOS 14 as no longer supported. On macOS 26, Oracle certifies Apple silicon only.
2. Linux needs glibc 2.28 or newer, because the bundled DuckDB library requires it ([DuckDB requirements](https://duckdb.org/docs/2.0/operations_manual/installing_duckdb/requirements.html)). musl-based distributions such as Alpine are not supported. Oracle lists only XWayland mode (no native Wayland) for recent distributions; Swing applications use XWayland automatically on a Wayland desktop.

There is no `windows-arm64` package. See [Platform support notes](#platform-support-notes).

### Pre-release versions

A pre-release such as `1.5.0-rc.1` keeps its full version in every file name (`dev-utils-1.5.0-rc.1-linux-x64.deb`). Inside the packages the version is mapped to what each format accepts:

| Format | Package version for `1.5.0-rc.1` |
|---|---|
| DEB, RPM | `1.5.0~rc.1` (sorts before `1.5.0`, so the final release upgrades it) |
| MSI, EXE, DMG, PKG | `1.5.0` (these formats accept numbers only) |
| zip, tar.gz | `1.5.0-rc.1` |

Because MSI, EXE, DMG, and PKG see the same number for a pre-release and its final release, uninstall a pre-release before you install the final release of the same number if the installer does not replace it.

## Verify the download

Download `dev-utils-<version>-SHA256SUMS.txt` into the folder that holds the file you downloaded, then run the command for your system in that folder. Each line of the checksum file has the format `<sha256>  <file name>`, as written by `sha256sum`.

**Linux**

```sh
sha256sum -c --ignore-missing dev-utils-1.5.0-SHA256SUMS.txt
```

**macOS**

```sh
shasum -a 256 -c --ignore-missing dev-utils-1.5.0-SHA256SUMS.txt
```

If your `shasum` does not accept `--ignore-missing`, check only the line of your file:

```sh
grep ' dev-utils-1.5.0-macos-arm64.dmg$' dev-utils-1.5.0-SHA256SUMS.txt | shasum -a 256 -c
```

Both commands print `<file name>: OK` when the file is intact.

**Windows (PowerShell)**

```powershell
$file = "dev-utils-1.5.0-windows-x64.msi"
$expected = (Select-String -Path dev-utils-1.5.0-SHA256SUMS.txt -SimpleMatch "  $file").Line.Split(' ')[0]
$actual = (Get-FileHash -Algorithm SHA256 $file).Hash.ToLower()
if ($actual -eq $expected) { "OK: $file" } else { "MISMATCH: $file" }
```

`Get-FileHash -Algorithm SHA256 <file>` alone prints the digest in upper case; compare it with the line in the checksum file, ignoring case.

Local builds write a per-platform checksum file, `dev-utils/build/dist/dev-utils-<version>-<platform>.sha256`, in the same format. The same commands work with that file from `dev-utils/build/dist`, and there `sha256sum -c` and `shasum -a 256 -c` work without `--ignore-missing`. Manual workflow runs also include the per-platform file in each `dev-utils-<platform>` workflow artifact.

## Install and start

Choose one download per machine: the portable archive needs no installation, and the native installers add Dev Utils to the operating system menus. A newer installer replaces an older installation. Your settings and session are kept, because they live in the [user data directory](#uninstall-and-user-data), outside the installation.

The current releases are not code-signed, so Windows and macOS warn on first use. [Opening unsigned downloads](#opening-unsigned-downloads) lists the steps for each file type.

### Windows

The MSI and EXE installers install Dev Utils **for the current user only, without administrator rights**. The default installation directory is `%LocalAppData%\Dev Utils` (for example `C:\Users\<you>\AppData\Local\Dev Utils`). Both installers install the same product with the same upgrade code, so use either one.

**MSI or EXE installer**

1. Double-click `dev-utils-<version>-windows-x64.msi` or `dev-utils-<version>-windows-x64.exe`.
2. Optionally change the installation directory, and choose whether to create a desktop shortcut.
3. Finish the installer, then start **Dev Utils** from the Start menu (group **Dev Utils**) or the desktop shortcut.

**Portable archive**

1. Right-click `dev-utils-<version>-windows-x64.zip` > **Properties**, select **Unblock**, and click **OK** (see [SmartScreen](#windows-smartscreen)).
2. Extract the archive, for example with right-click > **Extract All**. It contains one folder, `dev-utils-<version>-windows-x64`.
3. Double-click `Dev Utils.exe` in that folder.

The folder also contains `dev-utils-console.exe`. It is the same application with a console window that shows standard output and error, which helps when you diagnose start-up problems or use the [command-line options](#command-line-options).

### macOS

Pick the download that matches your Mac: `macos-arm64` for Apple silicon, `macos-x64` for Intel. Apple menu > **About This Mac** shows the chip.

**DMG**

1. Double-click `dev-utils-<version>-macos-<arch>.dmg`.
2. Drag **Dev Utils** onto the **Applications** folder in the window that opens, then eject the disk image.
3. Start **Dev Utils** from Applications or Launchpad. On first start, follow [Gatekeeper](#macos-gatekeeper).

**PKG**

1. Double-click `dev-utils-<version>-macos-<arch>.pkg`. If macOS blocks the installer, follow [Gatekeeper](#macos-gatekeeper) and open it again.
2. Follow the installer. It installs `Dev Utils.app` into `/Applications` and may ask for an administrator password.
3. Start **Dev Utils** from Applications or Launchpad.

**Portable archive**

1. Double-click `dev-utils-<version>-macos-<arch>.zip` to extract it. It contains the folder `dev-utils-<version>-macos-<arch>` with `Dev Utils.app` inside.
2. Optionally move `Dev Utils.app` to `/Applications`.
3. Remove the quarantine flag, then double-click the app:

   ```sh
   xattr -dr com.apple.quarantine "dev-utils-1.5.0-macos-arm64/Dev Utils.app"
   ```

### Linux

The DEB and RPM packages install Dev Utils into `/opt/dev-utils` and add a **Dev Utils** entry with the application icon to the desktop menu under **Development**. Installing a package needs `sudo`.

**DEB (Debian, Ubuntu)**

```sh
sudo apt install ./dev-utils-1.5.0-linux-x64.deb
```

**RPM (Fedora, RHEL, Oracle Linux, SUSE)**

```sh
sudo dnf install ./dev-utils-1.5.0-linux-x64.rpm
# SUSE: sudo zypper install ./dev-utils-1.5.0-linux-x64.rpm
```

The RPM is not GPG-signed. If your package manager refuses it for that reason, add `--nogpgcheck` (dnf) or `--allow-unsigned-rpm` (zypper).

Start Dev Utils from the desktop menu, or from a terminal:

```sh
"/opt/dev-utils/bin/Dev Utils"
```

**Portable archive**

```sh
tar -xzf dev-utils-1.5.0-linux-x64.tar.gz
"./dev-utils-1.5.0-linux-x64/bin/Dev Utils"
```

The portable archive adds no menu entry. You can move the extracted folder anywhere; it needs no root rights.

### Launcher locations

| | Installed | Portable archive (inside the extracted folder) |
|---|---|---|
| Windows | `%LocalAppData%\Dev Utils\Dev Utils.exe`, `dev-utils-console.exe` | `Dev Utils.exe`, `dev-utils-console.exe` |
| macOS | `/Applications/Dev Utils.app/Contents/MacOS/Dev Utils` | `Dev Utils.app/Contents/MacOS/Dev Utils` |
| Linux | `/opt/dev-utils/bin/Dev Utils` | `bin/Dev Utils` |

### Startup splash screen

A splash screen with the application name and version appears as soon as you start the launcher and closes right before the main window opens, so you do not need to click again while the application loads. It is the JVM native splash (`-splash:$APPDIR/splash.png` in the launcher configuration, plus `splash@2x.png` for high-DPI displays), which paints before the application classes load. The shaded JAR shows the same image through the `SplashScreen-Image` manifest entry when started with `java -jar`. The splash is also closed when start-up fails, and `--version`, `--smoke-test`, and a missing display never depend on it. `./gradlew :dev-utils:generateSplashImage` renders the images into `dev-utils/build/generated/splash`.

## Opening unsigned downloads

Dev Utils releases are unsigned until code signing is set up (see [Signing](#optional-code-signing-and-notarization)). Verify the [checksum](#verify-the-download) first, then use the steps below.

### Windows SmartScreen

Windows marks downloaded files, and SmartScreen shows **Windows protected your PC** when you open an unsigned EXE or MSI, or an app extracted from a downloaded zip.

| Download | What to do |
|---|---|
| EXE installer | In the SmartScreen dialog, click **More info**, then **Run anyway**. |
| MSI installer | Same as the EXE: **More info** > **Run anyway**. |
| Portable zip | Before extracting, right-click the zip > **Properties** > select **Unblock** > **OK**. The extracted files then open without a prompt. If you already extracted it, unblock the files in PowerShell: `Get-ChildItem -Recurse .\dev-utils-1.5.0-windows-x64 \| Unblock-File`, or click **More info** > **Run anyway** when `Dev Utils.exe` starts. |

If **Smart App Control** is on (Windows 11), it blocks unsigned apps and offers no per-app exception ([Microsoft FAQ](https://support.microsoft.com/en-us/windows/smart-app-control-frequently-asked-questions-285ea03d-fa88-4d56-882e-6698afdb7003)). In that case wait for a signed release, or run Dev Utils from the shaded JAR.

### macOS Gatekeeper

macOS blocks apps and installers that are not notarized by Apple. On macOS 15 and later, the Control-click (right-click) > **Open** shortcut no longer bypasses this check; you approve the app in System Settings instead ([Apple support](https://support.apple.com/guide/mac-help/open-a-mac-app-from-an-unknown-developer-mh40616/mac)).

1. Open the app or installer once. macOS reports that it cannot verify it. Click **Done**.
2. Open **System Settings** > **Privacy & Security**, scroll to **Security**, and click **Open Anyway** next to the Dev Utils message.
3. Confirm with your password or Touch ID, then click **Open** in the next dialog.

On macOS 14 and earlier, Control-click the app or installer and choose **Open**, then **Open** again.

| Download | What to do |
|---|---|
| DMG | Drag the app to Applications, then apply the steps above to `Dev Utils.app` on first start. |
| PKG | Apply the steps above to the `.pkg` file, then run the installer. If the installed app is blocked at first start, apply the steps to the app too. |
| Portable zip | Run `xattr -dr com.apple.quarantine "<folder>/Dev Utils.app"` after extracting, or apply the steps above on first start. |

Instead of the System Settings steps you can remove the quarantine flag from any download in Terminal: `xattr -dr com.apple.quarantine <file or app>`.

## Uninstall and user data

### Uninstall

| System | Download | How to uninstall |
|---|---|---|
| Windows | MSI or EXE | **Settings** > **Apps** > **Installed apps** > **Dev Utils** > **Uninstall** (or Control Panel > **Programs and Features**). |
| Windows | Portable zip | Delete the extracted folder. |
| macOS | DMG, PKG, or zip | Quit Dev Utils and move `Dev Utils.app` to the Trash. For the PKG you can also delete the installer receipt: find it with `pkgutil --pkgs \| grep -i devutils` and remove it with `sudo pkgutil --forget <id>`. |
| Linux | DEB | `sudo apt remove dev-utils` |
| Linux | RPM | `sudo dnf remove dev-utils` (SUSE: `sudo zypper remove dev-utils`) |
| Linux | Portable tar.gz | Delete the extracted folder. |

Uninstalling removes the application files and the menu entries the installer created.

### User data directory

Dev Utils keeps its configuration database (`cryptographic_utils.duckdb`), saved session, and logs (`logs/`) in the user data directory, outside the installation:

| System | Location |
|---|---|
| Windows | `%USERPROFILE%\.cryptographic_utils` (a hidden folder) |
| macOS, Linux | `~/.cryptographic_utils` (readable by the owner only) |

Installing, upgrading, and uninstalling leave this directory unchanged. The packaged application and the shaded JAR share it, so your settings carry over between them. To remove your data as well, delete the directory after uninstalling. This deletes all saved settings and sessions:

```sh
rm -rf ~/.cryptographic_utils                                     # macOS, Linux
```

```powershell
Remove-Item -Recurse -Force "$env:USERPROFILE\.cryptographic_utils"   # Windows
```

If Dev Utils fails to start, it shows an error dialog and writes the cause to the log files in `logs/`.

## Platform support notes

- **macOS on Intel (`macos-x64`) is supported for a limited time.** DuckDB, which stores the configuration, only partially supports Intel Macs in version 2.0, and DuckDB 2.1 drops them ([DuckDB requirements](https://duckdb.org/docs/2.0/operations_manual/installing_duckdb/requirements.html)). The GitHub `macos-15-intel` runner that builds this package is available until August 2027 ([announcement](https://github.com/actions/runner-images/issues/13045)). When Dev Utils moves to DuckDB 2.1 or the runner is retired, whichever comes first, `macos-x64` packages stop. The last `macos-x64` release keeps working, but receives no updates.
- **Windows on Arm (`windows-arm64`) has no native package**, because the WebP image library (webp-imageio 0.9.0) has no Windows arm64 build. Install the `windows-x64` package instead; Windows 11 on Arm runs it through its built-in x64 emulation. Windows 10 on Arm emulates only 32-bit x86 apps and cannot run it ([Microsoft: how emulation works on Arm](https://learn.microsoft.com/en-us/windows/arm/apps-on-arm-x86-emulation)).
- **WebP fallback.** If the WebP native library cannot load at run time (for example when the temporary directory does not allow running files), Dev Utils still reads WebP images through a pure-Java reader, removes WebP from the image converter's target formats, and records the cause in the log.
- **Configuration store fallback.** If the DuckDB native library cannot load, Dev Utils shows an error notice and keeps running the utilities that do not need saved configuration.

## Command-line options

The launcher passes its arguments to the application unchanged. Dev Utils accepts no argument (start the window) or exactly one option:

| Option | Effect |
|---|---|
| `--version` | Prints one line and exits with code 0 without opening a window. |
| `--smoke-test` | Initializes the application without opening a window and exits with a status code. |

Any other argument, or more than one option, prints the problem and `Usage: dev-utils [--version | --smoke-test]` to standard error and exits with code 64.

On Windows use `dev-utils-console.exe` for these options, because `Dev Utils.exe` has no console to print to.

```sh
"/opt/dev-utils/bin/Dev Utils" --version                                  # Linux
"/Applications/Dev Utils.app/Contents/MacOS/Dev Utils" --version          # macOS
```

```powershell
& "$env:LOCALAPPDATA\Dev Utils\dev-utils-console.exe" --version             # Windows
```

The output has the format `Dev Utils <version> (Java <runtime version>, <OS name> <CPU architecture>)`, for example:

```text
Dev Utils 1.5.0 (Java 25.0.1+8-LTS, Linux amd64)
```

### Smoke test

`--smoke-test` checks what packaging can break: it installs the look and feel, loads the message bundles, icons, and syntax-highlighting themes, opens the configuration store, runs a DuckDB query, and checks the WebP native library. It opens no window, but Swing still needs a display, so on a Linux machine without one run it under `xvfb-run -a`.

By default the smoke test uses the real user data directory. Set `DEV_UTILS_DATA_DIR` to run it against a separate directory; this variable applies only to `--smoke-test`, not to normal starts.

```sh
DEV_UTILS_DATA_DIR="$(mktemp -d)" xvfb-run -a "/opt/dev-utils/bin/Dev Utils" --smoke-test; echo "exit=$?"
```

```powershell
$env:DEV_UTILS_DATA_DIR = Join-Path $env:TEMP "dev-utils-smoke"
& "$env:LOCALAPPDATA\Dev Utils\dev-utils-console.exe" --smoke-test; "exit=$LASTEXITCODE"
Remove-Item Env:DEV_UTILS_DATA_DIR
```

On failure it prints `step=<name> cause=<exception>: <message>` to standard error. The steps are `look-and-feel`, `resources`, `configuration-store`, `duckdb-native`, and `webp-native`.

| Exit code | Meaning |
|---|---|
| 0 | All steps passed. |
| 2 | No display is available (headless). |
| 3 | The configuration database is locked by another running Dev Utils. |
| 4 | The configuration database is corrupt. |
| 5 | The configuration database could not be opened, including when the DuckDB native library is unavailable, or the DuckDB probe query failed. |
| 70 | Another step failed (for example look and feel, resources, or the WebP native library). |

## Run from source or from the shaded JAR

All Gradle commands below run in the `crypto-utils` directory. Use `./gradlew` on macOS and Linux and `.\gradlew.bat` on Windows.

### Prerequisites

- A JDK 17 or newer to run Gradle 9.9.2 (the wrapper downloads Gradle itself).
- The Java 25 toolchain (`jdkToolchainVersion=25` in `gradle.properties`). Gradle uses an installed JDK 25 when it finds one and otherwise downloads one through the Foojay toolchain resolver. You do not need to set `JAVA_HOME` to JDK 25.

### From source

The `:dev-utils` module has no Gradle `run` task. Run it from your IDE or from a packaged App_Image:

- **IDE (IntelliJ IDEA)**: open the `crypto-utils` directory as a Gradle project, set the project SDK to JDK 25, and run `com.sk.devutils.app.MainKt` (the `main` function in `dev-utils/src/main/kotlin/com/sk/devutils/app/Main.kt`) with the class path of the `dev-utils` module's `main` source set. Add the VM option `--enable-native-access=ALL-UNNAMED` to avoid JDK native-access warnings from DuckDB and webp-imageio. Add `--version` or `--smoke-test` as program arguments to try the options.
- **App_Image**: `./gradlew :dev-utils:appImage` builds the self-contained application from the current sources into `dev-utils/build/jpackage/` (`Dev Utils/` on Windows and Linux, `Dev Utils.app` on macOS). Start the launcher listed in [Launcher locations](#launcher-locations), relative to that directory.

### From the shaded JAR

The shaded JAR contains the application and all libraries but no Java runtime, so it needs Java 25 installed.

```sh
./gradlew :dev-utils:shadowJar          # also built by ./gradlew build
java --enable-native-access=ALL-UNNAMED -jar dev-utils/build/libs/dev-utils-1.5.0.jar
java --enable-native-access=ALL-UNNAMED -jar dev-utils/build/libs/dev-utils-1.5.0.jar --version
DEV_UTILS_DATA_DIR="$(mktemp -d)" java --enable-native-access=ALL-UNNAMED -jar dev-utils/build/libs/dev-utils-1.5.0.jar --smoke-test
```

Without `--enable-native-access=ALL-UNNAMED` the JAR still runs, but the JDK prints native-access warnings when DuckDB and webp-imageio load their libraries. The packaged launchers pass this option already (`jpackageJavaOptions` in `gradle.properties`).

The default DuckDB JAR has no macOS x64 library. When Gradle runs on an Intel Mac, `crypto-core` adds the DuckDB `macos_amd64` JAR to the runtime class path, so the tests, the IDE run, and a shaded JAR built on that Mac open the configuration store. A shaded JAR built on another platform and started on an Intel Mac cannot open the store: Dev Utils then shows an error notice and runs the other utilities, and `--smoke-test` exits with code 5. The `macos-x64` packages and `appImage` use the DuckDB `macos_amd64` JAR and are not affected.

`./gradlew :dev-utils:shadedJarLaunchTest` starts the shaded JAR with `--version` and `--smoke-test` in a child JVM as an automated check.

### Opt-in gateway browser proof of concept

HTTP Client offers **Use managed browser login**, selected by default directly below the default-off **Enable gateway session cookies** checkbox. Enable gateway cookies, enter a trusted HTTPS issuer or discovery URL in the existing issuer field, and list its origin in the gateway origins. Complete SSO/MFA in the isolated JavaFX helper when prompted; the utility imports/verifies gateway cookies before OAuth actions and Send. No second login URL, manual cookies or manual cookie path are required in managed mode. Uncheck managed login to re-enable manual cookies/path. The production feature needs neither Playwright nor browser downloads. See the [HTTP Client guide](dev-utils/src/main/resources/docs/utilities/http-client.md#optional-managed-browser-gateway-login) for scoping, cancellation and limitations. Packaged runtimes retain `bin/java` to launch the separate-JVM helper.

`.\gradlew.bat :dev-utils:gatewayBrowserPoc -PgatewayPocUrl=https://your-idp.example/realm/.well-known/openid-configuration` compares a visible, isolated Playwright/installed Microsoft Edge session with JavaFX WebView. Complete sign-in/MFA yourself in each window; the JavaFX test opens after the Edge test. The PoC imports only `_oauth2_proxy` session cookies and numbered chunks into memory and checks discovery plus empty token/introspection requests using Java's HTTP client. It never requests client credentials, obtains tokens, or includes cookie values in logs/reports. TLS validation stays enabled. Results are sanitized in `dev-utils/build/browser-poc/results.json`; override with `-PgatewayPocReport=<path>`.

The PoC source set and Playwright dependency are excluded from normal builds, tests and application JARs. It requires installed Microsoft Edge, does not download browsers, uses no existing browser profile, and has a five-minute login timeout and a cancellation button. JavaFX uses an isolated, temporary local-storage directory beside the report (`temporaryFxDirectory`); delete that directory after closing the PoC, since browser local storage can contain authentication state. This is a feasibility harness, not the production login integration. `:dev-utils:prepareGatewayBrowserPoc` compiles it and writes an explicit IDE/debug classpath to `dev-utils/build/browser-poc/classpath.txt`, plus a manifest-only `classpath.jar` that can be used as the classpath to avoid Windows command-length limits.

Live PoC tenant result: JavaFX completed interactive Entra sign-in and captured both Secure/HttpOnly gateway cookie chunks. Native Java discovery changed from 302 without cookies to 200 JSON with them; empty token and introspection requests changed from 302 to OAuth JSON errors (400 `invalid_request` and 401 `invalid_client`). This proves gateway-cookie collection and replay, not token issuance. Installed Edge opened but closed during sign-in with Playwright `TargetClosedError`; its cause and feasibility remain unresolved. JavaFX is therefore the demonstrated candidate for this tenant, not a guarantee for all enterprise policies.

### Performance baseline

Run `./gradlew :dev-utils:performanceBaseline` to measure synthetic catalog filtering, session persistence, note lookup and search, text comparison, PDF extraction, duplicate-file scanning, and copying generated examples. PDF measurements include runs with and without an extra validation pass. The database workloads use in-memory and temporary disk-backed databases. The task reports warm-run p50 and p95 timings without enforcing thresholds. For duplicate-file scanning, it also reports current-thread allocated bytes when supported by the JVM; this is not peak memory usage. Compare repeated runs on the same machine; it does not measure application startup or real-display rendering.

## Build the packages locally

`jpackage` cannot cross-compile, so each machine builds only the packages of its own operating system and CPU architecture (the host platform). The build fails with the list of supported platforms on any other host, for example Windows on Arm. All outputs go to `dev-utils/build/dist`.

### Tools per operating system

The build uses the `jlink` and `jpackage` tools of the Java 25 toolchain resolved by Gradle, independent of the Java that runs Gradle. Each installer task checks its external tools first and fails with the missing tool's name and install command.

| Host | Needed for | Tools and install commands |
|---|---|---|
| Windows | MSI, EXE | WiX 5 CLI `5.0.2` (`wixCliVersion`) with the Util and UI extensions. Install the [.NET SDK](https://dotnet.microsoft.com/download), then: `dotnet tool install --global wix --version 5.0.2` and `wix extension add -g WixToolset.Util.wixext/5.0.2 WixToolset.UI.wixext/5.0.2`. Gradle also finds `wix.exe` in `%USERPROFILE%\.dotnet\tools` when it is not on `PATH`. WiX v3 (`candle` and `light`) from [wixtoolset.org](https://wixtoolset.org) works as well. |
| Windows | Signing only | `signtool.exe` from the Windows SDK. |
| macOS | DMG, PKG | Nothing extra: `hdiutil`, `pkgbuild`, and `productbuild` ship with macOS. |
| macOS | Signing and notarization | Xcode command-line tools (`xcode-select --install`) for `codesign`, `xcrun notarytool`, and `xcrun stapler`. |
| Linux | DEB | `fakeroot` and `dpkg-deb`: `sudo apt-get install fakeroot dpkg` |
| Linux | RPM | `rpmbuild`: `sudo apt-get install rpm` (Debian, Ubuntu) or `sudo dnf install rpm-build` (Fedora, RHEL) |
| Linux | `verifyPackage` without a display | `xvfb-run`: `sudo apt-get install xvfb` |

On Ubuntu, one command installs everything the release pipeline uses: `sudo apt-get install fakeroot rpm xvfb`.

### Gradle tasks

Run each task as `./gradlew :dev-utils:<task>`.

| Task | Output or effect |
|---|---|
| `checkPackagingEnvironment` | Validates the host platform, `appVersion`, and toolchain, and prints the packaging settings. |
| `prepareAppClasspath` | Copies the application JAR and its libraries to `build/jpackage-input`, replacing the DuckDB JAR with the one for the host platform only. |
| `suggestModules` | Runs `jdeps` over the class path and reports the Java modules it uses compared with `build-logic/src/main/resources/required-modules.txt` (report in `build/reports/suggest-modules.txt`). Update that file when the report shows missing modules. |
| `jlinkRuntime` | Builds the trimmed Java 25 runtime in `build/runtime`. |
| `appImage` | Builds the App_Image in `build/jpackage` (launcher, runtime, class path, icon, and `legal/` notices). |
| `verifyPackage` | Checks the App_Image contents and runtime modules, runs the launcher with `--smoke-test` (90-second timeout, temporary data directory, `xvfb-run -a` on Linux without `DISPLAY`) and checks the `--version` output. |
| `portableArchive` | `build/dist/dev-utils-<version>-<platform>.zip` (Windows, macOS) or `.tar.gz` (Linux). |
| `msiInstaller`, `exeInstaller` | Windows only: `build/dist/dev-utils-<version>-windows-x64.msi` and `.exe`. |
| `dmgInstaller`, `pkgInstaller` | macOS only: `build/dist/dev-utils-<version>-macos-<arch>.dmg` and `.pkg`. |
| `debInstaller`, `rpmInstaller` | Linux only: `build/dist/dev-utils-<version>-linux-<arch>.deb` and `.rpm`. |
| `nativeInstallers` | Both installers of the host platform. |
| `checksums` | `build/dist/dev-utils-<version>-<platform>.sha256` for the artifacts already in `build/dist`. |
| `packageAll` | The portable archive and both installers, followed by `checksums`. |
| `generateIconSet` | Regenerates `packaging/icons/devutils.ico`, `.icns`, `.png` and the window icon from `packaging/icons/devutils-source.png` (see `packaging/icons/README.md`). |
| `renderPlaceholderIcon` | Renders the placeholder source icon to `build/icons/devutils-source.png`. |
| `checkReleaseTag` | Release pipeline: fails when `-PreleaseTag=dev-utils-v<version>` does not match `appVersion`. |
| `combineChecksums` | Release pipeline: merges the per-platform `.sha256` files in `-PchecksumsDir=<dir>` into `dev-utils-<version>-SHA256SUMS.txt` after re-hashing every artifact. |

Typical commands:

```sh
./gradlew build                                        # tests and the shaded JAR
./gradlew :dev-utils:packageAll :dev-utils:verifyPackage   # every package of this host, then verify
./gradlew :dev-utils:portableArchive                   # only the portable archive
./gradlew -p build-logic test                          # unit and property tests of the packaging logic
./gradlew -p build-logic functionalTest                # Gradle TestKit tests (needs network access)
```

`build`, `test`, `check`, and `shadowJar` do not run any packaging task.

The package metadata (name, vendor, description, copyright, license, homepage, macOS bundle identifier, Windows upgrade code, Linux package name, launcher Java options) and the version are declared once in `gradle.properties` (`appVersion` and the `jpackage*` properties). `appVersion` must have the form `MAJOR.MINOR.PATCH` with an optional `-suffix`, MAJOR at least 1, MAJOR and MINOR at most 255, and PATCH at most 65535; the build stops with an explanation otherwise.

## Publish a release

The workflow `.github/workflows/dev-utils-release.yml` builds, tests, packages, and verifies Dev Utils on one GitHub-hosted runner per platform: `windows-2025`, `macos-15-intel`, `macos-latest`, `ubuntu-24.04`, and `ubuntu-24.04-arm`.

1. Set `appVersion` in `crypto-utils/gradle.properties` (for example `appVersion=1.5.0`), commit, and push.
2. Tag the commit and push the tag:

   ```sh
   git tag dev-utils-v1.5.0
   git push origin dev-utils-v1.5.0
   ```

3. The workflow fails early if the tag version differs from `appVersion`. When every platform job succeeds, it creates the GitHub release `Dev Utils 1.5.0` with every package and `dev-utils-1.5.0-SHA256SUMS.txt`. A version with a pre-release suffix, such as `1.5.0-rc.1`, is published as a GitHub pre-release. If any platform fails, no release is created.

Other triggers:

- **Manual run** (Actions > `dev-utils-release` > **Run workflow**): builds every platform and uploads the files as workflow artifacts named `dev-utils-<platform>`, without a release.
- **Pull request** that changes `crypto-utils/**` or the workflow: builds, tests, and verifies the `linux-x64` App_Image only.

### Optional code signing and notarization

Signing is off by default. Without signing secrets the build prints a notice that the packages are unsigned. To turn signing on, add the secrets below under the repository's **Settings** > **Secrets and variables** > **Actions**; the workflow passes them to the build, so no workflow change is needed. For a local build, set the same names as environment variables before running Gradle. Package file names are the same for signed and unsigned builds.

| Secret | Platform | Value |
|---|---|---|
| `DEVUTILS_WIN_CERT_BASE64` | Windows | Base64 of the code-signing certificate (`.pfx`). Turns Windows signing on. |
| `DEVUTILS_WIN_CERT_PASSWORD` | Windows | Password of the `.pfx` (optional for a passwordless file). |
| `DEVUTILS_WIN_TIMESTAMP_URL` | Windows | RFC 3161 timestamp server (optional, default `http://timestamp.digicert.com`). |
| `DEVUTILS_MAC_APP_IDENTITY` | macOS | Full identity name, for example `Developer ID Application: Your Name (TEAMID)`. Turns macOS signing on for the app and the DMG. |
| `DEVUTILS_MAC_INSTALLER_IDENTITY` | macOS | Full identity name, for example `Developer ID Installer: Your Name (TEAMID)`. Signs the PKG; required for notarization. |
| `DEVUTILS_MAC_KEYCHAIN` | macOS | Keychain that holds the identities (optional). |
| `DEVUTILS_MAC_NOTARY_APPLE_ID` | macOS | Apple ID for notarization. |
| `DEVUTILS_MAC_NOTARY_TEAM_ID` | macOS | Team ID for notarization. |
| `DEVUTILS_MAC_NOTARY_PASSWORD` | macOS | App-specific password for notarization. |
| `DEVUTILS_MAC_CERT_BASE64` | macOS, CI only | Base64 of a `.p12` holding the Developer ID certificates. The workflow imports it into a temporary keychain and uses that keychain unless `DEVUTILS_MAC_KEYCHAIN` is set. |
| `DEVUTILS_MAC_CERT_PASSWORD` | macOS, CI only | Password of that `.p12`. |

- Windows signing signs both launchers, the MSI, and the EXE with `signtool sign /fd SHA256` and the timestamp server.
- macOS signing signs every native library (including those inside JARs), the `.app` with the hardened runtime, the DMG, and the PKG. Notarization needs all three `DEVUTILS_MAC_NOTARY_*` values; the build then submits the DMG and PKG with `xcrun notarytool submit --wait` and staples the ticket.
- The build fails before any tool runs when the values cannot work together, for example a password without a certificate, an incomplete set of notarization values, or notarization without `DEVUTILS_MAC_INSTALLER_IDENTITY`.
- Linux packages are not signed.
- Secret values are never printed; the build masks them in its own output and in signing-tool errors.

To create the Base64 values:

```sh
base64 -i certificate.p12 | tr -d '\n' > certificate.b64      # macOS
gh secret set DEVUTILS_MAC_CERT_BASE64 < certificate.b64
```

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("certificate.pfx")) | Set-Content certificate.b64 -NoNewline
gh secret set DEVUTILS_WIN_CERT_BASE64 --body (Get-Content certificate.b64 -Raw)
```

Delete the `.b64` files afterwards.

## License

Dev Utils is licensed under the [Apache License 2.0](LICENSE), as declared by `jpackageLicense` in `gradle.properties`. See [NOTICE](NOTICE) for attribution and the terms of bundled third-party libraries.

Every package contains the license notices of the bundled Java runtime and of each third-party library in a `legal/` directory:

| Package | Location of `legal/` |
|---|---|
| Windows | `Dev Utils\legal\` (installed: `%LocalAppData%\Dev Utils\legal\`) |
| macOS | `Dev Utils.app/Contents/legal/` |
| Linux | `lib/legal/` (installed: `/opt/dev-utils/lib/legal/`) |

It holds `runtime/` (the Java runtime notices, one directory per module), `third-party-licenses.properties` (the library list that the About dialog shows), and `third-party/<library>/` (the `LICENSE` and `NOTICE` files of each library JAR). The About dialog lists the third-party libraries and shows the Dev Utils version and the Java runtime version. It also names the author and links to the [source repository](https://github.com/siddhivinayak-sk/dev-utils) and to its [issue tracker](https://github.com/siddhivinayak-sk/dev-utils/issues), so you can report a problem. Each link opens in your default browser, and a **Copy** button copies the address when no browser can be opened.

---

## Support This Project

If you find this project useful, consider supporting my open-source work through [GitHub Sponsors](https://github.com/sponsors/siddhivinayak-sk) or by [buying me a coffee](https://buymeacoffee.com/siddhivinayak.sk). Your support is greatly appreciated! ☕