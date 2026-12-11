package io.github.alexolvin.partypad

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * UX2 §3 CONTROL tests E2/E5/E6 on the new editor (no Save button, no section
 * headings):
 *  - E2: every change (name, colour, framing, clip, photo, position) lands in
 *    the store even when the editor is closed immediately after it — the
 *    instant writes plus the destroy-flush must not lose anything.
 *  - E5: every icon button carries a localized contentDescription and a
 *    >= 48 dp touch target (ru and en strings both present).
 *  - E6: none of the removed section headings (§3.1.1) is on the screen; the
 *    «Имя»/«Name» placeholder is allowed inside the preview tile only.
 *
 * Framing changes are driven by the double-tap reset (the injected pinch does
 * not reach `detectTransformGestures` in the instrumented process — the same
 * limitation U2DragTest documents); the seeded non-identity transform makes the
 * reset an observable change.
 */
@RunWith(AndroidJUnit4::class)
class UX2EditorControlTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<EditorActivity>(
                Intent(ApplicationProvider.getApplicationContext(), EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, UX2Seed.TILE_ID),
            )
        ) { r ->
            var captured: EditorActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "EditorActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = ctx.container as TestAppContainer

    companion object {
        @BeforeClass
        @JvmStatic
        fun seed() {
            UX2Seed.seed(ApplicationProvider.getApplicationContext<TestApp>())
        }
    }

    @Test
    fun e2_everyChangeSurvivesImmediateClose() {
        // Name typed on the preview.
        rule.onNodeWithTag("field_name").performScrollTo()
        rule.onNodeWithTag("field_name").performTextClearance()
        rule.onNodeWithTag("field_name").performTextInput("Ann")
        // Colour swatch (UX4 §2.1: the tile was seeded BLUE, the click moves
        // it to PINK — an observable change for the E2 read-back).
        rule.onNodeWithTag("btn_color_pink").performClick()
        // Framing: double-tap resets the seeded transform to identity.
        // Two pitfalls established by the 2026-12-07 delivery probes:
        //  - The tap detector's pointerInput coroutine only reaches its
        //    awaitFirstDown state while the FIRST injection transaction
        //    runs (it armed 9-27 ms after the first click was injected,
        //    never earlier — not during waitForIdle, not during a real-time
        //    sleep: the coroutine runs on the test scheduler, which the
        //    harness only drives while injecting). So one warm-up click
        //    arms the detector before the real double tap.
        //  - The tap gap must live in the INJECTED event time and exceed
        //    doubleTapMinTime: awaitSecondDown drops any second down with
        //    uptimeMillis < firstUp.uptimeMillis + doubleTapMinTime and
        //    keeps waiting for a later one (TapGestureDetector.kt).
        //    Back-to-back click() injections land 2-16 ms apart and are
        //    always dropped. doubleClick() injects a gap of
        //    (doubleTapMinTime + doubleTapTimeout) / 2 by advancing the
        //    event clock — inside the detector's window.
        rule.onNodeWithTag("tile_${UX2Seed.TILE_POSITION + 1}").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithTag("tile_${UX2Seed.TILE_POSITION + 1}").performTouchInput { click() }
        rule.waitForIdle()
        rule.onNodeWithTag("tile_${UX2Seed.TILE_POSITION + 1}").performTouchInput {
            doubleClick()
        }
        rule.waitForIdle()
        // Clip: the +0.1 s nudge moves Start (START_MS seeded; UX4 §2.4 gave
        // each boundary its own «◀ ▶» pair).
        rule.onNodeWithTag("btn_nudge_start_plus").performScrollTo()
        rule.onNodeWithTag("btn_nudge_start_plus").performClick()
        rule.waitForIdle()
        // Photo: pencil -> sheet -> delete.
        rule.onNodeWithTag("btn_photo_edit").performScrollTo()
        rule.onNodeWithTag("btn_photo_edit").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("btn_photo_delete").performClick()
        rule.waitForIdle()
        // Position: mini-map cell 2 (index 1).
        rule.onNodeWithTag("poscell_2").performScrollTo()
        rule.onNodeWithTag("poscell_2").performClick()
        rule.waitForIdle()

        // Close immediately (system back) — nothing may be lost (§3.1.2).
        // The scenario launched the editor as the ONLY activity, so Espresso's
        // pressBack (which insists on a resumed activity left behind) reports
        // "Pressed back and killed the app"; inject the raw back key instead.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

        val tile = awaitTile {
            it.name == "Ann" && it.color == TileColor.PINK &&
                it.photoTransform == PhotoTransform.Identity &&
                it.startMs == UX2Seed.START_MS + 100L &&
                it.photoPath == null && it.position == 1
        }
        // On failure the message carries the stored tile: which of the six
        // changes did not land is the whole diagnosis.
        val actual = runBlocking {
            container.tileRepository.loadAll().firstOrNull { it.id == UX2Seed.TILE_ID }
        }
        assertNotNull("E2 state did not converge; actual=$actual", tile)
    }

    @Test
    fun e5_iconButtonsHaveLocalizedDescriptionsAnd48dpTouch() {
        val density = rule.activity.resources.displayMetrics.density
        val minPx = 48f * density
        val tags = listOf(
            "btn_photo_edit" to R.string.editor_photo_edit,
            "btn_nudge_start_minus" to R.string.editor_waveform_start_minus,
            "btn_nudge_start_plus" to R.string.editor_waveform_start_plus,
            "btn_nudge_end_minus" to R.string.editor_waveform_end_minus,
            "btn_nudge_end_plus" to R.string.editor_waveform_end_plus,
            "btn_color_blue" to R.string.editor_color_cd_blue,
            "btn_color_pink" to R.string.editor_color_cd_pink,
            "btn_color_orange" to R.string.editor_color_cd_orange,
            "btn_color_grey" to R.string.editor_color_cd_grey,
            "btn_color_violet" to R.string.editor_color_cd_violet,
            "btn_color_teal" to R.string.editor_color_cd_teal,
            "btn_color_green" to R.string.editor_color_cd_green,
            "btn_color_red" to R.string.editor_color_cd_red,
        )
        // DS1 §3.7 derives the color circles from the preview-face height
        // (editorColorCircleDp is a cap, not a floor): on a 360 dp-wide device
        // the column is ~146 dp and the circles ~28 dp, so the swatches carry
        // the description + non-empty-box contract, while the 48 dp touch
        // check applies to the icon buttons below.
        val swatchNames = tags.filter { it.first.startsWith("btn_color_") }.map { it.first }.toSet()
        val iconTags = tags.filterNot { it.first.startsWith("btn_color_") }
        for ((tag, res) in tags) {
            rule.onNodeWithTag(tag).performScrollTo()
            rule.waitForIdle()
            // The description reaches the accessibility tree as the node's
            // content-desc; find it there (stable API) and measure its bounds.
            val expected = ctx.getString(res)
            val node = pollContentDesc(tag, expected)
            val r = android.graphics.Rect().also { node.getBoundsInScreen(it) }
            if (tag in swatchNames) {
                assertTrue(
                    "$tag swatch has empty bounds: ${r.width()}x${r.height()}",
                    r.width() > 0 && r.height() > 0,
                )
            } else {
                assertTrue(
                    "$tag touch target too small: ${r.width()}x${r.height()} < $minPx",
                    r.width() >= minPx && r.height() >= minPx,
                )
            }
            node.recycle()
            // Both locales carry a non-blank string for the key (E5: ru и en).
            assertTrue(resolved(res, Locale("ru", "RU")).isNotBlank())
            assertTrue(resolved(res, Locale("en", "US")).isNotBlank())
        }
        // DS2 §3.8: the playback row is five equal-width 56 dp icon buttons
        // (each ≥ 48 dp), so the touch-size check applies to all of them.
        for (tag in listOf(
            "btn_play_from_start", "btn_play_from_pointer", "btn_play_last4s",
            "btn_play_stop", "btn_reset_clip",
        )) {
            rule.onNodeWithTag(tag).performScrollTo()
            rule.waitForIdle()
            val bounds = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$tag touch target too small: ${bounds.width}x${bounds.height} < $minPx",
                bounds.width >= minPx && bounds.height >= minPx,
            )
        }
        // The sheet tiles are the other icon buttons (§3.3.1): they carry a
        // visible label, so the touch size is the requirement here.
        rule.onNodeWithTag("btn_photo_edit").performClick()
        rule.waitForIdle()
        for (tag in listOf("btn_photo_take", "btn_photo_choose")) {
            val bounds = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "$tag sheet tile too small: ${bounds.width}x${bounds.height}",
                bounds.width >= minPx && bounds.height >= minPx,
            )
        }
    }

    @Test
    fun e6_removedHeadingsAbsent() {
        val forbidden = listOf(
            "Photo", "Name", "Gender", "Position", "Track", "Waveform", "Save", "Edit tile",
            "Фото", "Имя", "Пол", "Позиция", "Трек", "Волна", "Сохранить",
            "Редактирование плитки",
        )
        // The placeholder may only appear inside the preview tile. The tile
        // position may already be moved by an earlier test in this class.
        val pos = runBlocking {
            container.tileRepository.loadAll().first { it.id == UX2Seed.TILE_ID }.position
        }
        val preview = rule.onNodeWithTag("tile_${pos + 1}")
            .fetchSemanticsNode().boundsInRoot
        val texts = mutableListOf<Pair<String, android.graphics.Rect>>()
        val root = activeRoot()
        collectTexts(root, texts)
        val previewBox = android.graphics.Rect(
            preview.left.toInt(), preview.top.toInt(),
            preview.right.toInt(), preview.bottom.toInt(),
        )
        for (text in forbidden) {
            texts.filter { it.first == text }.forEach { (_, b) ->
                val insidePreview = previewBox.contains(b.centerX(), b.centerY())
                assertTrue("heading '$text' still on screen at $b", insidePreview)
            }
        }
    }

    /**
     * The active window's accessibility root, retried. On the first instrumented
     * test the a11y bridge is not connected yet and `rootInActiveWindow` returns
     * null for a short while — the E6 "no active window" failure.
     */
    private fun activeRoot(): android.view.accessibility.AccessibilityNodeInfo {
        val ua = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.elapsedRealtime() + UX2Seed.TIMEOUT_MS
        var root: android.view.accessibility.AccessibilityNodeInfo? = null
        while (root == null && SystemClock.elapsedRealtime() < deadline) {
            root = ua.rootInActiveWindow
            if (root == null) Thread.sleep(100)
        }
        return checkNotNull(root) { "no active window" }
    }

    /** Depth-first search for the node carrying [desc] as contentDescription. */
    private fun findByContentDesc(
        info: android.view.accessibility.AccessibilityNodeInfo,
        desc: String,
    ): android.view.accessibility.AccessibilityNodeInfo? {
        if (info.contentDescription?.toString() == desc) return info
        for (i in 0 until info.childCount) {
            val child = info.getChild(i) ?: continue
            val found = findByContentDesc(child, desc)
            child.recycle()
            if (found != null) return found
        }
        return null
    }

    /**
     * The a11y node carrying [desc], polled: after `performScrollTo` the
     * platform accessibility tree lags the compose tree for a moment, so a
     * single read can miss a freshly scrolled node (the E5 colour-swatch miss).
     * On timeout the failure carries the descriptions actually in the tree.
     */
    private fun pollContentDesc(
        tag: String,
        desc: String,
    ): android.view.accessibility.AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + UX2Seed.TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val found = findByContentDesc(activeRoot(), desc)
            if (found != null) return found
            Thread.sleep(150)
        }
        throw IllegalStateException(
            "$tag: no node with contentDescription '$desc'; a11y tree has: " +
                collectDescs(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow),
        )
    }

    /** Every contentDescription in the tree — diagnosis for [pollContentDesc]. */
    private fun collectDescs(
        info: android.view.accessibility.AccessibilityNodeInfo?,
    ): List<String> {
        if (info == null) return emptyList()
        val out = mutableListOf<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo) {
            n.contentDescription?.toString()?.let { out.add(it) }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c)
                c.recycle()
            }
        }
        walk(info)
        info.recycle()
        return out.take(60)
    }

    /** Collects every node's text and on-screen box from the a11y tree. */
    private fun collectTexts(
        info: android.view.accessibility.AccessibilityNodeInfo,
        out: MutableList<Pair<String, android.graphics.Rect>>,
    ) {
        info.text?.toString()?.let { t ->
            val r = android.graphics.Rect().also { info.getBoundsInScreen(it) }
            out.add(t to r)
        }
        for (i in 0 until info.childCount) {
            val child = info.getChild(i) ?: continue
            collectTexts(child, out)
            child.recycle()
        }
    }

    // --- helpers -------------------------------------------------------------

    private fun awaitTile(predicate: (Tile) -> Boolean): Tile? {
        val deadline = SystemClock.elapsedRealtime() + UX2Seed.TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val t = runBlocking {
                container.tileRepository.loadAll().firstOrNull { it.id == UX2Seed.TILE_ID }
            }
            if (t != null && predicate(t)) return t
            Thread.sleep(100)
        }
        return null
    }

    private fun resolved(res: Int, locale: Locale): String {
        val config = Configuration(ctx.resources.configuration)
        config.setLocale(locale)
        return ctx.createConfigurationContext(config).getString(res)
    }
}

