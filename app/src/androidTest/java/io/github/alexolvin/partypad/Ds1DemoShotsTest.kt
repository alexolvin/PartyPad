package io.github.alexolvin.partypad

import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.debug.DebugDemoSeed
import io.github.alexolvin.partypad.domain.PlaybackState
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * DS1 §3 (visual verification): the demo state and the screenshot set for the
 * owner's mockups. [Ds1DemoSeed] fills the 10 visible tiles with the mockup
 * names, the four allowed colours (mockup hue through the §2.3 migration
 * table), the generated landscape photos (`tools/gen_ds1_demo_photos.py`,
 * debug-variant assets) and the metronome fixtures as tracks; «Тренировка»
 * (position 9) plays and «Горы» (position 0) carries a track trimmed to ~1/3
 * of its length, as §3.1 requires.
 *
 * One test class per screen AND per palette, because on the device (Xiaomi,
 * 2026-12-09) neither live switch works inside the instrumented process:
 * DataStore *change* emissions never reach a live `collectAsState`, and
 * `scenario.recreate()` yields a composition that sees neither the persisted
 * tag nor the seeded repository (the display freezes on an empty grid). A
 * fresh launch in a fresh process DOES pick up the persisted tag — verified
 * with the dark probe (`#191532` rendered after persisting DARK). So each
 * class persists its tag in [BeforeClass] (which runs before the rule
 * launches the Activity) and captures the shot from that single launch.
 *
 * [Ds1GridLightDemoTest]/[Ds1GridDarkDemoTest] capture the main screen and
 * machine-check the grid geometry (§3.7: two columns, equal tiles, no position
 * numbers, the 50 dp bottom bar at the bottom edge);
 * [Ds1EditorLightDemoTest]/[Ds1EditorDarkDemoTest] capture the tile settings
 * for «Горы» and machine-check the top row (§3.7: preview, field miniature and
 * the colour column sharing their tops within ±2 px, row height = preview
 * height, four colour circles, three equal-width playback buttons). Bounds
 * come from the Compose semantics tree — the same hierarchy the
 * accessibility/ui dump exposes, tagged for precision. Screenshots go through
 * the instrumentation UiAutomation; the driver pulls the files from
 * `filesDir/ds1/`.
 */
object Ds1DemoSeed {

    /** The demo constants live in [DebugDemoSeed] (debug source set) — the
     *  single source of truth shared with the real-run auto-seed hook
     *  (RULES §2); this facade keeps the androidTest call sites stable. */
    val NAMES = DebugDemoSeed.NAMES
    val COLORS = DebugDemoSeed.COLORS
    val PHOTO_IDX = DebugDemoSeed.PHOTO_IDX
    val AUDIO_FIXTURES = DebugDemoSeed.AUDIO_FIXTURES
    const val GORY_POS = DebugDemoSeed.GORY_POS
    const val TRAINING_POS = DebugDemoSeed.TRAINING_POS
    const val DEMO_COUNT = DebugDemoSeed.DEMO_COUNT

    /** Idempotent: the 28 known tiles (in-memory TestAppContainer) + the
     *  shared demo mapping (names, colours, photos, tracks, the «Горы»
     *  ~1/3 trim) + the default 5×2 grid. */
    fun seed(ctx: TestApp) {
        P2Setup.populate()
        DebugDemoSeed.seed(ctx.container, ctx)
    }

    /** Persist [theme] before the rule launches the Activity (see class KDoc). */
    fun persistTheme(ctx: TestApp, theme: ThemeMode) {
        runBlocking { ctx.container.settings.setThemeMode(theme.tag) }
        val readback = runBlocking { ctx.container.settings.themeMode.first() }
        check(readback == theme.tag) { "theme readback was $readback, wanted ${theme.tag}" }
    }

    fun tileAt(position: Int): Tile =
        runBlocking { P2Setup.container().tileRepository.loadAll() }
            .first { it.position == position }

    /** Runs [block] on the main looper and waits (U3DemoGridTest convention:
     *  the engine transport calls are main-looper-only). */
    fun onMain(block: () -> Unit) {
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        check(latch.await(2000, TimeUnit.MILLISECONDS)) { "main-thread call timed out" }
    }

    fun shot(): Bitmap =
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .uiAutomation.takeScreenshot()

    fun save(bmp: Bitmap, dir: File, name: String) {
        dir.mkdirs()
        FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    /** Screenshot as PNG bytes (caller writes + hashes; [save] recycles). */
    fun pngOf(bmp: Bitmap): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }

