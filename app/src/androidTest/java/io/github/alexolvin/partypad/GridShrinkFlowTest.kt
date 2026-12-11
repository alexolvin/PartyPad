package io.github.alexolvin.partypad

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.defaultTiles
import io.github.alexolvin.partypad.domain.hasData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * REL1 §1: the grid-shrink UI flow, instrumented on Xiaomi — the task checks
 * (a), (b), (c-lifecycle) and (d) over the real stepper and the confirmation
 * dialog (in-memory DB via [TestAppContainer]). The exact single-step plans
 * (10→6, 10→4 with K=6 and №5–№10) are [GridShrinkerTest] on the JVM; here the
 * stepper applies one size step at a time, so the assertions are the cumulative
 * final state plus the dialog behaviour:
 *
 *  (a) silent shrink — no dialog, the data tiles end up inside the new window;
 *  (b) the overflow dialog — the message carries the plan's K and numbers
 *      (computed from the device-locale resources, so the check is
 *      locale-independent); «Отмена» reads back unchanged; «Удалить и
 *      уменьшить» applies the plan;
 *  (c) «Сохранить копию» — the dialog closes for the picker and comes back
 *      (the picker is cancelled with BACK; the real `.ppad` write behind the
 *      picker is PpadBackupTest's export round-trip);
 *  (d) growth — no dialog, the data untouched.
 */
@RunWith(AndroidJUnit4::class)
class GridShrinkFlowTest {

    @get:Rule
    val rule: AndroidComposeTestRule<*, MainActivity> = createAndroidComposeRule<MainActivity>()

    private val container get() = P2Setup.container()

    // ---- helpers -------------------------------------------------------------

    /** Clean store: 28 empty tiles, [dataAt] carries the name n<pos>; 5×2 grid. */
    private fun seed(vararg dataAt: Int) = runBlocking {
        val c = container
        c.database.withTransaction {
            c.database.tiles().deleteAll()
            c.tileRepository.upsertAll(
                defaultTiles().map {
                    if (it.position in dataAt) it.copy(name = "n${it.position}") else it
                },
            )
        }
        c.settings.setGridLong(Tunables.gridLongDefault)
        c.settings.setGridShort(Tunables.gridShortDefault)
    }

    private fun rows(): List<Tile> = runBlocking { container.tileRepository.loadAll() }

    private fun gridSize(): Pair<Int, Int> = runBlocking {
        container.settings.gridLong.first() to container.settings.gridShort.first()
    }

    private fun dialogVisible(): Boolean =
        rule.onAllNodesWithTag("shrink_dialog_message").fetchSemanticsNodes().isNotEmpty()

    private fun dialogMessage(): String {
        val node = rule.onNodeWithTag("shrink_dialog_message").fetchSemanticsNode()
        val texts: List<androidx.compose.ui.text.AnnotatedString>? =
            node.config[SemanticsProperties.Text]
        return texts?.joinToString("") { it.text } ?: ""
    }

    /** Run a shell command through the UiAutomation and drain its output. */
    private fun shell(cmd: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        try {
            return java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }.toString(Charsets.UTF_8)
        } finally {
            pfd.close()
        }
    }

    private fun openSettings() {
        awaitTrue("the gear button") {
            rule.onAllNodesWithTag("btn_settings").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("btn_settings").performClick()
        awaitTrue("the settings screen") {
            rule.onAllNodesWithTag("row_grid_size").fetchSemanticsNodes().isNotEmpty()
        }
        // DS4 §3: the steppers live inside the grid-size bottom sheet.
        rule.onNodeWithTag("row_grid_size").performClick()
        awaitTrue("the grid sheet") {
            rule.onAllNodesWithTag("stepper_long_minus").fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Poll [cond] until true (no idle wait — the picker may hold the focus). */
    private fun awaitTrue(what: String, timeoutMs: Long = 8000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (runCatching(cond).getOrDefault(false)) return
            Thread.sleep(100)
        }
        fail("timeout waiting for: $what")
    }

    // ---- (a): the silent shrink ------------------------------------------------

    @Test
    fun silentShrinkMovesDataWithoutDialog() {
        seed(2, 7, 9)
        openSettings()

        // Step 10→8: only tile 9 sits outside the window; it takes the first
        // free position 0. Everything fits — no dialog.
        rule.onNodeWithTag("stepper_long_minus").performClick()
        awaitTrue("the 4x2 size applied") { gridSize() == (4 to 2) }
        assertFalse("no dialog when every data tile fits", dialogVisible())
        var byPos = rows().associateBy { it.position }
        assertEquals("n9", byPos[0]?.name)
        assertEquals("n2", byPos[2]?.name)
        assertEquals("n7", byPos[7]?.name)
        assertFalse(byPos[9]?.hasData ?: true)

        // Step 8→6: tile 7 moves to the first free position inside the window.
        rule.onNodeWithTag("stepper_long_minus").performClick()
        awaitTrue("the 3x2 size applied") { gridSize() == (3 to 2) }
        assertFalse("no dialog when every data tile fits", dialogVisible())
        byPos = rows().associateBy { it.position }
        // Task (a): tile 2 stays in place, the moved 7 and 9 occupy the free
        // positions 0 and 1; nothing else carries data.
        val data = byPos.values.filter { it.hasData }
        assertEquals(setOf(0, 1, 2), data.map { it.position }.toSet())
        assertEquals(setOf("n2", "n7", "n9"), data.map { it.name }.toSet())
        assertEquals("n2", byPos[2]?.name)
        assertEquals(3 to 2, gridSize())
    }

    // ---- (b): the dialog, cancel and delete ------------------------------------

    @Test
    fun dialogCancelKeepsEverything() {
        seed(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        openSettings()

        // Step 10→8 with data on every position: tiles 8 and 9 sit outside
        // the window and no position is free — both overflow, the dialog.
        rule.onNodeWithTag("stepper_long_minus").performClick()
        awaitTrue("the shrink dialog") { dialogVisible() }
        // The message carries the plan's K=2 and the overflow list (positions
        // 8, 9 → the 1-based numbers with the seeded names), built from the
        // device locale's resources — the same construction the dialog uses
        // (number, then "(name)" when the name is non-empty), so the check is
        // locale-independent.
        val res = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val list = (8..9).joinToString(", ") { pos ->
            val number = res.getString(R.string.settings_grid_shrink_tile_number, pos + 1)
            "$number (n$pos)"
        }
        val expected = res.getQuantityString(
            R.plurals.settings_grid_shrink_warning,
            2,
            2,
            list,
        )
        assertEquals(expected, dialogMessage())

        // «Отмена» — the size stays, the read-back shows every row untouched.
        rule.onNodeWithTag("shrink_dialog_cancel").performClick()
        awaitTrue("the dialog gone") { !dialogVisible() }
        val byPos = rows().associateBy { it.position }
        for (pos in 0..9) assertEquals("n$pos", byPos[pos]?.name)
        assertEquals(5 to 2, gridSize())
    }

    @Test
    fun dialogDeleteAppliesThePlan() {
        seed(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        openSettings()

        rule.onNodeWithTag("stepper_long_minus").performClick()
        awaitTrue("the shrink dialog") { dialogVisible() }
        // «Удалить и уменьшить» — the plan applies: the two overflow tiles
        // (the largest numbers, positions 8 and 9) are deleted, 0..7 stay,
        // the size follows.
        rule.onNodeWithTag("shrink_dialog_delete").performClick()
        awaitTrue("the 4x2 size applied") { gridSize() == (4 to 2) }
        assertFalse(dialogVisible())
        val byPos = rows().associateBy { it.position }
        for (pos in 0..7) assertEquals("n$pos", byPos[pos]?.name)
        assertFalse(byPos[8]?.hasData ?: true)
        assertFalse(byPos[9]?.hasData ?: true)
        assertEquals(4 to 2, gridSize())
    }

    // ---- (c): «Сохранить копию» — the dialog lifecycle ---------------------------

    @Test
    fun saveCopyClosesDialogAndBringsItBack() {
        seed(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        openSettings()

        rule.onNodeWithTag("stepper_long_minus").performClick()
        awaitTrue("the shrink dialog") { dialogVisible() }
        // «Сохранить копию» yields the dialog to the system picker. The dialog
        // node cannot be observed while the picker holds the focus — the app is
        // in the background and the compose rule cannot query a stopped
        // activity — so the check is the dialog's return after the picker is
        // cancelled below.
        rule.onNodeWithTag("shrink_dialog_save_copy").performClick()
        // The picker opens asynchronously and needs a moment to resume and take
        // input focus. Cancel it with BACK, retrying while the picker stays the
        // resumed activity — the first BACK can land during the opening
        // transition (focus still on our activity) and be absorbed. `dumpsys
        // window` is unreliable on this device; `dumpsys activity activities`
        // is not, so the picker's presence is read from there.
        Thread.sleep(2500)
        fun resumedLines(): String = runCatching {
            shell("dumpsys activity activities").lines()
                .filter { it.contains("esumedActivity") }.joinToString(" ;; ")
        }.getOrDefault("")
        var attempts = 0
        var pickerGone = false
        while (attempts < 5 && !pickerGone) {
            shell("input keyevent KEYCODE_BACK")
            Thread.sleep(1000)
            attempts++
            pickerGone = !resumedLines().contains("documentsui")
        }
        if (!pickerGone) {
            fail("the SAF picker did not close on BACK | attempts=$attempts | resumed=" +
                resumedLines().take(300))
        }
        awaitTrue("the dialog came back", timeoutMs = 10000) { dialogVisible() }
        rule.waitForIdle()
        // Nothing was deleted while the copy was offered.
        val byPos = rows().associateBy { it.position }
        for (pos in 0..9) assertEquals("n$pos", byPos[pos]?.name)
        assertEquals(5 to 2, gridSize())
    }

    // ---- (d): the growth ----------------------------------------------------------

    @Test
    fun growthKeepsDataWithoutDialog() {
        seed(0, 1, 2, 3)
        runBlocking {
            container.settings.setGridLong(3)
            container.settings.setGridShort(2)
        }
        openSettings()

        // Step 3×2→4×2: growth never plans, never asks — the data is untouched.
        rule.onNodeWithTag("stepper_long_plus").performClick()
        awaitTrue("the 4x2 size applied") { gridSize() == (4 to 2) }
        assertFalse("growth never asks", dialogVisible())
        val byPos = rows().associateBy { it.position }
        for (pos in 0..3) assertEquals("n$pos", byPos[pos]?.name)
        for (pos in 4 until Tunables.totalTiles) assertFalse(byPos[pos]?.hasData ?: true)
        assertTrue(byPos.values.none { it.hasData && it.position > 3 })
    }
}