package io.github.alexolvin.partypad.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.alexolvin.partypad.config.ThemeTokens

/**
 * An icon button with the guaranteed >= 48 dp touch target (UX2 §3.6.5, E5).
 * [description] is the already-localized contentDescription (ru/en); the glyph
 * is drawn at [ThemeTokens.editorIconButtonGlyphDp] inside the touch box.
 * The description sits on the clickable box (the focusable a11y node), not on
 * the glyph — a screen reader must announce the control itself.
 */
@Composable
fun EditorIconButton(
    tag: String,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .testTag(tag)
            .semantics { contentDescription = description }
            .size(ThemeTokens.iconButtonTouchDp)
            .clip(RoundedCornerShape(ThemeTokens.tileCornerRadiusDp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(ThemeTokens.editorIconButtonGlyphDp),
        )
    }
}