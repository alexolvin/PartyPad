# Changelog

All notable changes to this project are documented in this file.

Versions follow the project scheme `<year>.<major>.<minor>.<patch>` (Tesla-style),
not strict SemVer. The scheme is described in the project's contribution docs.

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