package io.github.alexolvin.partypad

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.GridSpec
import io.github.alexolvin.partypad.domain.Tile
import kotlinx.coroutines.runBlocking

/**
 * Shared setup for the P2 instrumented (Compose) tests: the [TestAppContainer]
 * (in-memory DB), the 28-tile fixture, the default 5×2 grid, and a wait for the
 * grid to read the DB (async). The visible window is [visibleCount].
 */
object P2Setup {

    val gridSpec: GridSpec = GridSpec(Tunables.gridLongDefault, Tunables.gridShortDefault)
    val visibleCount: Int get() = gridSpec.N

    fun container(): TestAppContainer = ApplicationProvider.getApplicationContext<TestApp>().container

    /** Fill the store with the 28 known tiles and the default 5×2 grid (idempotent). */
    fun populate() {
        container().seed()
    }

    /** Update the tile at [position] (0-based) in place. */
    fun setTile(position: Int, transform: (Tile) -> Tile) = runBlocking {
        val c = container()
        val all = c.tileRepository.loadAll()
        c.tileRepository.upsertAll(all.map { if (it.position == position) transform(it) else it })
    }

    /** Wait until the grid has read the DB (tile 1 exists), then settle. */
    fun awaitGrid(rule: AndroidComposeTestRule<*, MainActivity>) {
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            rule.waitForIdle()
            if (rule.onAllNodesWithTag("tile_1", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            ) {
                rule.waitForIdle()
                return
            }
            Thread.sleep(50)
        }
    }
}