/**
 * UX2 §3 CONTROL test E4: a mini-map tap moves the tile with remove+insert
 * semantics ([io.github.alexolvin.partypad.domain.PositionMover]) — the store
 * order after the tap must be the list with the tile taken out and re-inserted
 * at the tapped index, not a swap.
 */
@RunWith(AndroidJUnit4::class)
class UX2PositionMoveTest {

    @get:Rule
    val rule: AndroidComposeTestRule<ActivityScenarioRule<EditorActivity>, EditorActivity> =
        AndroidComposeTestRule(
            ActivityScenarioRule<EditorActivity>(
                Intent(ApplicationProvider.getApplicationContext(), EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_TILE_ID, UX2Seed.ID_A),
            )
        ) { r ->
            var captured: EditorActivity? = null
            r.scenario.onActivity { captured = it }
            checkNotNull(captured) { "EditorActivity not set" }
        }

    private val ctx: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = ctx.container as TestAppContainer

    companion object {
        @BeforeClass
        @JvmStatic
        fun seed() {
            UX2Seed.seed(ApplicationProvider.getApplicationContext<TestApp>())
        }
    }

    @Test
    fun e4_miniMapTapMovesTileRemoveInsert() {
        // A sits at position 1 (1-based 2); C at 3 (1-based 4).
        rule.onNodeWithTag("poscell_${UX2Seed.ID_C_POSITION + 1}").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithTag("poscell_${UX2Seed.ID_C_POSITION + 1}").performClick()
        val deadline = SystemClock.elapsedRealtime() + UX2Seed.TIMEOUT_MS
        var ids = emptyList<String>()
        while (SystemClock.elapsedRealtime() < deadline) {
            ids = runBlocking { container.tileRepository.loadAll().map { it.id } }
            if (ids == listOf(UX2Seed.TILE_ID, UX2Seed.ID_B, UX2Seed.ID_C, UX2Seed.ID_A)) return
            Thread.sleep(100)
        }
        assertEquals(
            "remove+insert order",
            listOf(UX2Seed.TILE_ID, UX2Seed.ID_B, UX2Seed.ID_C, UX2Seed.ID_A),
            ids,
        )
    }
}

