package io.github.alexolvin.partypad

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.Tile
import io.github.alexolvin.partypad.domain.TileColor
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P7-1 seed (TZ §7 P7): fill the first 12 of the 28 stored tiles (positions
 * 0..11) with distinct names, border colours, real JPEG photos under the files dir,
 * dummy SAF audio URIs and clip bounds; positions 12..27 stay empty. The e2e
 * driver then resizes the grid 5x2 -> 6x2 -> 5x2 through the settings steppers
 * and compares the FULL tiles-table rows byte-for-byte before/after: the grid
 * size only moves the visible window (3.1/3.7), so every stored byte must
 * survive. Rows are deterministic (fixed ids, fixed updated_at) so the driver's
 * DB dumps compare exactly; the photos are real decodable JPEGs so the 6x2
 * state shows actual tile photos.
 *
 * Runs BEFORE the first launch (clear_data -> seed -> launch): [App] seeds the
 * 28 empty tiles only while the store is empty, so this seed is the source of
 * truth for the run.
 */
class P7SeedTilesTest {

    @Test
    fun seedTwelveFilledTiles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<TestApp>()
        val container = context.container
        container.database.tiles().deleteAll()

        val filled = (0 until SEED_FILLED).map { i ->
            val photoRel = "photos/p7-$i.jpg"
            writeJpeg(File(context.filesDir, photoRel))
            Tile(
                id = "p7-id-$i",
                position = i,
                name = "P7-$i",
                color = if (i % 2 == 0) TileColor.BLUE else TileColor.PINK,
                photoPath = photoRel,
                audioUri = "content://io.github.alexolvin.partypad.fake/t$i.wav",
                audioDisplayName = "t$i.wav",
                audioDurationMs = SEED_DURATION_MS,
                startMs = 0L,
                endMs = SEED_CLIP_MS,
                updatedAt = SEED_UPDATED_AT,
            )
        }
        val empty = (SEED_FILLED until Tunables.totalTiles).map { i ->
            Tile(id = "p7-id-$i", position = i, name = "", updatedAt = SEED_UPDATED_AT)
        }
        container.tileRepository.upsertAll(filled + empty)

        assertEquals(Tunables.totalTiles, container.tileRepository.count())
        assertEquals(SEED_FILLED, filled.size)
    }

    private fun writeJpeg(file: File) {
        file.parentFile?.mkdirs()
        val bitmap = Bitmap.createBitmap(SEED_PHOTO_PX, SEED_PHOTO_PX, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    companion object {
        const val SEED_FILLED = 12
        const val SEED_PHOTO_PX = 64
        const val SEED_DURATION_MS = 60_000L
        const val SEED_CLIP_MS = 10_000L
        const val SEED_UPDATED_AT = 1L
    }
}