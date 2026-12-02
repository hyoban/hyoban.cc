package cc.hyoban.moments.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cc.hyoban.moments.res.Res
import cc.hyoban.moments.res.action_cancel
import cc.hyoban.moments.ui.theme.tokens
import org.jetbrains.compose.resources.stringResource

/**
 * Asks before something is done: [title], what follows it ([text]), [confirm] doing it (in the
 * danger colour when [danger]), and 取消 putting the dialog away as [onDismiss] does.
 */
@Composable
fun ConfirmDialog(
    title: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    text: String? = null,
    danger: Boolean = false,
    confirmTag: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = text?.let { { Text(it) } },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = if (confirmTag != null) Modifier.testTag(confirmTag) else Modifier) {
                if (danger) Text(confirm, color = tokens.danger) else Text(confirm)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}
