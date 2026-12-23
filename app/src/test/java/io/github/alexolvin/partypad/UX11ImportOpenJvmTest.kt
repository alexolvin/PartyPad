package io.github.alexolvin.partypad

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.backup.PpadBackup
import io.github.alexolvin.partypad.backup.PpadErrorKind
import io.github.alexolvin.partypad.backup.PpadException
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.AppDatabase
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * UX11 §4 / REL5 §3 on the host JVM: the import open and the typed causes
 * behind a failed one. REL5 cut the MANAGE-era fallback chain — the open is
 * the resolver grant of the uri itself (the picker grant, or the sender's
 * grant of «Открыть в PartyPad» / «Поделиться → PartyPad») and nothing else
 * (REL4 §1.4–§1.7 proved the path/provider/MediaStore tiers open no file on
 * the owner's phones without MANAGE_EXTERNAL_STORAGE); every failure is
 * still reported as the cause it is (no access / not found / no space).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UX11ImportOpenJvmTest {

    private val ctx: Application = ApplicationProvider.getApplicationContext()

    private val database by lazy {
        Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }
    private val tileRepository by lazy { TileRepository(database) }
    private val settings by lazy { SettingsDataStore(ctx) }

    private val resolverShadow by lazy { shadowOf(ctx.contentResolver) }

    @Before
    fun cleanState() {
        File(ctx.cacheDir, "ppad-extract").deleteRecursively()
        ctx.cacheDir.listFiles { f -> f.name.startsWith("ppad-stage") }?.forEach { it.delete() }
    }

    private suspend fun seed() {
        database.withTransaction {
            database.tiles().deleteAll()
            tileRepository.upsertAll(TestFixtures.knownStore())
        }
    }

    // ---- the fixture archive and the URIs of the fallback chain --------------

    private fun fixtureFile(name: String = "ux11-save.ppad"): File {
        val f = File(ctx.filesDir, name)
        ctx.assets.open("fixtures/ux10-fixture-a96a4cec.ppad").use { input ->
            f.outputStream().use { output -> input.copyTo(output) }
        }
        return f
    }

    /** The URI shape the S20+ picker returned for a file under Download/. */
    private fun downloadsUri(file: File): Uri =
        Uri.parse(
            "content://com.android.providers.downloads.documents/document/" +
                Uri.encode("raw:" + file.absolutePath),
        )

    // ---- the fallback chain ---------------------------------------------------

    /** A `file://` URI never reaches the resolver at all. */
    @Test
    fun fileUriOpensWithoutResolver() {
        val file = fixtureFile()
        val backup = PpadBackup(ctx, tileRepository, settings)
        runBlocking { seed() }
        val rows = runBlocking { backup.importFrom(Uri.fromFile(file)) }
        assertEquals(Tunables.totalTiles, rows)
    }

    /** A provider denial reaches the user as its own cause — the REL5 chain
     *  has no fallbacks left to mask it. */
    @Test
    fun denialWithoutFallbacksReportsNoAccess() {
        val uri = downloadsUri(File("/nonexistent-ux11/x.ppad"))
        resolverShadow.registerInputStreamSupplier(uri) {
            throw SecurityException("denied by the provider")
        }
        val backup = PpadBackup(ctx, tileRepository, settings)
        val e = runCatching { runBlocking { backup.importFrom(uri) } }.exceptionOrNull()
        assertTrue("must throw PpadException, got: $e", e is PpadException)
        assertEquals(PpadErrorKind.NO_ACCESS, (e as PpadException).kind)
    }

    // ---- the typed causes -----------------------------------------------------

    @Test
    fun notFoundAndNoSpaceCausesAreTyped() {
        val plain = Uri.parse("content://t/x")
        resolverShadow.registerInputStreamSupplier(plain) {
            throw FileNotFoundException("gone")
        }
        val backup1 = PpadBackup(ctx, tileRepository, settings)
        val e1 = runCatching {
            runBlocking { backup1.importFrom(plain) }
        }.exceptionOrNull()
        assertTrue("must throw PpadException, got: $e1", e1 is PpadException)
        assertEquals(PpadErrorKind.NOT_FOUND, (e1 as PpadException).kind)

        val tight = Uri.parse("content://t/full")
        resolverShadow.registerInputStreamSupplier(tight) {
            throw IOException("No space left on device")
        }
        val backup2 = PpadBackup(ctx, tileRepository, settings)
        val e2 = runCatching {
            runBlocking { backup2.importFrom(tight) }
        }.exceptionOrNull()
        assertTrue("must throw PpadException, got: $e2", e2 is PpadException)
        assertEquals(PpadErrorKind.NO_SPACE, (e2 as PpadException).kind)
    }

    /** The export write dies the same way — a full target, not a generic IO. */
    @Test
    fun exportWriteFailureIsTyped() {
        val target = Uri.parse("content://t/x.ppad")
        resolverShadow.registerOutputStream(
            target,
            object : OutputStream() {
                override fun write(b: Int): Unit =
                    throw IOException("No space left on device")
            },
        )
        val backup = PpadBackup(ctx, tileRepository, settings)
        val e = runCatching {
            runBlocking { backup.exportTo(target) { _, _ -> } }
        }.exceptionOrNull()
        assertTrue("must throw PpadException, got: $e", e is PpadException)
        assertEquals(PpadErrorKind.NO_SPACE, (e as PpadException).kind)
    }
}