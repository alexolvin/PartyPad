package io.github.alexolvin.partypad.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import io.github.alexolvin.partypad.config.Tunables
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Photo import pipeline (4.4): a photo of any size is decoded with [ImageDecoder]
 * using `setTargetSampleSize` — the smallest power-of-two sample whose encoded
 * side fits [Tunables.photoMaxSidePx] — so a 50 MP source is downscaled without
 * ever allocating a full-size bitmap (T-P3-1, no OOM). Sampling keeps the encoded
 * aspect ratio; `setTargetSize` must NOT be used here because it scales to exactly
 * the requested width/height (stretch), which squareed every non-square photo
 * (WP4 §2 defect, proven on device by T-UX5-2a). EXIF orientation is normalised
 * explicitly after decoding ([applyExifOrientation]): the platform decoder's EXIF
 * handling is not contractual, so the code detects from the decoded orientation
 * whether the rotation was already applied and rotates only when it was not. The
 * result is written atomically (temp + rename) to `files/photos/{tileId}-{uuid}.jpg`
 * on [Dispatchers.IO].
 */
class PhotoImporter(private val context: Context) {

    /** The `photos` directory under the app's internal files dir (3.7). */
    private val photosDir: File
        get() = File(context.filesDir, "photos").apply { if (!exists()) mkdirs() }

    /**
     * Import [source] into internal storage. Returns the path relative to
     * [context.filesDir] (e.g. `photos/{tileId}-{uuid}.jpg`) or null on failure.
     * [cameraTempUri], when set, is the transient camera file — removed after a
     * successful import (4.4).
     */
    suspend fun import(source: Uri, tileId: String, cameraTempUri: Uri? = null): String? =
        withContext(Dispatchers.IO) {
            try {
                val exifTag = context.contentResolver.openInputStream(source)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
                val (encW, encH) = encodedBounds(
                    context.contentResolver.openInputStream(source),
                )
                val bitmap = decodeDownscaled(
                    ImageDecoder.createSource(context.contentResolver, source),
                    exifTag, encW, encH,
                )
                val rel = writeJpeg(bitmap, tileId)
                if (rel != null) {
                    cameraTempUri?.let { context.contentResolver.delete(it, null, null) }
                    android.util.Log.i("PhotoImporter", "imported $rel for tile=$tileId")
                }
                rel
            } catch (e: Exception) {
                android.util.Log.e("PhotoImporter", "import failed for tile=$tileId", e)
                null
            }
        }