    /**
     * Bare-background pixel votes: which palette actually rendered, decided
     * from pixels the theme must colour (screen background, never a tile).
     * Points are normalized; the caller picks points bare in both themes.
     */
    fun bgProbe(bmp: Bitmap, pts: List<Pair<Float, Float>>): String =
        pts.joinToString(", ") { (fx, fy) ->
            "#%06X".format(
                bmp.getPixel((bmp.width * fx).toInt(), (bmp.height * fy).toInt()) and 0xFFFFFF,
            )
        }

    fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }

    fun awaitPeaks(ctx: TestApp, uri: String) {
        val deadline = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ctx.container.waveformPeaksService.peaksForLoaded(uri) != null) return
            Thread.sleep(200)
        }
        throw AssertionError("waveform peaks never loaded for $uri")
    }
}

/** Shared grid capture + §3.7 machine checks (one palette per invocation). */
object Ds1GridShots {

    private const val PLAY_SETTLE_MS = 3500L

    /** Bare screen-background points (normalized): top bar centre and the
     *  vertical gutter between the tile columns at mid height. */
    private val GRID_BG_POINTS = listOf(0.5f to 0.02f, 0.5f to 0.5f)

    fun capture(
        rule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>,
        ctx: TestApp,
        theme: ThemeMode,
        mechName: String,
    ) {
        val out = File(ctx.filesDir, "ds1").apply { mkdirs() }
        File(out, "grid_${theme.tag}.png").delete()
        rule.waitForIdle()
        P2Setup.awaitGrid(rule)
        Ds1DemoSeed.onMain {
            ctx.container.playbackEngine.onTileTap(
                Ds1DemoSeed.tileAt(Ds1DemoSeed.TRAINING_POS),
            )
        }
        Thread.sleep(PLAY_SETTLE_MS)
        val density = rule.activity.resources.displayMetrics.density
        val nightMask = rule.activity.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val bmp = Ds1DemoSeed.shot()
        val probe = Ds1DemoSeed.bgProbe(bmp, GRID_BG_POINTS)
        val png = Ds1DemoSeed.pngOf(bmp)
        bmp.recycle()
        File(out, "grid_${theme.tag}.png").writeBytes(png)
        // DS1 §3.1: the shot must catch «Тренировка» playing — record the
        // engine state at the shot moment so the evidence says whether the
        // glow/stop-button pixels were supposed to be there.
        val uiAtShot = ctx.container.playbackEngine.uiState.value
        val themeInfo = JSONObject().put(theme.tag, JSONObject()
            .put("bg_probe", probe)
            .put("night_mask", nightMask)
            .put("shot_sha256", Ds1DemoSeed.sha256(png))
            .put("playback_at_shot", JSONObject()
                .put("state", uiAtShot.state.name)
                .put("tile_id", uiAtShot.tileId ?: "")
                .put("overlay_alpha", uiAtShot.overlayAlpha.toDouble())))
        stopPlayback(ctx)
        val tiles = runBlocking { P2Setup.container().tileRepository.loadAll() }
            .take(Ds1DemoSeed.DEMO_COUNT)
        File(out, mechName).writeText(gridChecks(rule, density, tiles, themeInfo).toString(2))
    }

