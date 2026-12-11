package io.github.alexolvin.partypad

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.alexolvin.partypad.media.AudioImporter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * UX2 §2.4: the «грант не получен» branches of [AudioImporter.grantRead] —
 * (a) `takePersistableUriPermission` throws and (b) the take succeeds but the
 * grant does not stick in `persistedUriPermissions`. Both must emit a
 * `Diagnostics` line (message + authority + exception class, never the URI or
 * the file name), and the throw branch must rethrow so the caller sees the
 * failure. A fake [ContentResolver] stands in for the SAF provider; the
 * project has no Robolectric, so the branch runs as an instrumented test.
 */
@RunWith(AndroidJUnit4::class)
class AudioGrantBranchTest {

    private val base: Context = ApplicationProvider.getApplicationContext()
    private val lines = mutableListOf<String>()

    @After
    fun resetSink() {
        Diagnostics.sink = null
    }

    /**
     * Stands in for the SAF provider: controls the take and the persisted list.
     * `UriPermission` has no public constructor, so the happy path (a grant
     * that sticks) cannot be faked here — it is covered by the real bind flow
     * in the U2 device tests; this fake only exercises the denied branches.
     */
    private class FakeResolver(base: Context) : ContentResolver(base) {
        var takeError: Throwable? = null

        override fun takePersistableUriPermission(uri: Uri, flags: Int) {
            takeError?.let { throw it }
        }

        override fun getPersistedUriPermissions(): MutableList<android.content.UriPermission> =
            mutableListOf()
    }

    private fun importer(resolver: FakeResolver): AudioImporter {
        val ctx = object : ContextWrapper(base) {
            override fun getContentResolver(): ContentResolver = resolver
        }
        Diagnostics.sink = { lines.add(it) }
        return AudioImporter(ctx)
    }

    @Test
    fun takeThrowIsLoggedAndRethrown() {
        val resolver = FakeResolver(base)
        resolver.takeError = SecurityException("permission denied")
        val uri = Uri.parse("content://fake.authority/missing-track.wav")
        try {
            importer(resolver).grantRead(uri)
            fail("grantRead must rethrow the take failure")
        } catch (e: SecurityException) {
            // expected — the caller must still see the failure
        }
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("persistable grant take failed"))
        assertTrue(lines[0].contains("authority=fake.authority"))
        assertTrue(lines[0].contains("ex=java.lang.SecurityException"))
        // WP4 §3.2: the exception message is the main symptom — it must be there,
        // sanitized (the fake message carries no URI or path, so it stays verbatim).
        assertTrue(lines[0].contains("msg=permission denied"))
        assertFalse("the URI must never leak into diagnostics", lines[0].contains("missing-track"))
    }

    @Test
    fun grantThatDoesNotStickIsLogged() {
        val resolver = FakeResolver(base)
        val uri = Uri.parse("content://fake.authority/track.wav")
        importer(resolver).grantRead(uri)
        // WP4 §3.2: the take result is one line — ok + whether it stuck + volume.
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("persistable grant take ok persisted=false"))
        assertTrue(lines[0].contains("authority=fake.authority"))
        assertFalse("the URI must never leak into diagnostics", lines[0].contains("track.wav"))
    }
}