    /**
     * Import from a raw byte source (used by the SAF-free / test path). Same pipeline
     * as [import] but decodes from a [ByteArrayInputStream].
     */
    suspend fun importBytes(bytes: ByteArray, tileId: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val exifTag = java.io.ByteArrayInputStream(bytes).use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                    )
                }
                val (encW, encH) = encodedBounds(java.io.ByteArrayInputStream(bytes))
                // createSource(ByteBuffer) is API 29; createSource(ByteArray) needs 31
                // (NewApi). The ByteBuffer overload keeps this path minSdk-safe.
                writeJpeg(
                    decodeDownscaled(
                        ImageDecoder.createSource(ByteBuffer.wrap(bytes)), exifTag, encW, encH,
                    ),
                    tileId,
                )
            } catch (e: Exception) {
                null
            }
        }

    /** Resolve a stored photo to a [File] under the files dir (null when absent). */
    fun photoFile(relativePath: String?): File? =
        relativePath?.let { File(context.filesDir, it)?.takeIf { f -> f.exists() } }

    /** Delete a stored photo file (3.7: old file removed after a new one is written). */
    fun deletePhoto(relativePath: String?) {
        relativePath?.let { File(context.filesDir, it).delete() }
    }

    private fun decodeDownscaled(
        source: ImageDecoder.Source, exifTag: Int, encW: Int, encH: Int,
    ): Bitmap {
        val token = Tunables.photoMaxSidePx
        val sampled = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Smallest power-of-two sample keeping the longer encoded side <= token
            // (4.4 / T-P3-1: no full-size bitmap is ever allocated). Sampling — unlike
            // setTargetSize, which stretches to exactly the requested size — preserves
            // the encoded aspect ratio; the output longer side is the sample-rounded
            // one (<= token, never upscaled). A rotation tag only swaps the sides, so
            // the max side is EXIF-independent here.
            var sample = 1
            while (info.size.width / sample > token || info.size.height / sample > token) {
                sample = sample shl 1
            }
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
            decoder.setTargetSampleSize(sample)
        }
        return applyExifOrientation(sampled, encW, encH, exifTag)
    }

    /**
     * Encoded (EXIF-unaware) dimensions. [BitmapFactory] bounds are the platform's
     * EXIF-unaware ground truth — ImageDecoder's `ImageInfo` reports the post-EXIF
     * size on the device builds tested (WP4 §2, measured), so it cannot serve as the
     * reference for the orientation check below. 0x0 when the stream is unreadable
     * (the decode itself then fails and [import] returns null).
     */
    private fun encodedBounds(stream: java.io.InputStream?): Pair<Int, Int> {
        if (stream == null) return 0 to 0
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream.use { BitmapFactory.decodeStream(it, null, opts) }
        return opts.outWidth to opts.outHeight
    }

    /**
     * Normalise EXIF orientation (WP4 §2). The platform decoder may or may not apply
     * the tag itself — that behaviour is not contractual — so compare the decoded
     * orientation against the encoded one ([encodedBounds], EXIF-unaware): a rotated
     * tag (5..8) swaps the sides, and
     * if the decoded bitmap still has the encoded orientation the rotation was not
     * applied and is done here. A square source gives no orientation signal; there
     * the tag is assumed not applied (the decoder's EXIF path, when present, and the
     * explicit [applyMatrix] agree on every non-square case, and square+rotated-tag
     * does not occur from camera or gallery pipelines).
     */
    private fun applyExifOrientation(
        bitmap: Bitmap, encodedW: Int, encodedH: Int, exifTag: Int,
    ): Bitmap {
        if (exifTag == ExifInterface.ORIENTATION_NORMAL ||
            exifTag == ExifInterface.ORIENTATION_UNDEFINED || exifTag == 0
        ) {
            return bitmap
        }
        val swaps = exifTag == ExifInterface.ORIENTATION_TRANSPOSE ||
            exifTag == ExifInterface.ORIENTATION_ROTATE_90 ||
            exifTag == ExifInterface.ORIENTATION_TRANSVERSE ||
            exifTag == ExifInterface.ORIENTATION_ROTATE_270
        val decodedSwapped = encodedW != encodedH &&
            (bitmap.width > bitmap.height) != (encodedW > encodedH)
        if (swaps && decodedSwapped) return bitmap
        return applyMatrix(bitmap, exifTag)
    }

    /** The EXIF tag → matrix transform (flips before rotation, per the tag table). */
    private fun applyMatrix(bitmap: Bitmap, exifTag: Int): Bitmap {
        val m = Matrix()
        when (exifTag) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(Tunables.exifRotate180)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postScale(-1f, 1f)
                m.postRotate(Tunables.exifRotate90)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(Tunables.exifRotate90)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postScale(-1f, 1f)
                m.postRotate(Tunables.exifRotate270)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(Tunables.exifRotate270)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    private fun writeJpeg(bitmap: Bitmap, tileId: String): String? {
        val file = File(photosDir, "$tileId-${UUID.randomUUID()}.jpg")
        val tmp = File(photosDir, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            flattenToOpaque(bitmap).compress(Bitmap.CompressFormat.JPEG, Tunables.jpegQuality, out)
        }
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        return "photos/${file.name}"
    }

    /**
     * Flatten a decoded bitmap onto an opaque white background so a PNG/HEIC with an
     * alpha channel produces a sensible JPEG (alpha area → white, 4.4 / T-P3-3).
     */
    private fun flattenToOpaque(src: Bitmap): Bitmap {
        if (src.config == Bitmap.Config.ARGB_8888 && !src.hasAlpha()) return src
        val dst = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(dst)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return dst
    }
}
