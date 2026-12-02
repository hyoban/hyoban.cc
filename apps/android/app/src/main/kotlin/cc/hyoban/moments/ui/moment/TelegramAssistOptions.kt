package cc.hyoban.moments.ui.moment

import cc.hyoban.moments.res.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldLineLimits
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.OutlinedTextField
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.rememberFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import cc.hyoban.moments.share.TelegramShareAdapter

@Composable
internal fun TelegramAssistOptions(
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    destination: String,
    onDestination: (String) -> Unit,
    busy: Boolean,
    hasPhotos: Boolean,
) {
    ShareAssistOptions(
        adapter = TelegramShareAdapter,
        tag = "telegram",
        label = Res.string.telegram_assist_label,
        running = Res.string.telegram_assist_running,
        enabled = enabled,
        onEnabled = onEnabled,
        busy = busy,
    ) {
        OutlinedTextField(
            state = rememberFieldState(destination, onDestination),
            enabled = !busy,
            lineLimits = TextFieldLineLimits.SingleLine,
            label = { Text(stringResource(Res.string.telegram_assist_target)) },
            modifier = Modifier.fillMaxWidth().testTag("telegram_assist_target"),
        )
        if (!hasPhotos) Text(stringResource(Res.string.share_assist_photos_only), style = AppTheme.typography.caption)
    }
}
