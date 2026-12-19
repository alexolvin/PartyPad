package io.github.alexolvin.partypad

import android.Manifest
import android.app.Application
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.alexolvin.partypad.media.StorageAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * UX11 §5 on the host JVM: the grant side of the import denial — the
 * all-files settings intent and the permission check behind the «grant
 * access» action. On the owner's S20+ every open tier denies a
 * `application/octet-stream` file the app neither owns nor can see in its
 * MediaStore view; the toggle (API 30+) / READ_EXTERNAL_STORAGE (below) is
 * what lifts the denial, so both branches are checked here. Robolectric has
 * no shadow of [Environment], hence [FakeEnvironmentShadow].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], shadows = [FakeEnvironmentShadow::class])
class UX11StorageAccessJvmTest {

    @Before
    fun resetToggle() {
        FakeEnvironmentShadow.allFiles = false
    }

    @Test
    fun allFilesSettingsUriIsThePackageUri() {
        assertEquals(
            Uri.parse("package:com.example.app"),
            StorageAccess.allFilesSettingsUri("com.example.app"),
        )
    }

    @Test
    fun settingsIntentCarriesTheAllFilesActionAndPackageUri() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = StorageAccess.settingsIntent(context)
        assertEquals(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, intent.action)
        assertEquals(
            StorageAccess.allFilesSettingsUri(context.packageName),
            intent.data,
        )
    }

    @Test
    fun allFilesBranchFollowsTheEnvironmentToggle() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(StorageAccess.isGranted(context))
        FakeEnvironmentShadow.allFiles = true
        assertTrue(StorageAccess.isGranted(context))
    }

    @Test
    @Config(sdk = [29])
    fun legacyBranchFollowsReadExternalStorage() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(StorageAccess.isGranted(context))
        shadowOf(context).grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertTrue(StorageAccess.isGranted(context))
    }
}

/** The toggle Robolectric leaves unshadowed on [Environment]. */
@Implements(Environment::class)
class FakeEnvironmentShadow {
    companion object {
        var allFiles = false

        @JvmStatic
        @Implementation
        fun isExternalStorageManager(): Boolean = allFiles
    }
}