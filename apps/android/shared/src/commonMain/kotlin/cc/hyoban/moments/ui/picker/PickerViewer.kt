package cc.hyoban.moments.ui.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.local.stamp
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.DarkDialogStatusBar
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.Spinner
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.theme.MediaOverlay
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.viewer.MediaViewerFrame
import cc.hyoban.moments.ui.viewer.ViewerCaption
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.key
import cc.hyoban.moments.ui.components.BadgeKind

/**
 * 选照片's photos in the viewer ([MediaViewerFrame]), each page as its source draws it: chosen, added
 * and deleted from here too, those chosen dotted in the filmstrip. Its own dialog's status bar
 * keeps light icons over the black while it is open.
 */
@Composable
fun Viewer(
    container: AppContainer,
    shown: List<Pick>,
    start: Int,
    order: Map<String, Int>,
    full: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onToggle: (Pick) -> Unit,
    addButton: @Composable () -> Unit,
    /** What the foot holds in place of choosing and [addButton]: 相册's, looked through, for the photo shown. */
    lead: (@Composable RowScope.(Pick) -> Unit)? = null,
    /** The icons for the one shown, beside its info as a Moment's viewer has them. */
    actions: (@Composable RowScope.(Pick) -> Unit)? = null,
    onDelete: (Pick) -> Unit,
    onClose: () -> Unit,
) {
    val pager = rememberPagerState(initialPage = start) { shown.size }
    // Light icons over the black while it is open, on the dialog's own window the picker is in.
    DarkDialogStatusBar()
    val current = shown.getOrNull(pager.currentPage)
    // Its own for each photo, so turning to one starts from what is known of it, never the last one's.
    val details = current?.let { pick -> key(pick.key) { pick.rememberDetails() } }
    MediaViewerFrame(
        container,
        shown,
        pager,
        onClose = onClose,
        modifier = Modifier.testTag("picker_viewer"),
        inDialog = true,
        marked = { shown[it].key in order },
        top = { item ->
            val pick = item as Pick
            if (pick.deletable) IconButton(onClick = { onDelete(pick) }, enabled = enabled, modifier = Modifier.testTag("picker_viewer_delete")) {
                Icon(AppIcons.Trash, contentDescription = stringResource(pick.source.deleteWords), tint = MediaOverlay.content)
            }
        },
        actions = { item -> if (actions != null) actions(item as Pick) },
        caption = {
            // The list's time until the file is read, so the caption never drops its time between photos.
            ViewerCaption((details?.takenAt ?: current?.listedAt)?.let(::stamp), listOfNotNull(current?.place()))
        },
        footer = {
            if (current != null) Row(Modifier.padding(start = Space.gutter, end = Space.gutter, bottom = Space.s), verticalAlignment = Alignment.CenterVertically) {
                val index = order[current.key] ?: -1
                if (lead != null) lead(current)
                else if (current.choosable) Row(
                    Modifier.weight(1f).height(48.dp)
                        .clickable(enabled = enabled && (index >= 0 || !full), role = Role.Checkbox) { onToggle(current) }
                        .semantics { selected = index >= 0 }
                        .testTag("picker_viewer_choose"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    ChoiceMark(index, Modifier.size(26.dp))
                    Text(stringResource(if (index >= 0) Res.string.camera_chosen else Res.string.camera_choose), style = AppTheme.typography.body, color = MediaOverlay.content)
                } else if (current.badge() == BadgeKind.Raw) {
                    Text(stringResource(Res.string.camera_raw_kept), style = AppTheme.typography.body, color = MediaOverlay.content, modifier = Modifier.weight(1f))
                } else Spacer(Modifier.weight(1f))
                if (lead == null) addButton()
            }
        },
        overlay = {
            if (busy) Column(
                Modifier.fillMaxSize().background(MediaOverlay.bar),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterVertically),
            ) {
                Spinner(color = MediaOverlay.content)
                Text(stringResource(Res.string.camera_deleting), style = AppTheme.typography.caption, color = MediaOverlay.content)
            }
        },
    )
}
