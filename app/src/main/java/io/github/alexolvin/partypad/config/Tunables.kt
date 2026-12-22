package io.github.alexolvin.partypad.config

/**
 * Single source of every numeric behaviour parameter (4.6, Пreamble rule 1).
 *
 * Gate G1 forbids numeric literals (except 0, 1, -1) inside `domain/`, `audio/`,
 * `media/`, `ui/` — everything else is read from this object (geometry/colour from
 * [ThemeTokens]). Adding a new number means adding it here, not in feature code.
 */
object Tunables {

    // --- Grid (3.1) ---------------------------------------------------------
    const val gridLongMin = 3
    const val gridLongMax = 7
    const val gridShortMin = 1
    const val gridShortMax = 4
    const val gridLongDefault = 5
    const val gridShortDefault = 2

    // --- PGN1: pages ---------------------------------------------------------
    // The grid is swiped as a horizontal pager of `pages` pages of L*S tiles
    // each; the page count is a setting next to the grid size (GridSheet).
    const val gridPagesMin = 1
    const val gridPagesMax = 5
    const val gridPagesDefault = 1

    /** The store always holds maxL*maxS*maxPages = 140 tiles; a [GridSpec] with
     *  [Tunables.gridPagesMax] pages shows all of them, a single page shows L*S
     *  (3.1). */
    val totalTiles: Int
        get() = gridLongMax * gridShortMax * gridPagesMax

    // --- Per-tile fade / gain (UX3 §1.1-§1.3) -------------------------------
    // Fade-out curve (3.5, D7): gain_dB(t) = fadeFloorDb * t / D ; volume =
    // 10^(gain_dB/20); t from a monotonic clock, resampled every fadeTickMs; at
    // t>=D the player stops. Fade-in is the mirror: gain_dB(t) = fadeFloorDb *
    // (1 - t/A); at t>=A the clip runs at volume 1.0. A re-tap during the
    // ramp starts the fade-out from the current level L_cur with duration
    // D * (L_cur - fadeFloorDb) / (0 - fadeFloorDb) (UX3 §1.1).
    const val fadeInMinMs = 0
    const val fadeInMaxMs = 1000
    const val fadeInStepMs = 100
    const val fadeInDefaultMs = 0
    const val fadeOutMinMs = 0
    const val fadeOutMaxMs = 5000
    const val fadeOutStepMs = 100
    const val fadeOutDefaultMs = 2000
    const val fadeFloorDb = -60.0

    /** Tile volume trim (UX3 §1.3): dB in tenths, linear 10^(dB/20), hard clamp. */
    /** Tenths of dB stored per dB in `gain_db_x10` (the x10 factor itself). */
    const val gainDbX10PerDb = 10
    // UX7 §4: the field range is −50…+100 in tenths of dB (= −5.0…+10.0 dB).
    // Rows stored below the floor (older builds) are clamped on read
    // ([io.github.alexolvin.partypad.data.TileMappers]); §4.4 overflow guard:
    // the processor hard-clamps the amplified PCM at +10 dB.
    const val gainMinDbX10 = -50
    const val gainMaxDbX10 = 100
    const val gainStepDbX10 = 5
    const val gainDefaultDbX10 = 0
    // UX7 §3: the zero-snap zone — ±5 tenths (= ±0.5 dB); the regulator snaps
    // to 0 dB inside it, one haptic tick fires on entering the zone.
    const val gainZeroZoneDbX10 = 5

    // --- UX12 §2: the parametric equalizer — EQ2: seven bands ---------------
    // Band corner frequencies in Hz: 60 low-shelf, 150/400/1000/2500/6300
    // peaking (Q = 0.9), 14000 high-shelf — log-spaced between the shelves.
    // The order is the band index order everywhere: Room columns, `.ppad`
    // `eq_db_x10`, the editor sliders. EQ2: a `.ppad` whose `eq_db_x10`
    // array length differs from eqBandCount imports with the flat default —
    // the old five-band settings are ignored, not half-mapped.
    const val eqBandCount = 7
    val eqBandFreqsHz = intArrayOf(60, 150, 400, 1000, 2500, 6300, 14000)

    /** UX12 §2: peaking-band Q (the task's 0,9); the shelves use slope S = 1. */
    const val eqPeakingQ = 0.9

    /**
     * UX12 §2: shelf slope S = 1 — the steepest monotone shelf; at S = 1 the
     * cookbook's α (case S) collapses to sin ω0 / 2 · √2.
     */
    const val eqShelfSlope = 1.0

