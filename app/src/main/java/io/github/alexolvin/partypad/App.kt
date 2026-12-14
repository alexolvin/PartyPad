package io.github.alexolvin.partypad

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Production Application: constructs the [AppContainer] (manual DI). */
class App : Application(), PartyPadApplication {

    override lateinit var container: AppContainer
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        container = ProdAppContainer(this)
        // 3.1 / PGN1: the store always holds Tunables.totalTiles tiles; a fresh
        // install seeds the whole set, an upgrade from the 28-row store adds
        // only the missing positions (existing rows keep their data).
        scope.launch {
            container.tileRepository.ensureStoreSize()
        }
    }
}
