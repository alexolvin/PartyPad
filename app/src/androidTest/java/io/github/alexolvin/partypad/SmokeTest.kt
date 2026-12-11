package io.github.alexolvin.partypad

import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertNotNull
import org.junit.Test

/** P0 task 6: a trivial instrumented test — the Activity starts without crashing. */
class SmokeTest {

    @Test
    fun activityStarts() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull("Activity instance must be non-null", activity)
            }
        }
    }
}
