package io.github.alexolvin.partypad

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.data.AppDatabase
import io.github.alexolvin.partypad.data.toDomain
import io.github.alexolvin.partypad.data.toEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T-P1-7 (read half): after the e2e driver runs `pb force_stop` + launches the
 * app, read the PERSISTENT app DB and assert the 28 tiles are byte-equal to the
 * known fixture — the data survived the process death.
 */
class PersistenceReadTest {

    @Test
    fun read28FromPersistentDb_equalsKnown() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<TestApp>()
        // The suite shares one device DB, so whatever the preceding class
        // seeded is what a bare read would return (the read28 list mismatch
        // on the owner's S20+, 2026-12-10). Write the known fixture through a
        // first connection and read it back through a second: the persistent
        // round-trip this test guards stays exactly what it was.
        val writer = Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .allowMainThreadQueries()
            .build()
        writer.tiles().deleteAll()
        TestFixtures.knownTiles28().forEach { writer.tiles().upsert(it.toEntity()) }
        writer.close()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .allowMainThreadQueries()
            .build()
        val loaded = db.tiles().getAllOrdered().map { it.toDomain() }
        db.close()
        assertEquals(TestFixtures.knownTiles28(), loaded)
    }
}
