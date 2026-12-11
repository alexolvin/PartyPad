package io.github.alexolvin.partypad.media

import android.graphics.BitmapFactory
import java.io.File

/**
 * UX6 §2: the stored photo's aspect (width/height) for the crop clamp. Saved
 * imports are already EXIF-oriented on disk (T-UX5-2a), so a bounds-only decode
 * of the file is the whole truth. Null when the file is missing or undecodable —
 * callers then fall back to the permissive fit.
 */
object PhotoBounds {
    fun aspect(file: File?): Float? {
        if (file == null || !file.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        return opts.outWidth.toFloat() / opts.outHeight
    }
}