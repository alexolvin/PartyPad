package io.github.alexolvin.partypad

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow

/**
 * Shared pixel-analysis helpers for the UX4 visual tests (T-UX4-2/3). Kept in
 * androidTest (gate G1 does not scan it, so literals/colour math are allowed).
 * The sRGB -> CIE L* conversion mirrors [BorderColorTest] but is exposed as
 * [internal] so the volume/colour tests share one source.
 */
internal object Ux4Pixel {

    private fun srgbToLinear(channel: Int): Double {
        val v = channel / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    /** CIE L* (0..100) of an ARGB-8888 pixel. */
    fun lstar(rgb: Int): Double {
        val r = srgbToLinear((rgb shr 16) and 0xFF)
        val g = srgbToLinear((rgb shr 8) and 0xFF)
        val b = srgbToLinear(rgb and 0xFF)
        // Y under sRGB D65 -> L* (the a/b chroma is irrelevant for lightness).
        val y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
        return if (y > 0.008856) 116.0 * cbrt(y) - 16.0 else 903.3 * y
    }

    /** Mean L* over the axis-aligned rectangle [x0,x1) x [y0,y1) (clamped). */
    fun meanLstar(bmp: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        val left = x0.coerceIn(0, bmp.width)
        val right = x1.coerceIn(left, bmp.width)
        val top = y0.coerceIn(0, bmp.height)
        val bottom = y1.coerceIn(top, bmp.height)
        if (right <= left || bottom <= top) return Double.NaN
        val w = right - left
        val h = bottom - top
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, left, top, w, h)
        var sum = 0.0
        for (p in pixels) sum += lstar(p)
        return sum / pixels.size
    }

    /** Max absolute L* difference between two rectangles' mean lightness. */
    fun lstarGap(a: Double, b: Double): Double = abs(a - b)

    /** WCAG 2.1 relative luminance (0..1) of an ARGB-8888 pixel. */
    fun luminance(rgb: Int): Double {
        val r = srgbToLinear((rgb shr 16) and 0xFF)
        val g = srgbToLinear((rgb shr 8) and 0xFF)
        val b = srgbToLinear(rgb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** WCAG 1.4.11 contrast ratio (1..21) between two ARGB-8888 colours. */
    fun contrastRatio(rgb1: Int, rgb2: Int): Double {
        val l1 = luminance(rgb1)
        val l2 = luminance(rgb2)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Full Compose-content screenshot of [activity]'s content view. The content
     * view is the origin of the semantics tree, so its pixels line up with
     * [androidx.compose.ui.semantics.SemanticsConfig.boundsInRoot] — needed
     * where a node-local `captureToImage` cannot reach (the tile drop shadow is
     * drawn OUTSIDE the tile node). T-UX4-2 / T-UX4-5.
     */
    fun captureContent(activity: Activity): Bitmap {
        val content = activity.findViewById<View>(android.R.id.content)
        val window = activity.window
        // PixelCopy of the WINDOW, NOT content.draw(Canvas): Coil decodes tile
        // photos into HARDWARE bitmaps and a software canvas refuses them
        // ("Software rendering doesn't support hardware bitmaps", seen on
        // Xiaomi/SDK 35 with Ux7RotationCoverageTest); PixelCopy composites
        // the hardware layers instead. PixelCopy has no View overload, so the
        // window is captured and cropped to the content view (the semantics
        // origin) — the crop keeps boundsInRoot coordinates intact. Latching
        // is safe: the callback runs on the main thread while the caller (the
        // test body thread) waits.
        val bmp = Bitmap.createBitmap(
            window.decorView.width,
            window.decorView.height,
            Bitmap.Config.ARGB_8888,
        )
        val latch = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(
            window,
            bmp,
            PixelCopy.OnPixelCopyFinishedListener { r ->
                result = r
                latch.countDown()
            },
            Handler(Looper.getMainLooper()),
        )
        if (!latch.await(10, TimeUnit.SECONDS)) {
            throw IllegalStateException("PixelCopy timed out")
        }
        if (result != PixelCopy.SUCCESS) {
            throw IllegalStateException("PixelCopy failed: result=$result")
        }
        val loc = IntArray(2)
        content.getLocationInWindow(loc)
        if (loc[0] == 0 && loc[1] == 0 &&
            bmp.width == content.width && bmp.height == content.height
        ) {
            return bmp
        }
        return Bitmap.createBitmap(bmp, loc[0], loc[1], content.width, content.height)
    }
}