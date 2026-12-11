package io.github.alexolvin.partypad

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.WaveformPeaksService
import io.github.alexolvin.partypad.backup.PpadBackup
import io.github.alexolvin.partypad.billing.TipsRepository
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.AppDatabase
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import io.github.alexolvin.partypad.media.AudioImporter
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.ui.main.OrientationSource
import kotlinx.coroutines.runBlocking

/**
 * Test [AppContainer]. Uses an in-memory Room database so androidTest never
 * touches the production DB file (4.1). `allowMainThreadQueries` keeps the
 * instrumented tests simple. P2 swaps in a [FakeOrientationSource] so the
 * instrumented tests drive the content angle deterministically (T-P2-1/2).
 */
class TestAppContainer(private val context: Context) : AppContainer {

    val database: AppDatabase by lazy {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    override val tileRepository: TileRepository by lazy { TileRepository(database) }

    override val settings: SettingsDataStore by lazy { SettingsDataStore(context) }

    val fakeOrientation = FakeOrientationSource()

    override val orientationSource: OrientationSource
        get() = fakeOrientation

    override val photoImporter: PhotoImporter by lazy { PhotoImporter(context) }

    /** WP4 §3 test seam: the test body swaps in an importer over a fake resolver. */
    var audioImporterOverride: AudioImporter? = null

    override val audioImporter: AudioImporter
        get() = audioImporterOverride ?: AudioImporter(context)

    override val waveformPeaksService: WaveformPeaksService by lazy {
        WaveformPeaksService(context, database.waveformPeaksCache())
    }

    override val playbackEngine: PlaybackEngine by lazy { PlaybackEngine(context) }

    /** No Play Billing on the test device; tests flip [FakeBillingWrapper.available]
     *  where a billing state matters (T-P7-4). */
    val fakeBilling = FakeBillingWrapper()

    override val tipsRepository: TipsRepository by lazy { TipsRepository(fakeBilling) }

    override val ppadBackup: PpadBackup by lazy { PpadBackup(context, tileRepository, settings) }

    /**
     * Seed the in-memory DB + DataStore with the 28 known tiles and the default grid.
     * Called from [TestApp.onCreate] so the UI's one-shot tile load (see
     * [MainContent]) reads the fixtures *before* the activity launches — otherwise
     * the `LaunchedEffect` `loadAll()` races the test body's populate on the
     * single-connection in-memory Room DB and the grid can render empty (flaky).
     */
    fun seed() = runBlocking {
        // Atomic: a single Room transaction so a concurrent loadAll() (the UI's
        // one-shot tile load) can never observe the empty window between
        // deleteAll and the upserts.
        database.withTransaction {
            database.tiles().deleteAll()
            tileRepository.upsertAll(TestFixtures.knownTiles28())
        }
        settings.setGridLong(Tunables.gridLongDefault)
        settings.setGridShort(Tunables.gridShortDefault)
    }
}
