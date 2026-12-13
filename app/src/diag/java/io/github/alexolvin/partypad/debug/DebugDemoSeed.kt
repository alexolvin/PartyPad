package io.github.alexolvin.partypad.debug

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.alexolvin.partypad.App
import io.github.alexolvin.partypad.AppContainer
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.TileColor
import io.github.alexolvin.partypad.domain.defaultTiles
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * DS1 §3.1 demo state — the single source of truth for both capture paths:
 * the instrumented screenshot tests (androidTest delegates here) and the
 * debug-only auto-seed below, so real-run and instrumented captures always
 * show the same ten tiles. UX8 §1: the seed lives in the shared diag source
 * dir — the debug AND the preview builds merge it (the preview build
 * reproduces owner rotation defects on-device); release merges neither (gate
 * G6). The demo photos ship in the diag assets; the audio fixtures stay
 * debug-only, so a seed on a build without them keeps the photos and leaves
 * the tiles track-less. [install] skips the instrumented process.
 */
object DebugDemoSeed {

    private const val TAG = "DS1SEED"
    private const val MARKER = "ds1_demo_seed.ok"

    /** Tile names in store order (position 1..10). The screen grid is
     *  column-major (`GridSpec.tileIndexAt`), so this order renders the
     *  mockup canvas row-major: screen row r = (NAMES[r], NAMES[r + 5]),
     *  exactly the `mb-canvas-*.jpg` reading order. */
    val NAMES = listOf(
        "Горы", "Дождливый вечер", "Уют", "Пляж", "Lo-Fi фокус",
        "Океан", "Лес", "Ночной город", "Снега", "Тренировка",
    )

    /** §2.3 migration table applied to the mockup hues: violet/teal→blue,
     *  red→pink, green→grey; yellow→orange, pink→pink. */
    val COLORS = listOf(
        TileColor.ORANGE, TileColor.BLUE, TileColor.ORANGE, TileColor.PINK,
        TileColor.PINK, TileColor.BLUE, TileColor.GREY, TileColor.BLUE,
        TileColor.BLUE, TileColor.ORANGE,
    )

    /** Photo scene per store slot: `tools/gen_ds1_demo_photos.py` generates
     *  the files in mockup row-major name order (ds1-01 = Горы ... ds1-10 =
     *  Тренировка), so the slot reads that index, not its own position. */
    val PHOTO_IDX = listOf(1, 3, 5, 7, 9, 2, 4, 6, 8, 10)

    /** The ten generated metronome fixtures; position 9 gets the 300 s track
     *  so the playing tile outlives the whole shot round. */
    val AUDIO_FIXTURES = listOf(
        "metro_44k16.flac", "metro_96k24.flac", "metro.wav",
        "metro.m4a", "metro.ogg", "metro.opus",
        "metro_cbr.mp3", "metro_vbr.mp3",
        "metro_44k16_noseek.flac", "metro_96k24_300s.flac",
    )

    const val GORY_POS = 0
    const val TRAINING_POS = 9
    const val DEMO_COUNT = 10

    /**
     * Auto-seed hook (DS1 §3.1, debug builds only): posted to the main looper
     * from [DebugInitProvider], so it runs after [App.onCreate] has built the
     * container. Skips the instrumented process (its application is not
     * [App]) and re-seeds only when the marker is absent — i.e. once per
     * install; `clear_data` re-arms it. A failed seed leaves no marker and
     * retries on the next launch.
     */
    fun install(context: Context) {
        Handler(Looper.getMainLooper()).post {
            val app = context.applicationContext as? App ?: return@post
            if (File(app.filesDir, MARKER).exists()) return@post
            Thread({
                try {
                    seed(app.container, app)
                    File(app.filesDir, MARKER).writeText("ok")
                    Log.i(TAG, "demo seed applied")
                } catch (e: Exception) {
                    Log.e(TAG, "demo seed failed; will retry on next launch", e)
                }
            }, "ds1-demo-seed").start()
        }
    }

    /** Fill the visible window with the mockup demo state: photos + tracks
     *  copied from the debug assets, positions 0..9 renamed/coloured, «Горы»
     *  carrying a ~1/3-length trim (§3.1), the default 5×2 grid (§1.4).
     *  UX8 §1: [withPhotos] = false yields the photo-less demo state (the
     *  rotation-defect captures); track-less builds (no audio fixtures) keep
     *  the photos and simply carry no track. */
    fun seed(container: AppContainer, ctx: Context, withPhotos: Boolean = true) {
        val photoDir = File(ctx.filesDir, "photos").apply { mkdirs() }
        val audioDir = File(ctx.filesDir, "audio").apply { mkdirs() }
        for (i in 0 until DEMO_COUNT) {
            val photoName = "ds1-%02d.jpg".format(PHOTO_IDX[i])
            val photo = File(photoDir, photoName)
            if (withPhotos && (!photo.exists() || photo.length() == 0L)) {
                ctx.assets.open("demo/photos/$photoName").use { input ->
                    photo.outputStream().use { output -> input.copyTo(output) }
                }
            }
            val audioName = AUDIO_FIXTURES[i]
            val audio = File(audioDir, audioName)
            if (!audio.exists() || audio.length() == 0L) {
                try {
                    ctx.assets.open("fixtures/$audioName").use { input ->
                        audio.outputStream().use { output -> input.copyTo(output) }
                    }
                } catch (e: Exception) {
                    // Preview build: the fixtures are debug-only assets.
                    Log.w(TAG, "fixture asset unavailable: $audioName")
                }
            }
        }
        runBlocking {
            val repo = container.tileRepository
            // App.onCreate seeds the 28 empty tiles asynchronously (a loop of
            // per-row upserts); wait for that pass to FINISH so the demo
            // mapping rewrites complete rows instead of racing it — a partial
            // count would let both writers own the same position. The store
            // always holds the full tile set (3.1).
            val deadline = System.currentTimeMillis() + 10_000
            while (repo.count() < Tunables.totalTiles && System.currentTimeMillis() < deadline) {
                delay(100)
            }
            if (repo.count() < Tunables.totalTiles) {
                Log.w(TAG, "tile store incomplete (${repo.count()} rows); filling defaults")
            }
            val byPos = repo.loadAll().associateBy { it.position }
            val goryFile = File(audioDir, AUDIO_FIXTURES[GORY_POS])
            val goryEnd = if (goryFile.length() > 0) durationMs(goryFile) / 3 else 0L
            val demo = defaultTiles().map { base ->
                val t = byPos[base.position] ?: base
                if (t.position !in 0 until DEMO_COUNT) return@map t
                val audio = File(audioDir, AUDIO_FIXTURES[t.position])
                val hasAudio = audio.length() > 0
                t.copy(
                    name = NAMES[t.position],
                    color = COLORS[t.position],
                    photoPath = if (withPhotos) {
                        "photos/ds1-%02d.jpg".format(PHOTO_IDX[t.position])
                    } else {
                        null
                    },
                    audioUri = if (hasAudio) Uri.fromFile(audio).toString() else null,
                    audioDisplayName = if (hasAudio) AUDIO_FIXTURES[t.position] else null,
                    audioDurationMs = if (hasAudio) durationMs(audio) else null,
                    startMs = if (hasAudio && t.position == GORY_POS) 0L else null,
                    endMs = if (hasAudio && t.position == GORY_POS) goryEnd else null,
                )
            }
            repo.replaceWith(demo)
            container.settings.setGridLong(Tunables.gridLongDefault)
            container.settings.setGridShort(Tunables.gridShortDefault)
        }
    }

    fun durationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    }
}