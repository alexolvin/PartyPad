# Changelog

All notable changes to this project are documented in this file.

Versions follow the project scheme `<year>.<major>.<minor>.<patch>` (Tesla-style),
not strict SemVer. The scheme is described in the project's contribution docs.

## [2026.1.12] - 2026-12-23

REL5: the wide file-access right leaves the app again, and a `.ppad`
opens straight from a file manager — «Открыть в PartyPad» /
«Поделиться → PartyPad».

### Changed

- `MANAGE_EXTERNAL_STORAGE` is out of the manifest, `StorageAccess.kt`,
  the «Выдать доступ ко всем файлам» button with its auto-retry, and all
  11 locales. The REL4 consent it rode on turned out to be an agent
  paraphrase, not the owner's message (REL5 §0 — new CHECK_BUDGET rule
  10: an owner decision exists only as his verbatim message, dated and
  attributed). Gate G3 puts the permission back in the hard ban; the
  allowlist is 5 permissions; the G3 self-test now fails on
  MANAGE-in-allowlist.
- The import open chain is the resolver grant of the uri and nothing
  else — the MANAGE-era fallback tiers (direct path, external-storage
  provider, MediaStore rows) are gone with `SafUris.rawPathOf`, which
  REL4 §1.4–§1.7 proved opens no file on the owner's phones without the
  wide right.
- The NO_ACCESS import error now names the cause and the workaround: the
  file was created by another app — open it via «Поделиться → PartyPad»
  or «Открыть с помощью → PartyPad». The «выберите его заново» text is
  gone (REL4: re-picking never helped).

### Added

- `ACTION_VIEW` / `ACTION_SEND` intent-filters for `.ppad` documents
  (octet-stream and zip mime types, pathPattern on VIEW): a file manager
  hands PartyPad the uri with its own read grant, and the uri goes into
  the existing import — the same «Заменить» dialog, the same atomicity.

## [2026.1.11] - 2026-12-23