    /** UX12 §2: per-band range −200…+200 tenths of dB (= −20…+20 dB), step 0.5 dB. */
    const val eqMinDbX10 = -200
    const val eqMaxDbX10 = 200
    const val eqStepDbX10 = 5
    const val eqDefaultDbX10 = 0

    /** UX12 §2: tenths of a dB per dB — the divisor the value formats use. */
    const val eqDbX10PerDb = 10

    /**
     * UX12 §2: Nyquist guard — a band whose frequency reaches 0.45 of the
     * track sample rate is not applied (coefficients near Nyquist are
     * meaningless; the task's threshold).
     */
    const val eqNyquistFactor = 0.45

    /** Kilo-prefix for EQ frequency labels (4000 Hz → "4K"). */
    const val freqKiloHz = 1000

    const val fadeTickMs = 16
    /**
     * Poll period (ms) of the clip-end-fade watcher thread (UX3 §1.2). The
     * thread predicts the player position from one fresh main-thread anchor
     * read (ExoPlayer getters are application-thread-only), so the period only
     * adds to the trigger overshoot; 5 ms keeps it far inside the ±50 ms
     * acceptance window of §1.6 T-TP-6.
     */
    const val clipEndFadePollMs = 5
    /** Nanoseconds per millisecond — converts the monotonic-clock fade time to ms (3.5). */
    const val nanosPerMs = 1_000_000
    /**
     * Microseconds per second — MediaCodec/MediaExtractor timebase; converts
     * sample positions to the µs clock [PcmDecoder] reports them on.
     */
    const val microsPerSecond = 1_000_000

    // --- Playback engine (3.5) ---------------------------------------------
    // "ровно 2 экземпляра ExoPlayer": the pool size is a number, so it is a token,
    // not a literal (gate G1). Exactly one active + at most one fading player (3.2).
    const val playerPoolSize = 2

    /**
     * MediaCodec dequeue timeout (µs) for [PcmDecoder]'s drain loop: long enough
     * for a still-decoding decoder, short enough to notice an idle one after the
     * input is exhausted.
     */
    const val codecDequeueTimeoutUs = 10_000L

    // --- Clip validation (3.3.5) -------------------------------------------
    const val minClipMs = 1000

    /** Length of the «Последние 4 с» playback run (DS2 §3.8). */
    const val playLast4sMs = 4000

    // --- TimeCode (3.3.5, D8: format m:ss or m:ss.d) -----------------------
    // Parsing/formatting of the Start/End time fields. Seconds are always two
    // digits (00..secondsPerMinute-1); the decimal part is a single tenths digit.
    const val msPerSecond = 1000
    const val msPerTenth = 100
    const val secondsPerMinute = 60
    const val timeCodeSecondsDigits = 2

    // --- Name (3.3.2: graphemes, not chars) --------------------------------
    const val maxNameGraphemes = 20

    // --- Editor instant writes (UX2 §3.1.2) ----------------------------------
    /**
     * Debounce of the name write while the user types (Telegram-style instant
     * apply): 400 ms — longer than a typing burst pause, short enough that the
     * row is updated before the user stops to look at the preview. Every other
     * change (color, photo, transform, position, clip) writes immediately.
     */
    const val nameSaveDebounceMs = 400L

    // --- Photo import (3.3.1, 4.4) -----------------------------------------
    /**
     * UX2 §3.2.5: the stored source must survive the editor's x[photoZoomMax]
     * pinch zoom without pixelisation. Worst visible tile on the largest
     * supported panel (S20+: 1440 px wide, portrait grid 5x1 -> tile ~1428 px
     * wide): at zoom z the drawn scale is z * (1428 / 4096) = 0.35 z, i.e.
     * 1:1 pixels at z = 2.87 — under the x3 cap. At the usual 5x2 grids the
     * tile is ~714 px and 4096 covers zooms up to x5.7. Phone photos are
     * typically 12-50 MP (long side 4000-8000 px), so 4096 keeps native
     * resolution for most sources; the transient decode bitmap (4096^2 ARGB_8888
     * = 64 MB) stays inside the T-P3-1 PSS cap.
     */
    const val photoMaxSidePx = 4096
    const val jpegQuality = 90

    /**
     * CROP1: the crop screen decodes for a transient canvas only (the SSIM
     * metric blurs before comparing anyway), so its sample cap is half of
     * [photoMaxSidePx] — the decode heap stays small while the crop screen is
     * open.
     */
    const val cropDecodeMaxSidePx = 2048

    /** EXIF rotation angles (WP4 §2.1): the postRotate degrees of the tag table. */
    const val exifRotate90 = 90f
    const val exifRotate180 = 180f
    const val exifRotate270 = 270f

