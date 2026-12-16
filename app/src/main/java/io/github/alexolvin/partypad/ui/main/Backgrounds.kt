package io.github.alexolvin.partypad.ui.main

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import android.view.RoundedCorner
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import io.github.alexolvin.partypad.BuildConfig
import io.github.alexolvin.partypad.config.AppBackground
import io.github.alexolvin.partypad.config.InkMath
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.media.PhotoImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * DS4 §4: the screen background helpers. [rememberBackgroundInk] picks the
 * title / menu ink for a picture background (a bundled one or the owner's disk
 * picture, BG2 §1) from the average brightness of the top 15% of the picture
 * (DS4 §4.4: contrast ≥ 4.5:1), decoded downsampled on a background thread;
 * [roundedCornerGridGaps] turns the platform rounded-corner insets into the
 * DS4 §2 grid gaps. The colorimetry itself lives in [InkMath] (gate G1 keeps
 * the numbers out of ui/).
 */

/**
 * The ink (white or black) for one image background: the average relative
 * luminance of the top [InkMath.topFraction] rows of a downsampled decode,
 * then the candidate reaching [InkMath.contrastMin] (the higher one when
 * neither does — impossible in theory, the two ratios cross at L ≈ 0.18 where
 * both sit at 4.5).
 */
object ImageInk {

    fun inkFor(context: Context, resId: Int): Color {
        val opts = BitmapFactory.Options().apply { inSampleSize = Tunables.inkSampleSize }
        val bmp = BitmapFactory.decodeResource(context.resources, resId, opts)
            ?: return Color.White
        val ink = inkOf(bmp)
        bmp.recycle()
        return ink
    }

    /** BG2 §1: the ink of the owner's disk background picture — the same
     *  luminance rule over a file decode. */
    fun inkForFile(context: Context, file: File): Color {
        val opts = BitmapFactory.Options().apply { inSampleSize = Tunables.inkSampleSize }
        val bmp = BitmapFactory.decodeFile(file.path, opts) ?: return Color.White
        val ink = inkOf(bmp)
        bmp.recycle()
        return ink
    }

    /** The white/black pick from a decoded bitmap's top strip. */
    private fun inkOf(bmp: android.graphics.Bitmap): Color {
        val lum = topStripLuminance(bmp)
        val white = InkMath.contrastRatio(InkMath.luminanceF(1f, 1f, 1f), lum)
        val black = InkMath.contrastRatio(InkMath.luminanceF(0f, 0f, 0f), lum)
        return if (white >= InkMath.contrastMin || white >= black) Color.White else Color.Black
    }

    /** Mean WCAG relative luminance over the top strip of the bitmap rows. */
    private fun topStripLuminance(bmp: android.graphics.Bitmap): Double {
        val rows = max(1, (bmp.height * InkMath.topFraction).toInt())
        var sum = 0.0
        val pixels = IntArray(bmp.width)
        for (y in 0 until rows) {
            bmp.getPixels(pixels, 0, bmp.width, 0, y, bmp.width, 1)
            for (p in pixels) sum += InkMath.luminance8(p)
        }
        return sum / (rows * bmp.width)
    }
}

/**
 * DS4 §4.4 + BG2 §1: the ink of the active picture background — a bundled one
 * ([res]) or the owner's disk picture ([file]) — recomputed off the main
 * thread; null while a colour background is active or the decode is in flight
 * (the caller falls back to the theme ink). Exactly one of the two is
 * non-null for a picture background.
 */
@Composable
fun rememberBackgroundInk(res: Int?, file: File?): Color? {
    var ink by remember(res, file) { mutableStateOf<Color?>(null) }
    val context = LocalContext.current
    LaunchedEffect(res, file) {
        ink = withContext(Dispatchers.Default) {
            when {
                res != null -> ImageInk.inkFor(context.applicationContext, res)
                file != null -> ImageInk.inkForFile(context.applicationContext, file)
                else -> null
            }
        }
    }
    return ink
}

/**
 * DS4 §2: the (bottom, side) grid gaps in dp from the live window insets —
 * the screen corner radius (0 below [Tunables.apiRoundedCorner] or when the API
 * reports none) and the navigation-bar bottom inset, through
 * [ThemeTokens.gridBottomGapsDp]. Debug builds log the raw values for the DS4
 * report (§2.3).
 */
@Composable
fun roundedCornerGridGaps(): Pair<Float, Float> {
    val view = LocalView.current
    val density = LocalDensity.current
    return remember(view) {
        val raw = view.rootWindowInsets
        var radiusPx = 0f
        if (Build.VERSION.SDK_INT >= Tunables.apiRoundedCorner && raw != null) {
            val a = raw.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)
            val b = raw.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)
            radiusPx = maxOf(a?.radius ?: 0, b?.radius ?: 0).toFloat()
        }
        val navPx =
            if (raw != null) {
                WindowInsetsCompat.toWindowInsetsCompat(raw).getSystemWindowInsetBottom()
            } else {
                0
            }
        val d = density.density
        if (BuildConfig.DEBUG) {
            Log.i(
                "DS4_INSETS",
                "roundedCornerPx=$radiusPx navBottomPx=$navPx density=$d",
            )
        }
        ThemeTokens.gridBottomGapsDp(radiusPx / d, navPx / d)
    }
}

/** The drawable of [bg] when it is an image background (null for colours). */
fun AppBackground.imageRes(): Int? =
    (this as? AppBackground.Image)?.let { AppBackground.drawableRes(it.index) }

/** BG2 §1: the file of a disk background, or null when [bg] is not one or the
 *  file is gone (the render then falls back to the auto pair). */
fun AppBackground.diskFile(importer: PhotoImporter): File? =
    (this as? AppBackground.Disk)?.let { importer.backgroundFile(it.name) }

/** The colour pair of [bg]: the swatch pair, the flat custom colour (BG2 §2),
 *  or the theme pair for images (the picture covers the brush) and for a disk
 *  background whose file is gone (BG2 §1: the render falls back to auto). */
fun AppBackground.colorPair(palette: ThemeTokens.ThemePalette): Pair<Color, Color> = when (this) {
    is AppBackground.Color -> choice.backgroundPair(palette)
    is AppBackground.Custom -> AppBackground.colorOf(this).let { it to it }
    else -> palette.screenBgTop to palette.screenBgBottom
}