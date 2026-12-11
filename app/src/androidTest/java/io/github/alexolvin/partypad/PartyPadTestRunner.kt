package io.github.alexolvin.partypad

import android.app.Application
import android.app.Instrumentation
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/**
 * Custom test runner (4.1): swaps the production [App] for [TestApp] so
 * androidTest gets the [TestAppContainer] instead of [ProdAppContainer].
 *
 * Framework contract (AOSP, LoadedApk.makeApplicationInner →
 * Instrumentation.newApplication): the returned Application must be attached to the
 * app context — the base implementation does `app.attach(context)`. Returning an
 * unattached Application makes the next `context.getApplicationContext()` during
 * process bind throw NPE. Super is also delegated to so the runner keeps its
 * own internals (multidex install, result printer).
 */
class PartyPadTestRunner : AndroidJUnitRunner() {

    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application {
        super.newApplication(cl, className, context)
        // The static helper performs the framework attach (base context + mLoadedApk),
        // which the framework requires before the app is used during process bind.
        return Instrumentation.newApplication(TestApp::class.java, context)
    }
}