    // --- Photo transform (UX2 §3.2.5, UX6 §2) -------------------------------
    /** Pinch-zoom limits of the editor preview / grid photo (1 = the Cover
     *  base draw: the photo covers the whole content box). */
    const val photoZoomMin = 1.0f
    const val photoZoomMax = 4.0f
    /** UX6 §2: divisor of the offset clamp — the photo's own edge at the frame
     *  centre is `scale * cover / photoOffsetClampDivisor` per axis (maxOff). */
    const val photoOffsetClampDivisor = 2f

    // --- Tile press (UX2 §4.1) ----------------------------------------------
    /** Scale the tile sinks to while pressed («утапливается»). */
    const val tilePressedScale = 0.96f
    /** Press animation duration in ms. */
    const val tilePressAnimMs = 120L

    // --- Editor preview geometry (UX2 §3.2.1) --------------------------------
    /** Preview width = short screen side / this divisor («половина ширины/высоты»). */
    const val editorPreviewWidthDivisor = 2
    /** The grid's horizontal padding is two side gaps (mirrors GridScreen, G1-safe). */
    const val gridSideGapCount = 2

    /**
     * Raw-PCM decoder stall guard: the maximum number of consecutive zero-length
     * reads with no sample progress before [PcmDecoder] gives up on a track that
     * reports a size but yields no data.
     */
    const val analyzerMaxZeroReads = 1024

    // --- Orientation (3.1, D3) ---------------------------------------------
    // Content angle snaps to multiples of rotationStepDeg {0,90,180,270}; the
    // sensor angle uses a hysteresis band around the sector boundaries.
    const val rotationStepDeg = 90.0
    const val orientationHysteresisDeg = 8.0
    const val rotationAnimMs = 250
    /** Full circle in degrees (= 4 × rotationStepDeg); the sensor angle space. */
    const val orientationFullDeg = 360
    /** Half a sector (= rotationStepDeg / 2): center-to-boundary offset for snapping + hysteresis. */
    const val orientationHalfSectorDeg = 45
    /** Divisor of 2: half-circle wrap threshold in signed angular distance, canvas
     *  and label centring (keeps ui/ G1-clean). */
    const val halfDivisor = 2
    /** The four legal content-rotation angles (D3); the only angles GridSpec maps. */
    val legalContentAngles = intArrayOf(0, 90, 180, 270)
    /** Angles at which tile content is laid out with swapped width/height constraints
     *  (3.1: «измеряется с переставленными ограничениями ширины/высоты, затем поворачивается»). */
    val constraintSwapAngles = intArrayOf(90, 270)

    /** UX7 §1: the pixel margin by which the cover-zoomed content layer must
     *  exceed the tile frame at [constraintSwapAngles]. The exact max/min ratio
     *  sits FLUSH with the short edge and rasterization antialiases that seam —
     *  the page background bled through as a strip. ≈2 dp at 3× density; the
     *  tile shape crops the excess (see TileCard coverScale). */
    const val tileCoverMarginPx = 6

    // --- Tile name auto-fit (3.1) ------------------------------------------
    // The name font is chosen as the largest size in [min..max] that fits the
    // (possibly swapped) tile constraints on one line; the search is a fixed
    // number of steps from max down to min, never below min (3.1, ThemeTokens).
    const val fontFitSteps = 8

    // --- Per-app language (3.4.5) --------------------------------------------
    // DS3 §2.5: the language follows the system; the in-app ru/en choice and
    // its API-gated tunable were removed. DS4 §3: the settings row opening the
    // system per-app language screen exists on API 33+ only.
    const val apiAppLocaleSettings = 33
    // --- Legal (3.4.6) -------------------------------------------------------
    /** Privacy policy URL (U-L addendum item 3, REL2 §3): the page lives in
     *  the public export repo (tools/publish/sync_public.sh) at
     *  alexolvin.github.io/PartyPad/privacy.html — HTTP 200 since 2026-12-17;
     *  the former partypad-legal repo 404s and is not published. */
    const val privacyPolicyUrl = "https://alexolvin.github.io/PartyPad/privacy.html"

    // --- Feedback (DS4 §5) ----------------------------------------------------
    /** The single feedback address (DS4 §5): the owner registers the mailbox and
     *  may change it — change this constant only. */
    const val feedbackEmail = "olvinlab@gmail.com"

    // --- Image-background ink (DS4 §4.4) --------------------------------------
    /** The downsample factor of the ink probe decode: 32 keeps the top-strip
     *  average cheap (the pick never needs full resolution). */
    const val inkSampleSize = 32

