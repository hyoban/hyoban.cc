package cc.hyoban.moments.ui.viewer

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.Tooltip
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.ProgressRing
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.format.formatTime
import cc.hyoban.moments.ui.theme.MediaOverlay
import cc.hyoban.moments.ui.theme.Space
import org.jetbrains.compose.resources.stringResource

/**
 * When and where the one shown was, in the bar under it, every viewer alike: its day and time [at]
 * (a record's stamp), then [places]. With [onClick] it leads on, [onClickLabel] saying where.
 */
@Composable
fun RowScope.ViewerCaption(
    at: String?,
    places: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val words = (at?.let { listOfNotNull(formatDay(it), formatTime(it)) }.orEmpty() + places).joinToString(" ")
    Text(
        words,
        style = AppTheme.typography.caption,
        color = MediaOverlay.contentVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f).then(
            if (onClick == null) Modifier
            else Modifier.clip(AppTheme.shapes.medium).clickable(onClickLabel = onClickLabel, onClick = onClick)
                .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically),
        ).padding(horizontal = Space.s).then(modifier),
    )
}

/**
 * An action on the one shown, in the bar under it: its [icon], or while it is [busy] a ring filling
 * by [progress] (spinning while that is unknown), tapped to stop it.
 */
@Composable
fun ViewerActionButton(
    icon: ImageVector,
    words: String,
    busy: Boolean,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val stopWords = stringResource(Res.string.camera_stop)
    Tooltip(if (busy) stopWords else words) {
        IconButton(onClick = onClick, enabled = enabled, modifier = modifier) {
            Crossfade(busy, animationSpec = AppTheme.motionScheme.fastEffectsSpec(), label = "viewer action") { ringing ->
                if (ringing) ProgressRing(progress, Modifier.size(24.dp).semantics { contentDescription = stopWords }, color = MediaOverlay.content)
                else Icon(icon, contentDescription = words, tint = MediaOverlay.content)
            }
        }
    }
}