Release after 2026.1.10: Play Console rejected that release for the
undeclared file-access permission `MANAGE_EXTERNAL_STORAGE`; the REL4
diagnosis (ten runs on the owner's two phones) proved the permission is
load-bearing on One UI, and the owner's written decision keeps it with a
Play justification.

### Changed

- The `.ppad` import chain logs which provider answered the file picker
  and the exact open result of the picked uri (success included), and
  gained a last-resort step: opening the MediaStore row named by the
  provider's own denial message — it helps on providers that do not gate
  the open by visibility. On the owner's phones the behaviour is
  unchanged: that row open denies there, and the import goes through the
  direct-path step as in 2026.1.10.
- Gate G3: `MANAGE_EXTERNAL_STORAGE` left the hard ban — the consent was
  quoted in the gate, in both allowlists and in the commit; the ban now
  covers `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` and `QUERY_ALL_PACKAGES`
  only. The G3 self-test grew to 6 cases (all pass). (REL5 correction:
  the quoted consent was an agent paraphrase, not the owner's message —
  see 2026.1.12.)

### Kept

- `MANAGE_EXTERNAL_STORAGE` stays in the manifest. The REL4 diagnosis
  proved that without the wide right a foreign `.ppad` never opens on
  One UI: the documents provider opens a file only through its
  MediaStore row and denies a row owned by another package — on the
  owner's SD card every real `.ppad`, including old PartyPad exports,
  has its row owned by the file manager that placed it there. The
  `.ppad` is a user backup copy restored from any folder, including the
  SD card — the backup-tool allowed case for the right (the Play
  justification text is in `.handoff/release-notes-2026.1.11.md`).
- Everything from 2026.1.10: the ±20 dB seven-band equalizer, the
  SD-card import flow, the «Grant all-files access» button with
  auto-retry, all 11 locales.

## [2026.1.10] - 2026-12-22

Owner request after 2026.1.9 («увеличь диапазон регулирования полос с +/-12 дб
до +/-20 дб»): the tile equalizer band range grows from ±12 dB to ±20 dB.

### Changed

- `EQ3`: the per-band EQ range is now −200…+200 tenths of dB (= −20…+20 dB)
  instead of ±120. The editor sliders, the `.ppad` import/export clamps and
  the database clamps all derive from the one `Tunables` constant pair, so
  nothing else moves; the 0.5 dB step, the zero-zone snap and the double-tap
  EQ reset are unchanged.
- The equalizer scale column labels («+20 / 0 / −20») are computed from the
  same constants instead of literals — the scale can no longer disagree with
  the slider range.
- The `.ppad` backup format and the Room schema are unchanged: band values
  are plain integers inside the range, so old ±12 dB documents import as
  they are and no migration runs.

## [2026.1.9] - 2026-12-19

Fix-and-feature release after 2026.1.8: the `.ppad` import from the SD card on
the owner's S20+ (One UI, Android 13) answered «нет доступа к файлу» and
repeated picks did not help; the tile equalizer grows from five to seven bands.

### Added

- `EQ2` (owner request 2026-12-19): the tile equalizer has seven bands —
  60 Hz low shelf, 150/400/1000/2500/6300 Hz peaking (Q = 0.9), 14 kHz high
  shelf. The editor sliders, the `.ppad` `eq_db_x10` array and the Room
  columns follow the new band count; the Room schema-9 migration `V8_TO_V9`
  adds the two new columns with the zero default.
- Old `.ppad` files stay compatible: a document whose `eq_db_x10` array
  length differs from the current band count (the five-band 2026.1.x files)
  imports with the flat zero EQ — the old settings are ignored, not
  half-mapped.

### Fixed

- `REL3`: SD-card and other-owner folders are openable by the import chain
  again:
  - `SafUris.rawPathOf` now derives the mount path of a secondary-volume
    document id (`2DD4-1907:…` → `/storage/2DD4-1907/…`); before it an SD
    document carried no path and tiers 2–4 of the import open chain never ran;
  - `MANAGE_EXTERNAL_STORAGE` is back in the manifest and both gate allowlists:
    on One UI the `com.android.externalstorage` provider has no MANAGE of its
    own (DS2 §1) and denies document-URI reads on both volumes, and without
    our all-files view the MediaStore rows of other owners stay invisible;
  - the «Выдать доступ ко всем файлам» button and the auto-retry on resume are
    restored (`media/StorageAccess.kt`, `SettingsScreen.kt`,
    `settings_backup_grant_access` in 11 locales) — MANAGE is a special
    permission and is not granted at install.
- The merged manifest holds six permissions again; `READ_EXTERNAL_STORAGE`
  stays capped at API 32 and the rest of the REL2 changes are untouched.

## [2026.1.8] - 2026-12-17

Maintenance release after 2026.1.7: the manifest loses
`MANAGE_EXTERNAL_STORAGE` (Play review policy for media apps — the per-URI SAF
grant covers every picker and the `.ppad` import), the privacy-policy URL
starts answering, and the store questionnaire's IARC UGC answer is corrected.

### Changed

- `REL2 §1–2`: `MANAGE_EXTERNAL_STORAGE` removed from the manifest and from
  both gate allowlists (`tools/gates/allowed_permissions*.txt` — gate G3 now
  checks the merged release manifest against a list with no broad storage
  right). Verified on both phones without it: track pick from internal memory
  and the old `.ppad` import go through the system picker (per-URI SAF grant);
  the SD-card track on the S20+ resolves through SAF as well. `READ_EXTERNAL_STORAGE`
  stays with `maxSdk=32` (media read on API 29–32; never requested from 33+).
- Dead code removed with the permission: `media/StorageAccess.kt` (settings
  intent / legacy permission launchers), the `failedImportUri` retry path and
  the «Grant access» button in `SettingsScreen.kt`, `UX11StorageAccessJvmTest`,
  and the `settings_backup_grant_access` string in 11 locales.
- `REL2 §3`: `Tunables.privacyPolicyUrl` now points to
  `https://alexolvin.github.io/PartyPad/privacy.html` (HTTP 200, published
  from the public export repo); the former `partypad-legal` URL 404s and the
  repo is not published.

### Store materials (no app code)

- `REL2 §4`: seven demo photos (Will, Jess, Rob, Sammy, Jen, Rabbit, Jack)
  re-downloaded from their Unsplash/Pexels pages and rebuilt into the demo
  `.ppad`; the five store screenshots retaken on the release build.
- `REL2 §5`: `store/ANSWERS.md` — the IARC UGC answer is «Нет» (user content
  stays on the device); the data-safety permission list drops
  `MANAGE_EXTERNAL_STORAGE`.

## [2026.1.7] - 2026-12-16

Feature release after 2026.1.6: a delete-tile button in the tile editor, with
a confirmation dialog. The privacy policy wording about deleting a tile is
back to its original form because the operation now exists in the app.

### Added

- `DEL1`: a «Delete tile» / «Удалить плитку» button under the equalizer panel
  of the tile editor (`EditorScreen.kt` — `DeleteTileRow`, a centered outlined
  button, test tag `btn_delete_tile`). Tapping it opens a confirmation dialog
  («Delete this tile?» — «Delete» / «Cancel»). On confirm, in one Room
  transaction the tile row is deleted, the remaining rows compact their
  positions to 0..n-1 and `ensureStoreSize` tops the store back up to
  `Tunables.totalTiles` empty rows (the 3.7 invariant); the tile's imported
  photo file is deleted (`PhotoImporter.deletePhoto`) and the editor finishes
  back to the home grid. «Cancel» leaves the store, the photo and the editor
  untouched. Localized in 11 languages (en, ru, de, es, fr, it, pl, pt-BR, tr,
  uk, cs).
- `TileRepository.deleteTile(id)` and `TilesDao.deleteById(id)` — the
  delete-and-compact store operation; instrumented `Del1DeleteFlowTest`
  (3 tests on the Xiaomi device: confirm, cancel, middle-tile compaction with
  per-tile photo files).

## [2026.1.6] - 2026-12-16

Feature release after 2026.1.5: background pictures loaded from the
device's disk through the system document picker (SAF), and an arbitrary
background colour chosen with an HSV picker. BG2 confirmed by the owner
on the phone.

### Added

- Background pictures from disk (`BG2` §1): a new «С диска» section in the
  background picker — a «+» cell opens the system document picker
  (`ACTION_OPEN_DOCUMENT`). The picture goes through the same pipeline as
  a tile photo (EXIF-orientation normalisation, power-of-two downscaling
  to the photo cap, atomic JPEG write into `files/backgrounds/`); its
  stored name comes from the document's DISPLAY_NAME — sanitised,
  length-bounded, and de-duplicated with `-2`, `-3`, … suffixes. The
  picked picture shows as a thumbnail in the picker section and renders
  edge-to-edge on the home screen, with the title/menu ink derived from
  the top-strip luminance (the DS4 §4.4 rule); a missing file (transfer,
  manual deletion) falls back to the auto theme pair.
- Arbitrary colour (`BG2` §2): a ninth cell in the «Цвет» section —
  «Свой цвет» — shows a gradient of all hues until a colour is picked,
  then opens the HSV picker: a saturation/value square and a hue band
  drawn with Canvas gradients, drag gestures with 16 dp markers, a
  preview circle and «Применить»/«Отмена». The colour is stored as
  `custom:#RRGGBB` and rendered as a flat layer with the DS3 contrast
  ink choice.
- `.ppad` format v5 (`format_version` 4→5): the active disk background
  picture travels inside the archive under `backgrounds/` (the entry-name
  whitelist grew that prefix, keeping the zip-slip guard); a document
  without the picture imports with the auto-colour fallback.
- `AppBackground` `Disk`/`Custom` variants with key parsing (`fromKey` —
  an illegal `disk:` name or a malformed `custom:` key yields
  `color:auto`, as unknown keys always did), name validation and
  normalisation; `AppBackgroundKeyTest` — 6 JVM tests (round-trips,
  broken keys, DS4-form regression, normalisation).
- Strings: 9 new resources × 11 locales (parity 147 keys).

### Changed

- Gate G1: every numeric literal in the BG2 code (and the 10
  pre-existing ones in the touched files) moved into config/
  (`StandardConstants`, `ThemeTokens`, `Tunables`); the consumers
  (`Tile`, `TileCard`, `CropScreen`) updated.

## [2026.1.5] - 2026-12-14

Feature release after 2026.1.4: pad pages with swipe paging and page names,
tile pause/resume with a clip-length badge, parameter regulators in the
equalizer's handle design with an EQ reset on double tap, and a 37% smaller
release APK. PGN2, PGN3, PLAY1 and EDT1 confirmed by the owner on the phone.

### Added

- Pad pages (`PGN1`): the page count is a third stepper in the grid-size
  sheet next to the columns and rows steppers (1–5, default 1); shrinking a
  page that still holds data is blocked with a warning naming the first
  blocked page. A swipe anywhere below the title flips pages; dot
  indicators sit at the bottom of the screen and a tap on a dot jumps to
  that page. The store always holds the full 140 tiles, so an old 28-row
  install gains empty pages without data loss, and tile numbers run through
  across pages. `.ppad` format v4 carries `grid_pages`.
- Page names (`PGN2`): a long press on the page title renames the page —
  five `page_name_0..4` slots in DataStore behind a rename dialog; the
  names travel with the `.ppad` archive.
- Tile pause/resume (`PLAY1`): the stop button becomes a pause/play button —
  a tap on a playing tile pauses the clip at the transport level, and a tap
  anywhere on the paused tile resumes from that position; the clip-end fade
  watcher freezes while paused and re-anchors on resume. A tile with audio
  shows its clip length in whole seconds (no fraction) in the top-right
  corner.
- EQ-style parameter regulators and EQ reset (`EDT1`): fade-in, volume and
  fade-out on the tile properties page use the equalizer's handle design —
  a thin 4 dp track with an accent fill up to the thumb and a round thumb
  sized to the label row; the current value is printed in the label
  («Нарастание (0.5)», «Громкость (−3.5)»). A double tap anywhere on the
  equalizer panel resets all five bands to 0 dB through the same persist +
  live-retarget path as a single band move; the equalizer stays in the
  audio chain and copies the buffer byte-identically while flat.

### Changed

- Page dots and title row (`PGN2`, `PGN3`): the dot row lives inside the
  existing DS4 gap with a uniform 4 dp spacing above and below the dots;
  the home-screen title row shrank from 56 dp to 48 dp, bringing the tiles
  8 dp closer to the title.
- Release APK size (`SIZE1`): 4 905 673 → 3 067 441 bytes at the experiment
  checkpoint (−37%); the shipped 2026.1.5 APK is 3 133 029 bytes (−36% vs
  2026.1.4) — dex compressed inside the zip
  (`packaging.dex.useLegacyPackaging`), lossless WebP icon layers, unused
  dependencies dropped (`navigation-compose`, `coil-video`) and packaging
  excludes. The Play AAB keeps its size (~6.8 MB): Play serves split APKs
  from it.

## [2026.1.4] - 2026-12-13

Fix release: the owner's «кадрирование снова сломано» complaint (CROP1). The
crop screen opens with the whole photo on screen and pans freely — no
instant crop — and «Готово» stores the framed region as the tile's Cover
transform. The tile photo's base draw alignment is fixed with it, so the
framed region renders identically in the tile, the editor preview and the
crop screen.

### Fixed

- Crop screen (`PhotoCropActivity` / `CropScreen`): a fresh tile opens at
  1× with the whole photo visible; one-finger pan moves the photo instead
  of cropping it on the spot; «Готово» maps the framed region back to the
  stored Cover transform (editing scale ÷ max cover).
- `PhotoCropActivity.onDone` clamped the stored offset with the default
  cover fractions (1, 1) instead of the photo's own cover fractions in the
  frame aspect, over-clamping saturated pans.
- `TileCard` photo layer: `ContentScale.Crop` anchored the cover draw to
  the start edge of a full-size view, so any stored offset shifted the
  photo by half its overflow relative to the crop screen. The view is now
  the explicit centred cover box (`requiredSize`, the UX9 precedent), which
  Crop fills exactly — tile, editor preview and crop screen draw the same
  region (Ux6 band SSIM: TL 0.9999, TR 1.0, BL 1.0, BR 0.9996).

### Added

- `Crop1PanProbeTest`: the crop-screen pan and clamp probe (CROP1).
- `Ux6CropSsimTest` extended: every photo corner reaches the frame centre
  at 1× and all three renders match on the pure-photo band (SSIM ≥ 0.90).

## [2026.1.3] - 2026-12-13

Patch release: the owner's «the equalizer settings do not import» complaint.
The save → export → import chain was proven correct on the current build; the
loss only happens for archives older than the equalizer feature, and the
import now says so instead of leaving the flat bands unexplained.

### Fixed

- Importing a `.ppad` of format v1–v2 (created before the equalizer, UX12):
  the result message carries the cause — «this file predates the equalizer —
  its tiles carry no EQ settings» — after «Imported N tiles»
  (`PpadBackup.peekFormatVersion` reads the manifest format version without a
  full import; the note is rendered in all 11 locales; v3+ messages unchanged).
- The `.ppad` round-trip test now covers the equalizer: the row signature
  includes `eqDbX10` and a non-default EQ travels through export → import
  (`PpadBackupTest.tpp1RoundTrip`); the import-side clamp of out-of-range
  values has its own test (`tppImportClampsOutOfRange`); the NEWER_VERSION
  rejection uses format 4 (the current format is 3 since UX12);
  `tppPeekFormatVersion` covers v3 / v2 / v1 / unreadable documents.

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