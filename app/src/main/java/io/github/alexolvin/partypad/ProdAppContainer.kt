package io.github.alexolvin.partypad

import android.content.Context
import androidx.room.Room
import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.WaveformPeaksService
import io.github.alexolvin.partypad.backup.PpadBackup
import io.github.alexolvin.partypad.billing.PblBillingWrapper
import io.github.alexolvin.partypad.billing.TipsRepository
import io.github.alexolvin.partypad.data.AppDatabase
import io.github.alexolvin.partypad.data.AppMigrations
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import io.github.alexolvin.partypad.media.AudioImporter
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.ui.main.OrientationSource
import io.github.alexolvin.partypad.ui.main.OrientationSourceProvider
import io.github.alexolvin.partypad.ui.main.SensorOrientationSource

/**
 * Production [AppContainer]. P1: Room (`tiles`) + DataStore (settings). P2 adds the
 * [SensorOrientationSource] (3.1, D3). P4 [PlaybackEngine], P7 [TipsRepository] arrive
 * later.
 */
class ProdAppContainer(private val context: Context) : AppContainer {

    private val database: AppDatabase by lazy {
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(
                AppMigrations.V1_TO_V2,
                AppMigrations.V2_TO_V3,
                AppMigrations.V3_TO_V4,
                AppMigrations.V4_TO_V5,
                AppMigrations.V5_TO_V6,
                AppMigrations.V6_TO_V7,
            )
            .build()
    }

    override val tileRepository: TileRepository by lazy { TileRepository(database) }

    override val settings: SettingsDataStore by lazy { SettingsDataStore(context) }

    override val orientationSource: OrientationSource by lazy {
        // WP4 §1.2: a debug build installs an injectable source via
        // OrientationSourceProvider; preview/release keep the sensor source.
        OrientationSourceProvider.factoryFor?.invoke(context) ?: SensorOrientationSource(context)
    }

    override val photoImporter: PhotoImporter by lazy { PhotoImporter(context) }

    override val audioImporter: AudioImporter by lazy { AudioImporter(context) }

    override val waveformPeaksService: WaveformPeaksService by lazy {
        WaveformPeaksService(context, database.waveformPeaksCache())
    }

    override val playbackEngine: PlaybackEngine by lazy { PlaybackEngine(context) }

    override val tipsRepository: TipsRepository by lazy {
        TipsRepository(PblBillingWrapper(context))
    }

    override val ppadBackup: PpadBackup by lazy { PpadBackup(context, tileRepository, settings) }
}