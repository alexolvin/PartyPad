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
import io.github.alexolvin.partypad.media.SafUris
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
import org.robolectric.fakes.RoboCursor

/**
 * UX11 §4 on the host JVM: the import-open fallback chain and the typed
 * causes behind a failed open. On the owner's S20+ the Downloads provider
 * denied its own MediaStore hop (`SecurityException: com.android.providers.
 * downloads has no access to content://media/external_primary/file/…`), and
 * the UI showed one generic «Не удалось прочитать или записать файлы» for
 * every failure; both are fixed here — the open falls back to the file's own
 * path, then to the external-storage provider itself (the S20+ rescue: scoped
 * storage denies the POSIX open, the provider opens the document itself),
 * then to its MediaStore Files row, and every remaining failure is reported
 * as the cause it is (no access / not found / no space).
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

    /** S20+ shape: the provider denies the open, the `raw:` path rescues it. */
    @Test
    fun providerDenialFallsBackToRawPath() {
        val file = fixtureFile()
        resolverShadow.registerInputStreamSupplier(downloadsUri(file)) {
            throw SecurityException("denied by the provider")
        }
        val backup = PpadBackup(ctx, tileRepository, settings)
        runBlocking { seed() }
        val rows = runBlocking { backup.importFrom(downloadsUri(file)) }
        assertEquals(Tunables.totalTiles, rows)
    }

    /** The S20+ rescue: scoped storage denies the POSIX open, the
     *  external-storage provider opens the `primary:` document itself. */
    @Test
    fun storageDocIdOfMapsStoragePaths() {
        assertEquals(
            "primary:Download/S8/big_old.ppad",
            SafUris.storageDocIdOf("/storage/emulated/0/Download/S8/big_old.ppad"),
        )
        assertEquals(
            "1234-ABCD:Files/x.ppad",
            SafUris.storageDocIdOf("/storage/1234-ABCD/Files/x.ppad"),
        )
        assertEquals(null, SafUris.storageDocIdOf("/data/local/tmp/x.ppad"))
    }

    /** REL3: a secondary-volume document id carries its mount path — without
     *  it an SD document had no path and tiers 2–4 of the import chain never
     *  ran on the owner's S20+ (the SD import of release 2026.1.8). */
    @Test
    fun rawPathOfDerivesSecondaryVolumeMount() {
        assertEquals(
            "/storage/2DD4-1907/Files/owner.ppad",
            SafUris.rawPathOf(Uri.parse(
                "content://com.android.externalstorage.documents/document/" +
                    "2DD4-1907%3AFiles%2Fowner.ppad")),
        )
        assertEquals(
            "/storage/emulated/0/Download/S8/big_old.ppad",
            SafUris.rawPathOf(Uri.parse(
                "content://com.android.externalstorage.documents/document/" +
                    "primary%3ADownload%2FS8%2Fbig_old.ppad")),
        )
    }

    /** A denied provider and a denied POSIX open still leave the
     *  external-storage provider — it opens the document without MediaStore. */
    @Test
    fun providerDenialFallsBackToExternalStorageProvider() {
        val remotePath = "/storage/emulated/0/Download/S8/big_old.ppad"
        val uri = downloadsUri(File(remotePath))
        resolverShadow.registerInputStreamSupplier(uri) {
            throw SecurityException("denied by the provider")
        }
        val extUri = Uri.parse(
            "content://com.android.externalstorage.documents/document/" +
                "primary%3ADownload%2FS8%2Fbig_old.ppad",
        )
        val fixture = fixtureFile()
        resolverShadow.registerInputStreamSupplier(extUri) { fixture.inputStream() }
        val backup = PpadBackup(ctx, tileRepository, settings)
        runBlocking { seed() }
        val rows = runBlocking { backup.importFrom(uri) }
        assertEquals(Tunables.totalTiles, rows)
    }

    /** No path and no row: the denial itself is what the user sees. */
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

    /** The path is denied/unreadable but the MediaStore Files row opens. */
    @Test
    fun providerDenialFallsBackToMediaStoreRow() {
        val file = fixtureFile()
        val mediaBase = Uri.parse("content://media/external")
        val mediaRow = Uri.parse("content://media/external/42")
        resolverShadow.registerInputStreamSupplier(downloadsUri(file)) {
            throw SecurityException("denied by the provider")
        }
        resolverShadow.registerInputStreamSupplier(mediaRow) { file.inputStream() }
        resolverShadow.setCursor(
            mediaBase,
            object : RoboCursor() {
                init {
                    columnNames = listOf("_id")
                    results = arrayOf(arrayOf<Any>(42L))
                }
            },
        )
        val backup = PpadBackup(ctx, tileRepository, settings)
        runBlocking { seed() }
        val rows = runBlocking { backup.importFrom(downloadsUri(file)) }
        assertEquals(Tunables.totalTiles, rows)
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