    // --- Window insets (DS4 §2) ------------------------------------------------
    /** The API level [android.view.WindowInsets.getRoundedCorner] appeared in;
     *  below it (or on a null report) the grid falls back to the 8 dp minimum. */
    const val apiRoundedCorner = 31

    // --- Waveform editor (U2 addendum) -------------------------------------
    /** Handle/playhead snap step on the waveform: 0.1 s (U2 behavior). */
    const val waveformSnapMs = 100

    /** Tie bias added before floor in the snap rounding (half-up, G1-safe). */
    const val waveformSnapTieBias = 0.5

    /** WP4 §3a.1: minimum visible window length (2 s) — the auto-scale window
     *  is never shorter, even for a minimal clip. */
    const val waveformMinWindowMs = 2000L
    /** WP4 §3a.1: duration of the auto-scale window animation (200 ms). */
    const val waveformWindowAnimMs = 200
    /** §3a.1: the auto-scale window is this factor × the segment length. */
    const val waveformAutoWindowFactor = 2.0
    /** §3a.1: tolerance of the instrumented auto-window check (probe scale). */
    const val waveformAutoWindowTolMs = 250.0
    /** Smoothstep easing coefficients of the window animation (3t² − 2t³, §3a.1). */
    const val waveformEaseA = 3.0
    const val waveformEaseB = 2.0
    /**
     * WP4 §3a.3: window-shift speed while a handle is dragged within the edge
     * band: 1 s of scroll per 100 ms of hold time = factor 10.
     */
    const val waveformEdgeShiftFactor = 10.0
    /**
     * Max waveform zoom: at the maximum scale the snap step (0.1 s) spans at
     * least this many dp (U2: «максимальный — 0.1 с на ≥ 8 dp»). The pxPerMs
     * ceiling is [waveformMaxZoomDp] / [waveformSnapMs].
     */
    const val waveformMaxZoomDp = 8.0
    /** Validity field of the peaks cache (bump to invalidate stale envelopes). */
    const val waveformPeaksVersion = 1

    /**
     * Envelope resolution of the peaks cache: bins over the WHOLE file (the
     * envelope does not depend on Start/End, so one row per file is enough).
     * 1000 bins keep the drawn envelope smooth at the minimum zoom (whole
     * track) and stay within the U2-2 per-bin tolerance at deeper zooms.
     */
    const val waveformBins = 1000

    // --- Backup archive .ppad (UX3 §2, UX4 §2.1) ----------------------------
    /** `.ppad` manifest format tag and the versions this build understands.
     *  v2 carries `color_key` per tile (UX4 §2.1); v3 adds the per-tile
     *  equalizer bands `eq_db_x10` (UX12 §2); v4 adds `grid_pages` to the
     *  settings and carries the full paged store (PGN1 — a v1–v3 document
     *  imports with the missing tile rows padded empty); v5 carries the disk
     *  background picture under `backgrounds/` (BG2 §1 — a `disk:` key
     *  imports with its file); v1 imports translate the old `gender` field.
     *  A higher [ppadMaxFormatVersion] means «created by a newer PartyPad». */
    const val ppadFormatVersion = 5
    const val ppadMaxFormatVersion = 5
    /** First [ppadFormatVersion] whose manifest carries the per-tile
     *  equalizer `eq_db_x10` (UX12 §2); an older document has no EQ to
     *  import — the Settings import says so instead of leaving the owner
     *  reading the flat bands as a lost setting (EQ1). */
    const val ppadEqFirstVersion = 3
    /** Cap on the total UNCOMPRESSED size of an archive being imported (2 GiB). */
    const val ppadMaxUncompressedBytes = 2L * 1024L * 1024L * 1024L
    /** Directory under [android.content.Context.getFilesDir] for imported tracks. */
    const val ppadTracksDir = "tracks"
    /** Directory under [android.content.Context.getFilesDir] for imported photos
     *  (the same directory [io.github.alexolvin.partypad.media.PhotoImporter] uses). */
    const val ppadPhotosDir = "photos"
    /** BG2 §1: directory under [android.content.Context.getFilesDir] for the
     *  owner's disk background pictures — the same directory [PhotoImporter]
     *  writes them to and the `.ppad` export/import uses. */
    const val bgImagesDir = "backgrounds"

    // --- Animation (3.6) ----------------------------------------------------
    const val pulsePeriodMs = 1200
    /**
     * UI resample period (ms): the engine publishes a [domain.PlaybackUiState] this
     * often while a clip is active, so the overlay tracks position/phase tightly
     * (same 16 ms granularity as the fade ticks, 3.5).
     */
    const val uiTickMs = 16
}
