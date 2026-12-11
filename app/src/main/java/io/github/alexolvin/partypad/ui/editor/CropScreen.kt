package io.github.alexolvin.partypad.ui.editor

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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.media.PhotoBounds
import java.io.File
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
                                    cover.first,
                                    cover.second,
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
                    ) {
                        // clip = false: the photo overflows the frame like the
                        // dimmed backdrop, while inside the frame the mapping is
                        // pixel-identical to the tile render.
                        AsyncImage(
                            model = photoFile,
                            contentDescription = null,
                            // UX6 §2: Cover base draw — identical to the tile and
                            // the preview render of the stored transform.
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("crop_photo")
                                .graphicsLayer {
                                    scaleX = transform.scale
                                    scaleY = transform.scale
                                    translationX = transform.offsetX * frameW
                                    translationY = transform.offsetY * frameH
                                    clip = false
                                },
                        )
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
        // §2.2: the scale slider 1×..4× — duplicates the pinch, broker-driven.
        var sliderScale by remember(transform) { mutableFloatStateOf(transform.scale) }
        Slider(
            value = sliderScale,
            onValueChange = {
                sliderScale = it
                onTransformChange(
                    PhotoTransform.clamp(transform.copy(scale = it), cover.first, cover.second),
                )
            },
            valueRange = Tunables.photoZoomMin..Tunables.photoZoomMax,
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