    /**
     * The playing tile's overlay is republished on every uiTick, so the Compose
     * tree never goes idle and the Espresso-backed [gridChecks] would time out.
     * Stop the clip the way a user would — re-tap the tile (PLAYING → FADING) —
     * and wait for the engine to publish the empty IDLE snapshot.
     */
    private fun stopPlayback(ctx: TestApp) {
        val upDeadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < upDeadline &&
            ctx.container.playbackEngine.uiState.value.state != PlaybackState.PLAYING
        ) {
            Thread.sleep(50)
        }
        Ds1DemoSeed.onMain {
            ctx.container.playbackEngine.onTileTap(
                Ds1DemoSeed.tileAt(Ds1DemoSeed.TRAINING_POS),
            )
        }
        val idleDeadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < idleDeadline &&
            ctx.container.playbackEngine.uiState.value.tileId != null
        ) {
            Thread.sleep(50)
        }
    }

    /** §3.7 machine checks on the grid: two columns, equal tile sizes ±2 px,
     *  no position numbers on tiles, the 50 dp bar pinned to the bottom edge. */
    private fun gridChecks(
        rule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>,
        density: Float,
        demoTiles: List<Tile>,
        themeInfo: JSONObject,
    ): JSONObject {
        val tiles = (1..Ds1DemoSeed.DEMO_COUNT).map { pos ->
            rule.onNodeWithTag("tile_$pos", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
        }
        val lefts = tiles.map { it.left }.distinct()
        val widths = tiles.map { it.width }
        val heights = tiles.map { it.height }
        val widthSpread = widths.max() - widths.min()
        val heightSpread = heights.max() - heights.min()
        val numberNodes = (1..Ds1DemoSeed.DEMO_COUNT)
            .count { n ->
                rule.onAllNodesWithText(n.toString(), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        val ad = rule.onNodeWithTag("ad_placeholder", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val expectedAd = (ThemeTokens.adBannerHeightDp.value * density).roundToInt()
        val decor = rule.activity.window.decorView.height
        val j = JSONObject()
            .put("density", density.toDouble())
            .put("tile_count", tiles.size)
            .put("columns_left_px", lefts)
            .put("widths_px", widths)
            .put("heights_px", heights)
            .put("width_spread_px", widthSpread.toDouble())
            .put("height_spread_px", heightSpread.toDouble())
            .put("position_number_nodes", numberNodes)
            .put("tiles", demoTiles.joinToString(", ") { "${it.position}:${it.name}" })
            .put("displayed_order", Ds1DemoSeed.NAMES.joinToString("; ") { n ->
                val b = rule.onAllNodesWithText(n, useUnmergedTree = true)
                    .fetchSemanticsNodes().firstOrNull()?.boundsInRoot
                "$n@${b?.let { "${it.top},${it.left}" } ?: "absent"}"
            })
            .put("themes", themeInfo)
            .put("ad_placeholder", JSONObject()
                .put("height_px", ad.height.toDouble())
                .put("expected_50dp_px", expectedAd.toDouble())
                .put("bottom_px", ad.bottom.toDouble())
                .put("window_height_px", decor.toDouble()))
        val checks = JSONObject()
            .put("two_columns", lefts.size == 2)
            .put("equal_widths_pm2", widthSpread <= 2f)
            .put("equal_heights_pm2", heightSpread <= 2f)
            .put("no_position_numbers", numberNodes == 0)
            .put("ad_bar_50dp_at_bottom",
                abs(ad.height - expectedAd) <= 2 && abs(ad.bottom - decor) <= 2)
        return j.put("checks", checks)
    }
}

/** DS1 §3.2/§3.7: main screen, LIGHT palette. */
@RunWith(AndroidJUnit4::class)
class Ds1GridLightDemoTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
                Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java),
            ),
        ) { r ->
            var captured: MainActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "MainActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()

    @Test
    fun gridShotsAndChecks() = Ds1GridShots.capture(rule, ctx, ThemeMode.LIGHT, "mech_grid.json")

    companion object {
        @BeforeClass
        @JvmStatic
        fun seedAndTheme() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            Ds1DemoSeed.seed(ctx)
            Ds1DemoSeed.persistTheme(ctx, ThemeMode.LIGHT)
        }
    }
}

/** DS1 §3.2/§3.7: main screen, DARK palette. */
@RunWith(AndroidJUnit4::class)
class Ds1GridDarkDemoTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<MainActivity>(
                Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java),
            ),
        ) { r ->
            var captured: MainActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "MainActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()

    @Test
    fun gridShotsAndChecks() = Ds1GridShots.capture(rule, ctx, ThemeMode.DARK, "mech_grid_dark.json")

    companion object {
        @BeforeClass
        @JvmStatic
        fun seedAndTheme() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            Ds1DemoSeed.seed(ctx)
            Ds1DemoSeed.persistTheme(ctx, ThemeMode.DARK)
        }
    }
}

/** Shared editor capture + §3.7 machine checks (one palette per invocation). */
object Ds1EditorShots {

    /** Bare screen-background points (normalized): top bar centre and its
     *  right end — above the preview row in both palettes. */
    private val EDITOR_BG_POINTS = listOf(0.5f to 0.02f, 0.95f to 0.02f)

    fun capture(
        rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity>,
        ctx: TestApp,
        theme: ThemeMode,
        mechName: String,
    ) {
        val out = File(ctx.filesDir, "ds1").apply { mkdirs() }
        File(out, "editor_${theme.tag}.png").delete()
        val gory = Ds1DemoSeed.tileAt(Ds1DemoSeed.GORY_POS)
        Ds1DemoSeed.awaitPeaks(ctx, gory.audioUri!!)
        rule.waitForIdle()
        val density = rule.activity.resources.displayMetrics.density
        val nightMask = rule.activity.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val bmp = Ds1DemoSeed.shot()
        val probe = Ds1DemoSeed.bgProbe(bmp, EDITOR_BG_POINTS)
        val png = Ds1DemoSeed.pngOf(bmp)
        bmp.recycle()
        File(out, "editor_${theme.tag}.png").writeBytes(png)
        val themeInfo = JSONObject().put(theme.tag, JSONObject()
            .put("bg_probe", probe)
            .put("night_mask", nightMask)
            .put("shot_sha256", Ds1DemoSeed.sha256(png)))
        File(out, mechName)
            .writeText(editorChecks(rule, density, themeInfo).toString(2))
    }

