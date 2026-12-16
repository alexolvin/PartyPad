package io.github.alexolvin.partypad

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DEL1: the delete-tile button under the equalizer. With the confirmation the
 * tile row is removed, the remaining rows compact their positions and the
 * store is topped back up to [Tunables.totalTiles] empty rows; the tile's
 * photo file is deleted; the editor finishes back to the grid. «Отмена»
 * leaves everything untouched.
 */
@RunWith(AndroidJUnit4::class)
class Del1DeleteFlowTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val base: Context = ApplicationProvider.getApplicationContext()
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = app.container

    private lateinit var scenario: ActivityScenario<EditorActivity>
    private var photoFile: File? = null
    private var photoFile2: File? = null

    @Before
    fun setUp() {
        runBlocking {
            container.tileRepository.replaceWith(
                listOf(
                    Tile(id = "del1-t0", position = 0, name = "Alpha", photoPath = "del1-photo.jpg"),
                    Tile(id = "del1-t1", position = 1, name = "Beta", photoPath = "del1-photo2.jpg"),
                ),
            )
        }
        photoFile = File(base.filesDir, "del1-photo.jpg").apply { writeText("x") }
        photoFile2 = File(base.filesDir, "del1-photo2.jpg").apply { writeText("x") }
    }

    @After
    fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
        photoFile?.delete()
        photoFile2?.delete()
    }

    private fun openEditor(id: String) {
        val intent = Intent(base, EditorActivity::class.java)
            .putExtra(EditorActivity.EXTRA_TILE_ID, id)
        scenario = ActivityScenario.launch(intent)
    }

    private fun store(): List<Tile> =
        runBlocking { container.tileRepository.loadAll() }

    @Test
    fun confirmDeletesTileCompactsAndRemovesPhotoFile() {
        openEditor("del1-t0")
        composeRule.onNodeWithTag("btn_delete_tile").performClick()
        composeRule.onNodeWithTag("delete_confirm_dialog").assertExists()
        composeRule.onNodeWithTag("btn_delete_confirm").performClick()

        composeRule.waitUntil(5_000) {
            scenario.state == Lifecycle.State.DESTROYED
        }
        val tiles = store()
        assertEquals(Tunables.totalTiles, tiles.size)
        assertEquals("Beta", tiles.first { it.position == 0 }.name)
        assertEquals("", tiles.first { it.position == 1 }.name)
        assertTrue("photo file must be deleted", !photoFile!!.exists())
        assertTrue("surviving tile's photo file must remain", photoFile2!!.exists())
    }

    @Test
    fun cancelLeavesStoreUntouched() {
        openEditor("del1-t0")
        composeRule.onNodeWithTag("btn_delete_tile").performClick()
        composeRule.onNodeWithTag("btn_delete_cancel").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("delete_confirm_dialog")
                .fetchSemanticsNodes().isEmpty()
        }
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
        val tiles = store()
        assertEquals("Alpha", tiles.first { it.position == 0 }.name)
        assertEquals("Beta", tiles.first { it.position == 1 }.name)
        assertTrue("photo file must survive cancel", photoFile!!.exists())
    }

    @Test
    fun deleteMiddleTileCompactsPositions() {
        openEditor("del1-t1")
        composeRule.onNodeWithTag("btn_delete_tile").performClick()
        composeRule.onNodeWithTag("btn_delete_confirm").performClick()
        composeRule.waitUntil(5_000) {
            scenario.state == Lifecycle.State.DESTROYED
        }
        val tiles = store()
        assertEquals(Tunables.totalTiles, tiles.size)
        assertEquals("Alpha", tiles.first { it.position == 0 }.name)
        // Beta's own photo is deleted; the surviving tile's photo must remain.
        assertTrue("deleted tile's photo file must be removed", !photoFile2!!.exists())
        assertTrue("surviving tile's photo file must remain", photoFile!!.exists())
    }
}