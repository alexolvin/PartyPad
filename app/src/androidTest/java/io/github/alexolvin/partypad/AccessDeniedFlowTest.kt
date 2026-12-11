package io.github.alexolvin.partypad

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.media.AudioBind
import io.github.alexolvin.partypad.media.AudioImporter
import io.github.alexolvin.partypad.ui.editor.EditorActivity
import kotlinx.coroutines.flow.first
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
 * WP4 §3.6 (branch §3.4): the provider's answer is replaced by a
 * [SecurityException] — the «Разрешить»/«Отмена» dialog must appear; after the
 * tree is granted the tile stores the URI built FROM THE TREE and survives a
 * restart; a memorized tree rebinds the next file of the folder silently;
 * «Отмена» leaves the tile without a track.
 *
 * The overridable provider seam is the grant take ([AudioImporter.takePersistable]
 * — the ContentResolver read methods are final): the scripted importer denies
 * the per-document take while the tree take succeeds. The read probes are NOT
 * scripted: they run against the real resolver on the test-owned authority and
 * fail with a NON-security exception, which is the «probe failed, bind
 * continues» branch of [AudioImporter].
 */
@RunWith(AndroidJUnit4::class)
class AccessDeniedFlowTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val base: Context = ApplicationProvider.getApplicationContext()
    private val app: TestApp get() = ApplicationProvider.getApplicationContext()
    private val container: TestAppContainer get() = app.container
    private val settings: SettingsDataStore get() = container.settings

    private val treeUri = Uri.parse("content://com.wp4.fake.documents/tree/primary%3AMusic")
    private val fileDocId = "primary:Music/track.mp3"
    private val siblingDocId = "primary:Music/second.mp3"
    private val fileUri =
        Uri.parse("content://com.wp4.fake.documents/document/primary%3AMusic%2Ftrack.mp3")
    private val siblingUri =
        Uri.parse("content://com.wp4.fake.documents/document/primary%3AMusic%2Fsecond.mp3")

    // The URIs the tree flow stores: built FROM THE TREE through the same
    // static the production documentUriFor uses, so the comparison never
    // depends on the builder's encoding details.
    private val fileUriFromTree =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, fileDocId)
    private val siblingUriFromTree =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, siblingDocId)

    private lateinit var importer: ScriptedImporter
    private lateinit var scenario: ActivityScenario<EditorActivity>

    private val lines = mutableListOf<String>()

    /** The scripted provider seam: denies the document take, grants the tree. */
    private class ScriptedImporter(context: Context) : AudioImporter(context) {
        val grantedTrees = mutableListOf<Uri>()
        var denyDocumentTake = true

        /** WP4 §3.4 (S20+): the post-grant tree probe still denies on Samsung. */
        var denyTreeProbe = false

        override fun takePersistable(uri: Uri) {
            when {
                uri.path?.startsWith("/tree/") == true -> grantedTrees += uri
                denyDocumentTake -> throw SecurityException("Permission Denial: take grant for $uri")
            }
        }

        override fun bindViaTree(uri: Uri): AudioBind {
            if (denyTreeProbe) throw SecurityException("Permission Denial: probe for $uri")
            return super.bindViaTree(uri)
        }
    }

    @Before
    fun setUp() {
        importer = ScriptedImporter(base)
        container.audioImporterOverride = importer
        runBlocking { settings.clearTreeGrants() }
        Diagnostics.sink = { lines.add(it) }
    }

    @After
    fun tearDown() {
        Diagnostics.sink = null
        container.audioImporterOverride = null
        if (::scenario.isInitialized) scenario.close()
    }

    private fun tileAt(position: Int): Tile =
        runBlocking { container.tileRepository.loadAll().first { it.position == position } }

    private fun openEditorAt(position: Int) {
        val tile = tileAt(position)
        val intent = Intent(base, EditorActivity::class.java)
            .putExtra(EditorActivity.EXTRA_TILE_ID, tile.id)
        scenario = ActivityScenario.launch(intent)
    }

    private fun dialogText(): String = base.getString(R.string.access_denied_message)

    private fun awaitCondition(what: String, condition: () -> Boolean) {
        try {
            composeRule.waitUntil(5_000) { condition() }
        } catch (e: AssertionError) {
            throw AssertionError("$what did not become true", e)
        }
    }

    /** The bind coroutine raises the dialog asynchronously — wait for it. */
    private fun awaitDialogShown() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(dialogText()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(dialogText()).assertIsDisplayed()
    }

    @Test
    fun securityExceptionShowsTheDecisionDialog() {
        openEditorAt(0)
        scenario.onActivity { it.bindAudio(fileUri) }
        awaitDialogShown()
        // The tile keeps no track until the owner decides.
        assertEquals(null, tileAt(0).audioUri)
        // §3.2: the denial is journaled with class + message, the URI redacted.
        assertTrue(lines.any { it.contains("persistable grant take failed") })
        assertTrue(lines.any { it.contains("ex=java.lang.SecurityException") })
        assertTrue(lines.any { it.contains("msg=Permission Denial: take grant for <uri>") })
    }

    @Test
    fun cancelLeavesTheTileWithoutATrack() {
        openEditorAt(0)
        // A successful bind first, so «Отмена» has something to clear.
        importer.denyDocumentTake = false
        scenario.onActivity { it.bindAudio(fileUri) }
        awaitCondition("the first bind to persist") { tileAt(0).audioUri == fileUri.toString() }
        importer.denyDocumentTake = true
        scenario.onActivity { it.bindAudio(siblingUri) }
        awaitDialogShown()
        scenario.onActivity { it.onAccessDeniedCancel() }
        awaitCondition("the cancel to clear the track") { tileAt(0).audioUri == null }
    }

    @Test
    fun treeGrantBindsFromTheTreeAndSurvivesRestart() {
        openEditorAt(0)
        scenario.onActivity { it.bindAudio(fileUri) }
        awaitDialogShown()
        val beforeGrant = lines.size
        scenario.onActivity { it.onTreePicked(treeUri) }
        // The stored URI is the one built from the tree (same document id here).
        awaitCondition("the tree bind to persist") {
            tileAt(0).audioUri == fileUriFromTree.toString()
        }
        assertTrue(
            "the tree must be memorized",
            runBlocking { settings.audioTreeGrants.first() }.contains(treeUri.toString()),
        )
        scenario.recreate()
        awaitCondition("the rebuilt editor") {
            tileAt(0).audioUri == fileUriFromTree.toString()
        }
        // §3.2: after the grant the journal carries no further denial.
        assertFalse(
            "no denial after the tree grant",
            lines.drop(beforeGrant).any { it.contains("denied") },
        )
    }

    @Test
    fun deniedTreeProbeAfterGrantLeavesTheTileWithoutACrash() {
        openEditorAt(0)
        // A successful bind first, so the denial has something to clear.
        importer.denyDocumentTake = false
        scenario.onActivity { it.bindAudio(fileUri) }
        awaitCondition("the first bind to persist") { tileAt(0).audioUri == fileUri.toString() }
        importer.denyDocumentTake = true
        importer.denyTreeProbe = true
        scenario.onActivity { it.bindAudio(siblingUri) }
        awaitDialogShown()
        // The grant is taken, but the probe still denies (the S20+ case) — the
        // editor survives and the tile ends without a track instead of a FATAL.
        scenario.onActivity { it.onTreePicked(treeUri) }
        awaitCondition("the denied tree bind to clear the track") { tileAt(0).audioUri == null }
    }

    @Test
    fun memorizedTreeBindsTheNextFileSilently() {
        openEditorAt(0)
        scenario.onActivity { activity -> runBlocking { activity.treeAccess.grantTree(treeUri) } }
        lines.clear()
        scenario.onActivity { it.bindAudio(siblingUri) }
        // No dialog: the memorized tree covers the folder.
        composeRule.onNodeWithText(dialogText()).assertDoesNotExist()
        awaitCondition("the silent tree bind") {
            tileAt(0).audioUri == siblingUriFromTree.toString()
        }
        assertTrue(lines.none { it.contains("take failed") })
    }
}