package io.github.alexolvin.partypad

import android.app.Application

/**
 * Test Application: constructs the [TestAppContainer] instead of [ProdAppContainer].
 * Implements [PartyPadApplication] so [MainActivity] reaches the container without
 * knowing which Application was installed.
 */
class TestApp : Application(), PartyPadApplication {

    override lateinit var container: TestAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = TestAppContainer(this)
        // Seed before the activity launches so MainContent's one-shot tile load
        // reads the fixtures deterministically (see TestAppContainer.seed).
        container.seed()
    }
}
