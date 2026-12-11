package io.github.alexolvin.partypad.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.alexolvin.partypad.R

/**
 * WP4 §3.4: the owner's decision dialog on a denied SAF read («Нет доступа к
 * файлу на карте памяти…» / «…во внутренней памяти…», by [isInternal]).
 * «Разрешить» starts the tree picker, «Отмена» leaves the tile without a track
 * — the caller owns both outcomes.
 */
@Composable
fun AccessDeniedDialog(
    isInternal: Boolean,
    onAllow: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        text = {
            Text(
                stringResource(
                    if (isInternal) R.string.access_denied_message_internal
                    else R.string.access_denied_message,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onAllow) { Text(stringResource(R.string.access_allow)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.access_cancel)) }
        },
    )
}