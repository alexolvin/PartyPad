package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.audio.PlaybackEngine
import io.github.alexolvin.partypad.audio.WaveformPeaksService
import io.github.alexolvin.partypad.backup.PpadBackup
import io.github.alexolvin.partypad.billing.TipsRepository
import io.github.alexolvin.partypad.data.SettingsDataStore
import io.github.alexolvin.partypad.data.TileRepository
import io.github.alexolvin.partypad.media.AudioImporter
import io.github.alexolvin.partypad.media.PhotoImporter
import io.github.alexolvin.partypad.ui.main.OrientationSource

/**
 * Manual dependency-injection surface (4.1). No DI framework.
 *
 * The production implementation is created by [App]; the test implementation
 * ([TestAppContainer]) is created by [TestApp] and injected through
 * [PartyPadTestRunner]. Members grow as features land (P4 playback engine, P7
 * tips repository).
 */
interface AppContainer {

    /** Tile store (Room) — P1. */
    val tileRepository: TileRepository

    /** User preferences (DataStore) — P1. */
    val settings: SettingsDataStore

    /**
     * Content-rotation angle source for the grid (3.1, D3) — P2. Production is the
     * [io.github.alexolvin.partypad.ui.main.SensorOrientationSource]; androidTest swaps
     * a deterministic fake via [TestAppContainer].
     */
    val orientationSource: OrientationSource

    /** Photo import pipeline (4.4) — P3 editor. */
    val photoImporter: PhotoImporter

    /** SAF audio import (3.3.5) — P3 editor. */
    val audioImporter: AudioImporter

    /** The single playback engine (P4): the only component that drives ExoPlayers. */
    val playbackEngine: PlaybackEngine

    /**
     * Waveform envelope provider (U2): per-bin min/max peaks per file over the
     * shared [io.github.alexolvin.partypad.audio.PcmDecoder] pipeline, cached
     * in `waveform_peaks` (file-keyed, one row per file).
     */
    val waveformPeaksService: WaveformPeaksService

    /** Tips state behind the [io.github.alexolvin.partypad.billing.BillingClientWrapper]
     *  seam (3.4.4, TZ §7 P7) — P7. */
    val tipsRepository: TipsRepository

    /** `.ppad` backup export/import (UX3 §2) — WP2. */
    val ppadBackup: PpadBackup
}
