package io.github.alexolvin.partypad.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings

/**
 * UX11 §5: the shared-storage access behind a `.ppad` open. On the owner's
 * S20+ (One UI) both the Downloads and the external-storage providers
 * delegate a document open to MediaStore, and a READ_MEDIA_AUDIO-only app
 * is denied there for an `application/octet-stream` file owned by another
 * package — every fallback tier of the import open fails with it (the
 * direct POSIX open with EACCES). The all-files toggle (API 30+) or
 * READ_EXTERNAL_STORAGE (below it) lifts the denial for the whole chain.
 */
object StorageAccess {

    /** The `package:<name>` URI of the «All files access» settings screen. */
    fun allFilesSettingsUri(packageName: String): Uri = Uri.parse("package:$packageName")

    /**
     * The intent that opens the per-app all-files access screen.
     * The constant requires API 30; every call site guards with
     * [Build.VERSION_CODES.R] before invoking this function.
     */
    @SuppressLint("InlinedApi")
    fun settingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            allFilesSettingsUri(context.packageName),
        )

    /**
     * Whether [context] may open arbitrary shared-storage files: the
     * all-files toggle on API 30+, READ_EXTERNAL_STORAGE below it (where
     * that single dangerous permission still covers non-media reads).
     */
    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
}