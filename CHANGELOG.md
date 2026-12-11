# Changelog

All notable changes to this project are documented in this file.

Versions follow the project scheme `<year>.<major>.<minor>.<patch>` (Tesla-style),
not strict SemVer.

## [2026.1.0] - 2026-12-10

First public release of PartyPad (versionName `2026.1.0`, versionCode `20260100`).

- Grid: flat tiles, 56 dp header, glow without hard edges; grid shrink flow without data loss.
- Editor: L×S layout, 8 colors in a 2×4 grid, a row of five 56 dp buttons, reset confirmation without a Snackbar.
- FLAC/MP3 from SD card and phone memory (SAF-URI resolution via MediaStore).
- Backup export/import (`.ppad`), playback state machine with fade-out, 9 locales.
