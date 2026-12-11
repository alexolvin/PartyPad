package io.github.alexolvin.partypad

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.data.AppDatabase
import io.github.alexolvin.partypad.data.toEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-7 (write half): fill the PERSISTENT app DB (`databases/partypad.db`) with
 * the 28 known tiles. The e2e driver then runs `pb force_stop` + launches the
 * app; [PersistenceReadTest] (a separate instrument run) reads the same file back
 * and asserts equality — the rows must survive process death.
 */
class PersistenceWriteTest {

    @Test
    fun write28ToPersistentDb() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<TestApp>()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .allowMainThreadQueries()
            .build()
        val dao = db.tiles()
        dao.deleteAll()
        TestFixtures.knownTiles28().forEach { dao.upsert(it.toEntity()) }
        assertEquals(Tunables.totalTiles, dao.count())
        db.close()
    }
}
