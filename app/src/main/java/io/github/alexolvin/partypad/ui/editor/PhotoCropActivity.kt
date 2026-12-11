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
import io.github.alexolvin.partypad.domain.PhotoTransform
import io.github.alexolvin.partypad.media.PhotoBounds
import io.github.alexolvin.partypad.ui.theme.PartyPadTheme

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
        transform.value = PhotoTransform.clamp(
            PhotoTransform(
                scale = intent.getFloatExtra(EXTRA_SCALE, PhotoTransform.Identity.scale),
                offsetX = intent.getFloatExtra(EXTRA_OFFSET_X, PhotoTransform.Identity.offsetX),
                offsetY = intent.getFloatExtra(EXTRA_OFFSET_Y, PhotoTransform.Identity.offsetY),
            ),
            cover.first,
            cover.second,
        )
        setContent {
            val themeTag by container.settings.themeMode.collectAsState(initial = null)
            PartyPadTheme(ThemeMode.fromTag(themeTag)) {
                CropScreen(
                    photoFile = container.photoImporter.photoFile(photoRel),
                    frameAspect = frameAspect,
                    transform = transform.value,
                    onTransformChange = {
                        transform.value = PhotoTransform.clamp(it, cover.first, cover.second)
                    },
                    onCancel = { finishWith(Activity.RESULT_CANCELED, null) },
                    onDone = {
                        val t = transform.value
                        finishWith(
                            Activity.RESULT_OK,
                            Intent()
                                .putExtra(EXTRA_SCALE, t.scale)
                                .putExtra(EXTRA_OFFSET_X, t.offsetX)
                                .putExtra(EXTRA_OFFSET_Y, t.offsetY),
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