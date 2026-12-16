package io.github.alexolvin.partypad.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.media.PhotoBounds
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * The full-screen photo crop screen (WP4 §2.2, Telegram-avatar style): the photo
 * is framed by a rectangle in the tile content aspect, the area outside the
 * frame is dimmed, one finger pans and two fingers zoom (the slider below
 * duplicates the pinch so the broker can drive it with a single touch), and
 * «Отмена» / «Готово» accept or discard. The stored [PhotoTransform] uses the
 * SAME normalised mapping as the grid tile and the editor preview (centred zoom
 * + offset relative to the content box), so the framed region is exactly what
 * the tile will show; the file itself is never cropped (§2.2).
 *
 * CROP1 (owner: «не нужно сразу обрезать … возможность перемещения вверх-вниз»):
 * the editing view draws the photo into a [Canvas] with explicit Fit geometry —
 * at its zoom floor the WHOLE photo sits uncut inside the frame and one finger
 * moves it (a Cover base draw cannot do that: the painter clips its draw to the
 * view bounds, so scaling a Cover draw below 1× shows less photo, not more; and
 * on device AsyncImage + graphicsLayer showed only a centred window of the Fit
 * draw). The editing scale runs `maxCover` times the stored scale: at
 * `scale = storedScale * maxCover` the draw equals the tile's Cover draw of the
 * same stored transform pixel-for-pixel (that is the view a reopened saved
 * framing shows, and the one the SSIM tests compare); «Готово» maps the editing
 * view back to the Cover transform of the region the frame was centred on, so
 * the tile stays fully covered by the part the owner framed.
 */
