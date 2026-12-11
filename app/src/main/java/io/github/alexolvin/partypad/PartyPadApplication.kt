package io.github.alexolvin.partypad

/**
 * Common surface for the production [App] and the instrumented [TestApp] so that
 * activities can reach the [AppContainer] without knowing which Application was
 * installed (4.1 manual DI). The test runner swaps [App] for [TestApp]; both extend
 * [android.app.Application] and implement this, exposing the same [container].
 */
interface PartyPadApplication {
    val container: AppContainer
}
