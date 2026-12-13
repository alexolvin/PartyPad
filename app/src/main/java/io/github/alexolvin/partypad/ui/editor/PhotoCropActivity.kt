package io.github.alexolvin.partypad.ui.editor

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import io.github.alexolvin.partypad.AppContainer
import io.github.alexolvin.partypad.PartyPadApplication
import io.github.alexolvin.partypad.config.ThemeMode
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.media.PhotoBounds
import io.github.alexolvin.partypad.ui.theme.PartyPadTheme
import kotlin.math.max
import kotlin.math.min

/**
 * The photo crop screen host (WP4 §2.2). Receives the imported photo, the stored
 * framing and the tile content aspect; returns the framed transform (or nothing
 * on «Отмена», which leaves the stored framing untouched). Portrait-locked like
 * the editor (UX4 §1.1), not exported.
 */
class PhotoCropActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PHOTO_REL = "photo_rel"
        const val EXTRA_SCALE = "scale"
        const val EXTRA_OFFSET_X = "offset_x"
        const val EXTRA_OFFSET_Y = "offset_y"
        const val EXTRA_FRAME_ASPECT = "frame_aspect"

        // The editor opens the crop screen through its registered
        // ActivityResultLauncher, so the framed transform travels back as a
        // result; this factory is the single source of the intent contract.
        fun intent(
            context: Context,
            photoRel: String,
            transform: PhotoTransform,
            frameAspect: Float,
        ): Intent =
            Intent(context, PhotoCropActivity::class.java)
                .putExtra(EXTRA_PHOTO_REL, photoRel)
                .putExtra(EXTRA_SCALE, transform.scale)
                .putExtra(EXTRA_OFFSET_X, transform.offsetX)
                .putExtra(EXTRA_OFFSET_Y, transform.offsetY)
                .putExtra(EXTRA_FRAME_ASPECT, frameAspect)
    }

    private lateinit var container: AppContainer
    private val transform = mutableStateOf(PhotoTransform.Identity)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = (application as PartyPadApplication).container
        val photoRel = intent.getStringExtra(EXTRA_PHOTO_REL)
        val frameAspect = intent.getFloatExtra(EXTRA_FRAME_ASPECT, 1f)
        // UX6 §2: the clamp bounds follow the photo's Cover fractions in the
        // frame aspect, so any photo point can reach the centre at any scale.
        val aspect = PhotoBounds.aspect(container.photoImporter.photoFile(photoRel))
        val cover = if (aspect != null) {
            PhotoTransform.coverFractions(aspect, frameAspect)
        } else {
            1f to 1f
        }
        // CROP1: the editing zoom window — the Fit base draw equals the tile's
        // Cover draw at editing scale = storedScale * maxCover, so the screen
        // works in editing units with the Cover fractions divided by maxCover.
        val maxCover = max(cover.first, cover.second)
        val editZoomMax = Tunables.photoZoomMax * maxCover
        val editCoverX = cover.first / maxCover
        val editCoverY = cover.second / maxCover
        val incoming = PhotoTransform(
            scale = intent.getFloatExtra(EXTRA_SCALE, PhotoTransform.Identity.scale),
            offsetX = intent.getFloatExtra(EXTRA_OFFSET_X, PhotoTransform.Identity.offsetX),
            offsetY = intent.getFloatExtra(EXTRA_OFFSET_Y, PhotoTransform.Identity.offsetY),
        )
        // CROP1: a fresh photo (stored identity) opens whole — the Fit base at
        // its zoom floor shows the entire photo, no imposed crop; a stored
        // framing reopens at the editing scale whose Fit draw pixel-matches the
        // tile render of that framing.
        transform.value = if (
            incoming.scale == PhotoTransform.Identity.scale &&
            incoming.offsetX == PhotoTransform.Identity.offsetX &&
            incoming.offsetY == PhotoTransform.Identity.offsetY
        ) {
            PhotoTransform(Tunables.photoZoomMin, 0f, 0f)
        } else {
            PhotoTransform.clamp(
                incoming.copy(scale = incoming.scale * maxCover),
                editCoverX,
                editCoverY,
                Tunables.photoZoomMin,
                editZoomMax,
            )
        }
        setContent {
            val themeTag by container.settings.themeMode.collectAsState(initial = null)
            PartyPadTheme(ThemeMode.fromTag(themeTag)) {
                CropScreen(
                    photoFile = container.photoImporter.photoFile(photoRel),
                    frameAspect = frameAspect,
                    transform = transform.value,
                    onTransformChange = {
                        transform.value = PhotoTransform.clamp(
                            it,
                            editCoverX,
                            editCoverY,
                            Tunables.photoZoomMin,
                            editZoomMax,
                        )
                    },
                    onCancel = { finishWith(Activity.RESULT_CANCELED, null) },
                    onDone = {
                        // CROP1: convert the editing view into the Cover
                        // transform of the region the frame was centred on.
                        // The editing scale is storedScale * maxCover, so the
                        // stored scale is the editing scale divided by
                        // maxCover (floored at 1× — a view zoomed below the
                        // Cover size maps to the centred Cover window). Below
                        // maxCover the drawn photo is smaller than the Cover
                        // draw, so the offsets carry the same shrink factor.
                        val t = transform.value
                        val storedScale =
                            (t.scale / maxCover).coerceIn(
                                Tunables.photoZoomMin,
                                Tunables.photoZoomMax,
                            )
                        val shrink = min(1f, t.scale / maxCover)
                        // The clamp must run with the frame's Cover fractions:
                        // the editing bounds are scale * cover / 2 in editing
                        // units, and after the divide-by-maxCover they map
                        // exactly onto the stored bounds scale * cover / 2 —
                        // the default (1, 1) fractions would clip the saturated
                        // pan of a photo wider than the frame on Done.
                        val stored = PhotoTransform.clamp(
                            PhotoTransform(
                                storedScale,
                                t.offsetX * shrink,
                                t.offsetY * shrink,
                            ),
                            cover.first,
                            cover.second,
                        )
                        finishWith(
                            Activity.RESULT_OK,
                            Intent()
                                .putExtra(EXTRA_SCALE, stored.scale)
                                .putExtra(EXTRA_OFFSET_X, stored.offsetX)
                                .putExtra(EXTRA_OFFSET_Y, stored.offsetY),
                        )
                    },
                )
            }
        }
    }

    private fun finishWith(code: Int, data: Intent?) {
        setResult(code, data)
        finish()
    }
}