@Composable
fun CropScreen(
    photoFile: File?,
    frameAspect: Float,
    transform: PhotoTransform,
    onTransformChange: (PhotoTransform) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    // The gesture lambda reads the live transform through this: keying
    // pointerInput on `transform` would restart (cancel) an in-flight gesture
    // on the first stored change.
    val currentTransform by rememberUpdatedState(transform)
    // UX6 §2: the clamp bounds follow the photo's Cover fractions in the frame
    // aspect, so any photo point can reach the centre at any scale.
    val photoAspect = remember(photoFile) { PhotoBounds.aspect(photoFile) }
    val cover = if (photoAspect != null) {
        PhotoTransform.coverFractions(photoAspect, frameAspect)
    } else {
        1f to 1f
    }
    // CROP1: the editing zoom window. The Fit base draw equals the Cover base
    // draw (the tile render) at editing scale = storedScale * maxCover, so the
    // editing scale runs maxCover times the stored range; the clamp below works
    // in editing units with the Cover fractions divided by maxCover, which are
    // exactly the tile's offset bounds at the matching stored scale.
    val maxCover = max(cover.first, cover.second)
    val editZoomMax = Tunables.photoZoomMax * maxCover
    val editCoverX = cover.first / maxCover
    val editCoverY = cover.second / maxCover
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .padding(horizontal = ThemeTokens.screenPaddingDp),
    ) {
        Text(
            text = stringResource(R.string.crop_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .testTag("crop_title")
                .padding(
                    top = ThemeTokens.editorTitleTopPadDp,
                    bottom = ThemeTokens.editorTitleBottomPadDp,
                ),
        )
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val density = LocalDensity.current
            val areaW = with(density) { maxWidth.toPx() }
            val areaH = with(density) { maxHeight.toPx() }
            // The frame is the largest box of the content aspect inside the area.
            val frameW = min(areaW, areaH * frameAspect)
            val frameH = frameW / frameAspect
            val left = (areaW - frameW) / Tunables.halfDivisor
            val top = (areaH - frameH) / Tunables.halfDivisor
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    // §2.2: one finger pans, two fingers zoom — the same clamped
                    // mapping the grid tile applies to the stored transform.
                    // pointerInput must NOT key on transform: every callback
                    // stores a new transform, which would restart (and cancel)
                    // the gesture mid-drag; the lambda reads the live value via
                    // rememberUpdatedState instead.
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val t = currentTransform
                            onTransformChange(
                                PhotoTransform.clamp(
                                    t.copy(
                                        scale = t.scale * zoom,
                                        offsetX = t.offsetX + pan.x / frameW,
                                        offsetY = t.offsetY + pan.y / frameH,
                                    ),
                                    editCoverX,
                                    editCoverY,
                                    Tunables.photoZoomMin,
                                    editZoomMax,
                                ),
                            )
                        }
                    },
            ) {
                if (photoFile != null) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(left.toInt(), top.toInt()) }
                            .size(
                                width = with(density) { frameW.toDp() },
                                height = with(density) { frameH.toDp() },
                            )
                            // UX6 §2: the frame part the photo does not cover is
                            // filled with the theme's tile background colour —
                            // the same fill the grid tile and the preview show.
                            .background(MaterialTheme.colorScheme.surface)
                            .testTag("crop_frame"),
                    )
                    // CROP1: the photo draws through this Canvas with explicit
                    // geometry (device-proven: AsyncImage + graphicsLayer showed
                    // only a centred window of the Fit draw, never the whole
                    // photo at the editing floor). At editing scale 1 the whole
                    // photo sits inside the frame; at
                    // scale = storedScale * maxCover the draw equals the tile's
                    // Cover draw of the stored transform pixel-for-pixel.
                    val bmp = remember(photoFile) { decodeSampled(photoFile) }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("crop_photo"),
                    ) {
                        if (bmp != null) {
                            val pa = bmp.width.toFloat() / bmp.height
                            // Fit base size: the photo inside the frame at 1×.
                            val fw0 = min(frameW, frameH * pa)
                            val fh0 = fw0 / pa
                            val w = fw0 * transform.scale
                            val h = fh0 * transform.scale
                            val cx = left + frameW / Tunables.halfDivisor +
                                transform.offsetX * frameW
                            val cy = top + frameH / Tunables.halfDivisor +
                                transform.offsetY * frameH
                            drawImage(
                                image = bmp.asImageBitmap(),
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(bmp.width, bmp.height),
                                dstOffset = IntOffset(
                                    (cx - w / Tunables.halfDivisor).toInt(),
                                    (cy - h / Tunables.halfDivisor).toInt(),
                                ),
                                dstSize = IntSize(w.toInt(), h.toInt()),
                                filterQuality = FilterQuality.High,
                            )
                        }
                    }
                }
                // The dim ring around the frame (outside = dimmed photo) + the
                // frame outline.
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val dim = ThemeTokens.cropDimColor.copy(alpha = ThemeTokens.cropDimAlpha)
                    drawRect(dim, Offset(0f, 0f), Size(areaW, top))
                    drawRect(
                        dim,
                        Offset(0f, top + frameH),
                        Size(areaW, areaH - top - frameH),
                    )
                    drawRect(dim, Offset(0f, top), Size(left, frameH))
                    drawRect(
                        dim,
                        Offset(left + frameW, top),
                        Size(areaW - left - frameW, frameH),
                    )
                    drawRect(
                        dim,
                        topLeft = Offset(left, top),
                        size = Size(frameW, frameH),
                        style = Stroke(ThemeTokens.cropFrameStrokeDp.toPx()),
                    )
                }
            }
        }
        // §2.2: the scale slider — duplicates the pinch, broker-driven; its
        // range is the editing window (whole photo .. 4× of the tile zoom).
        var sliderScale by remember(transform) { mutableFloatStateOf(transform.scale) }
        Slider(
            value = sliderScale,
            onValueChange = {
                sliderScale = it
                onTransformChange(
                    PhotoTransform.clamp(
                        transform.copy(scale = it),
                        editCoverX,
                        editCoverY,
                        Tunables.photoZoomMin,
                        editZoomMax,
                    ),
                )
            },
            valueRange = Tunables.photoZoomMin..editZoomMax,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("crop_slider"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                onClick = onCancel,
                modifier = Modifier
                    .height(ThemeTokens.iconButtonTouchDp)
                    .testTag("crop_cancel"),
            ) {
                Text(stringResource(R.string.crop_cancel))
            }
            Button(
                onClick = onDone,
                modifier = Modifier
                    .height(ThemeTokens.iconButtonTouchDp)
                    .testTag("crop_done"),
            ) {
                Text(stringResource(R.string.crop_done))
            }
        }
    }
}

/** Decodes [file] for the crop Canvas, sampling down so the longest side stays
 *  at or below [maxDim] px (a full-res 12 MP decode is not worth the heap on a
 *  transient screen; the SSIM metric blurs before comparing anyway). */
private fun decodeSampled(file: File, maxDim: Int = Tunables.cropDecodeMaxSidePx): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    // The same power-of-two sampling as PhotoImporter.decodeDownscaled (4.4):
    // `shl 1` doubles the sample while the longer side stays above the cap.
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample shl 1) > maxDim) {
        sample = sample shl 1
    }
    return BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
}