    /** §3.7 machine checks on the settings top row and the playback row
     *  (DS2 §3.2–3.8): preview, scheme and colour grid share their tops ±2 px,
     *  the row height equals the preview height ±2 px, eight colour circles in
     *  two columns, five equal-width playback buttons ±2 px. */
    private fun editorChecks(
        rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity>,
        density: Float,
        themeInfo: JSONObject,
    ): JSONObject {
        fun bounds(tag: String) =
            rule.onNodeWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
        val preview = bounds("tile_1")
        val circles = TileColor.entries.map { bounds("btn_color_${it.key}") }
        val first = circles.first()
        val last = circles.last()
        val cell = bounds("poscell_1")
        val playTags = listOf(
            "btn_play_from_start", "btn_play_from_pointer", "btn_play_last4s",
            "btn_play_stop", "btn_reset_clip",
        )
        val playWidths = playTags.map { bounds(it).width }
        val topSpread = maxOf(
            abs(first.top - preview.top),
            abs(cell.top - preview.top),
        )
        val rowHeight = last.bottom - first.top
        val heightDelta = abs(rowHeight - preview.height)
        val playSpread = playWidths.max() - playWidths.min()
        val j = JSONObject()
            .put("density", density.toDouble())
            .put("preview", JSONObject()
                .put("top_px", preview.top.toDouble())
                .put("height_px", preview.height.toDouble()))
            .put("color_column", JSONObject()
                .put("first_top_px", first.top.toDouble())
                .put("last_bottom_px", last.bottom.toDouble())
                .put("circle_diameters_px", circles.map { it.width.toDouble() }))
            .put("minimap_first_cell_top_px", cell.top.toDouble())
            .put("top_spread_px", topSpread.toDouble())
            .put("row_height_px", rowHeight.toDouble())
            .put("row_vs_preview_height_px", heightDelta.toDouble())
            .put("play_widths_px", playWidths)
            .put("play_width_spread_px", playSpread.toDouble())
            .put("themes", themeInfo)
        val checks = JSONObject()
            .put("eight_color_circles", circles.size == 8)
            .put("top_row_aligned_pm2", topSpread <= 2f)
            .put("row_height_eq_preview_pm2", heightDelta <= 2f)
            .put("play_buttons_equal_pm2", playSpread <= 2f)
        return j.put("checks", checks)
    }
}

/** DS1 §3.2/§3.7: tile settings for «Горы», LIGHT palette. */
@RunWith(AndroidJUnit4::class)
class Ds1EditorLightDemoTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<EditorActivity>(
                Intent(ApplicationProvider.getApplicationContext(), EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, GORY_ID),
            ),
        ) { r ->
            var captured: EditorActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "EditorActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()

    @Test
    fun editorShotsAndChecks() =
        Ds1EditorShots.capture(rule, ctx, ThemeMode.LIGHT, "mech_editor.json")

    companion object {
        private var GORY_ID: String = ""

        @BeforeClass
        @JvmStatic
        fun seedAndTheme() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            Ds1DemoSeed.seed(ctx)
            GORY_ID = Ds1DemoSeed.tileAt(Ds1DemoSeed.GORY_POS).id
            Ds1DemoSeed.persistTheme(ctx, ThemeMode.LIGHT)
        }
    }
}

/** DS1 §3.2/§3.7: tile settings for «Горы», DARK palette. */
@RunWith(AndroidJUnit4::class)
class Ds1EditorDarkDemoTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<EditorActivity>(
                Intent(ApplicationProvider.getApplicationContext(), EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, GORY_ID),
            ),
        ) { r ->
            var captured: EditorActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "EditorActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()

    @Test
    fun editorShotsAndChecks() =
        Ds1EditorShots.capture(rule, ctx, ThemeMode.DARK, "mech_editor_dark.json")

    companion object {
        private var GORY_ID: String = ""

        @BeforeClass
        @JvmStatic
        fun seedAndTheme() {
            val ctx = ApplicationProvider.getApplicationContext<TestApp>()
            Ds1DemoSeed.seed(ctx)
            GORY_ID = Ds1DemoSeed.tileAt(Ds1DemoSeed.GORY_POS).id
            Ds1DemoSeed.persistTheme(ctx, ThemeMode.DARK)
        }
    }
}