/** The seed shared by the UX2 editor control tests. */
object UX2Seed {
    const val TILE_ID = "ux2-e2-tile"
    const val ID_A = "ux2-e4-a"
    const val ID_B = "ux2-e4-b"
    const val ID_C = "ux2-e4-c"
    // The default grid is 5x2 = 10 slots (0-based positions 0..9). Seeding
    // beyond the window orphans the tiles: the mini-map (and the grid) only
    // render positions 0..N-1, so E2/E4 saw an empty field. 0..3 keeps the four
    // test tiles visible and unambiguous inside the window.
    const val TILE_POSITION = 0
    const val ID_A_POSITION = 1
    const val ID_B_POSITION = 2
    const val ID_C_POSITION = 3
    const val START_MS = 2000L
    const val DURATION_MS = 10000L
    const val TIMEOUT_MS = 5000L
    const val ASSET = "ladder_test.wav"

    @JvmStatic
    fun seed(ctx: TestApp) {
        val container = ctx.container as TestAppContainer
        val file = File(ctx.filesDir, "audio/$ASSET")
        if (!file.exists() || file.length() == 0L) {
            file.parentFile?.mkdirs()
            ctx.assets.open(ASSET).use { i ->
                file.outputStream().use { o -> i.copyTo(o) }
            }
        }
        val audio = Uri.fromFile(file).toString()
        // Photo for the E2 delete step.
        val photos = File(ctx.filesDir, "photos").apply { mkdirs() }
        val photoFile = File(photos, "ux2-e2.jpg")
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.JPEG, 90, photoFile.outputStream())
        val tiles = listOf(
            Tile(
                id = TILE_ID,
                position = TILE_POSITION,
                name = "Old",
                color = TileColor.BLUE,
                photoPath = "photos/ux2-e2.jpg",
                photoTransform = PhotoTransform(1.5f, 0.1f, -0.2f),
                audioUri = audio,
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
                startMs = START_MS,
                endMs = DURATION_MS,
            ),
            Tile(
                id = ID_A,
                position = ID_A_POSITION,
                name = "A",
                audioUri = audio,
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
            ),
            Tile(
                id = ID_B,
                position = ID_B_POSITION,
                name = "B",
                audioUri = audio,
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
            ),
            Tile(
                id = ID_C,
                position = ID_C_POSITION,
                name = "C",
                audioUri = audio,
                audioDisplayName = ASSET,
                audioDurationMs = DURATION_MS,
            ),
        )
        // Positions 0..3 hold exactly this test's tiles (the 28 fixtures are
        // deleted so the mini-map and the grid window stay unambiguous).
        runBlocking {
            container.database.tiles().deleteAll()
            container.tileRepository.upsertAll(tiles)
        }
    }
}

