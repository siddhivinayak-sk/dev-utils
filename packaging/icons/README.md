# App_Icon_Set

All icons here derive from one source image, `devutils-source.png` (1024×1024, RGBA, transparent corners).

| File | Used for | Content |
|------|----------|---------|
| `devutils-source.png` | source | 1024×1024 PNG |
| `devutils.ico` | Windows launcher and installers | PNG-embedded ICO: 16, 24, 32, 48, 64, 128, 256 px |
| `devutils.icns` | macOS app bundle and installers | PNG-embedded ICNS: `ic07` 128, `ic08` 256, `ic09` 512, `ic10` 1024 px |
| `devutils.png` | Linux launcher and desktop entry | 512×512 PNG |

The 512 px Linux size matches the largest `hicolor` desktop-entry size the common Linux desktops request and keeps the file small. The same PNG is copied to `dev-utils/src/main/resources/icons/app/devutils.png`, where the application loads it for the window title bar and the task bar or dock.

## Regenerating

The generated files are committed. After changing `devutils-source.png`, run:

```
./gradlew :dev-utils:generateIconSet
```

This rewrites `devutils.ico`, `devutils.icns`, `devutils.png`, and the window-icon resource. It is a manual task and is not part of `build`.

## Placeholder artwork

The current source image is a placeholder: a rounded square with a blue-to-teal gradient and a white `</>` glyph drawn as strokes, not with a font. `PlaceholderIcon` in `build-logic` (`com.sk.devutils.packaging.model`) renders it. To reproduce it:

```
./gradlew :dev-utils:renderPlaceholderIcon
cp dev-utils/build/icons/devutils-source.png packaging/icons/devutils-source.png
./gradlew :dev-utils:generateIconSet
```

`renderPlaceholderIcon` writes only into the build directory, so it never overwrites real artwork. To replace the placeholder, save the new artwork as `devutils-source.png` (square, at least 1024×1024) and run `generateIconSet`.
