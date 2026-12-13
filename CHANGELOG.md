# Changelog

All notable changes to this project are documented in this file.

Versions follow the project scheme `<year>.<major>.<minor>.<patch>` (Tesla-style),
not strict SemVer. The scheme is described in the project's contribution docs.

## [2026.1.2] - 2026-12-13

Patch release: the `.ppad` import fixes (legacy formats, One UI access), the
per-cause error messages, and the tile-editor / settings redesign built from
the owner's design mock.

### Fixed

- Importing a `.ppad` from a Downloads folder on One UI (S20+, Android 13):
  the Downloads provider denied its own MediaStore hop (`SecurityException:
  com.android.providers.downloads has no access to content://media/…`), so a
  file that existed and was readable failed with a generic message. The import
  open now falls back — provider first, then the file's own path (a Downloads
  `raw:` / external-storage `primary:` document id), then its MediaStore
  Files row — before reporting a failure (`PpadBackup.openImportStream`).
- Importing an old `.ppad` (format v1/v2) no longer crashes: missing manifest
  fields fall back to `Tunables` defaults, out-of-range values are clamped,
  and raw IO / `SecurityException` failures are typed as `PpadException`
  instead of escaping the single catch in the settings screen (UX10).
- Rotated tiles (90°/270°): the name caption, the scrim, and the photo layer
  now cover the whole tile — the background stripes and the short scrim at
  rotation are gone; the cover-zoom margin (+6 px per side) also removes the
  anti-aliasing seam (UX7, UX9).
- Opening the editor during playback: Stop now halts the grid clip, and the
  volume slider retargets the clip that is actually playing (UX8).
- `TileGainProcessor` no longer crashes on the first render tick at 0 dB
  (release bug found by the device smoke; the pipeline feeds a shared empty
  buffer and the passthrough branch put it into itself).
- Boundary labels keep tenths of a second (`M:SS.d`) in all 11 locales;
  previously trailing zeros were dropped (ICON1).
- The five playback-card buttons are evenly spread: `Modifier.weight` passed
  into the tooltip-wrapped icon button was silently ignored (DS5).
- Editor nudge and transport buttons are 56 dp — the same height as the
  "Choose" button (UX8).

### Added

- The backup error now names its cause instead of one generic
  «Не удалось прочитать или записать файлы»: no access to the file (pick it
  again), file not found (moved or deleted), or not enough space to write —
  three new strings in all 11 locales; the cause chain is typed by
  `PpadErrorKind` (`NO_ACCESS`, `NOT_FOUND`, `NO_SPACE`).
- The no-access failure offers «Grant access to all files»: all-files access
  on Android 13+ and the legacy dialog below; after the grant the import
  retries automatically, without re-picking the file (UX11).
- The tile editor and settings rebuilt from the design mock: top bar with a
  back arrow and bold title, preview card, 2×5 position grid, 2×4 color
  grid, track field with "Choose", waveform with boundary markers, four
  equal boundary buttons, playback card, and three slider pills showing the
  value inside the thumb (DS5, ICON1, ICON1b).
- The dark tile palette replaced with the mock's saturated colors
  (ΔE2000 = 0.00); the light theme keeps ≥4.5:1 contrast on all 43
  text/background pairs (ICON1, ICON1b).
- Volume range widened to −5…+10 dB in 0.5 dB steps; the gain applies live
  while the clip plays; the sliders no longer draw a filled track (UX7,
  ICON1b).
- The launcher icon rebuilt from the owner's raster kit — the adaptive
  layers are byte-identical to the kit files (ICON1).
- `UX11ImportOpenJvmTest` (8) and `UX11StorageAccessJvmTest` (4): host-JVM
  tests for the fallback chain, the typed causes, and the storage-access
  branches (Robolectric).

## [2026.1.1] - 2026-12-11

Patch release: the same feature set as the unreleased snapshot, without monetization
and with optional signing configuration (a checkout without a local keystore builds
too).

### Removed

- Monetization: AdMob, tips, and Google Play Billing (and the `BILLING` permission).

### Added

- Five owner-provided 1440×3120 WebP backgrounds for the main screen (credits in [NOTICE](NOTICE)).
- In-app feedback composer with a pre-filled template (version, Android version, device model, language).

### Changed

- Settings screen redesigned: grouped cards, uppercase group labels, 56 dp rows, both themes.
- Grid is edge-to-edge; the bottom inset accounts for the navigation bar and the rounded corner.
- Feedback link reworded to "Suggest an improvement!" in all 11 locales.
- Launcher icon refreshed (scale, concentric rings, confetti from the design sources).
- The settings about line now shows the license (GPL-3.0).

### Fixed

- Crop preview in the tile editor now matches the tile (ContentScale.Crop instead of Fit).

## [2026.1.0] - 2026-12-10

First public release of PartyPad (versionName `2026.1.0`, versionCode `20260100`).

- Grid: flat tiles, 56 dp header, glow without hard edges; grid shrink flow without data loss.
- Editor: L×S layout, 8 colors in a 2×4 grid, a row of five 56 dp buttons, reset confirmation without a Snackbar.
- FLAC/MP3 from SD card and phone memory (SAF-URI resolution via MediaStore).
- Backup export/import (`.ppad`), playback state machine with fade-out, 9 locales.