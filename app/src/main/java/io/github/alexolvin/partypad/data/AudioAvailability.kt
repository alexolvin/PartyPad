package io.github.alexolvin.partypad.data

import android.content.Context
import android.net.Uri
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.media.SafUris
import java.util.concurrent.ConcurrentHashMap

/** The outcome of [AudioAvailability.check] (WP4 §3.4): a denied read is a
 *  [SecurityException] and must trigger the owner's «Разрешить» flow. */
sealed interface Availability {
    data object Available : Availability

    /** The read was refused: no grant (or the grant died) on the removable volume. */
    data class Denied(val error: SecurityException) : Availability

    /** Any other read failure (removed file, malformed URI…). */
    data class Failed(val error: Exception) : Availability
}

/**
 * The single audio-availability check (3.8): open a `ParcelFileDescriptor` for the
 * URI. Any error — no persistable grant, the file was removed, the grant was
 * revoked — makes the tile "file unavailable". This is the ONLY place availability
 * is checked; it runs at MainActivity start and before every playback (T-P3-6/7).
 *
 * WP4 §3.2: the journal records only a STATE CHANGE per URI (the ~270 identical
 * «availability denied» lines of the owner's log are gone); each denial line
 * carries the persisted-grant flag and the volume class, never the path.
 */
object AudioAvailability {

    /** uri -> last logged state; process-scoped, so a restart re-logs one line. */
    private val lastLogged = ConcurrentHashMap<String, String>()

    fun check(context: Context, uri: Uri): Availability {
        val result = try {
            // UX3 §2.3: imported tracks live in filesDir and are referenced by
            // `Uri.fromFile(...)`; open those directly, content URIs as before.
            if (uri.scheme == "file") {
                val path = uri.path
                if (path == null) {
                    Availability.Failed(SecurityException("no path"))
                } else {
                    android.os.ParcelFileDescriptor.open(
                        java.io.File(path),
                        android.os.ParcelFileDescriptor.MODE_READ_ONLY,
                    ).use { Availability.Available }
                }
            } else {
                context.contentResolver.openFileDescriptor(uri, "r").use { Availability.Available }
            }
        } catch (e: SecurityException) {
            Availability.Denied(e)
        } catch (e: Exception) {
            Availability.Failed(e)
        }
        logStateChange(context, uri, result)
        return result
    }

    private fun logStateChange(context: Context, uri: Uri, result: Availability) {
        val state = when (result) {
            Availability.Available -> "available"
            is Availability.Denied -> "denied"
            is Availability.Failed -> "failed"
        }
        val previous = lastLogged.put(uri.toString(), state)
        val flags = " persisted=${SafUris.hasPersistedRead(context.contentResolver, uri)}" +
            " volume=${SafUris.volumeClassOf(uri)}"
        when (result) {
            is Availability.Denied ->
                Diagnostics.log("availability denied$flags", uri, result.error)
            is Availability.Failed ->
                Diagnostics.log("availability failed$flags", uri, result.error)
            // A first «available» observation is not worth a line; a recovery
            // after a denial is (the badge must not silently flip back).
            Availability.Available ->
                if (previous != null && previous != state) {
                    Diagnostics.log("availability restored$flags", uri)
                }
        }
    }
}