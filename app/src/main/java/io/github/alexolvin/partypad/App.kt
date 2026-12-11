package io.github.alexolvin.partypad

import android.app.Application
import io.github.alexolvin.partypad.domain.defaultTiles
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
        // 3.1: the store always holds the 28 tiles; seed them on first run.
        scope.launch {
            if (container.tileRepository.count() == 0) {
                container.tileRepository.upsertAll(defaultTiles())
            }
        }
    }
}
