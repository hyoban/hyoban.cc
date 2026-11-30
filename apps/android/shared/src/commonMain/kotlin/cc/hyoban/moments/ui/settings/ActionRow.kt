package cc.hyoban.moments.ui.settings

import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.ListItemShapes
import cc.hyoban.moments.ui.design.SegmentedListItem
import cc.hyoban.moments.ui.design.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import cc.hyoban.moments.ui.settings.SegmentedGroup
import cc.hyoban.moments.ui.settings.segmentColors

/** A row that does something on a tap, with what it is set to under its name; [external] ones open the system's settings. */
@Composable
fun ActionRow(
    icon: ImageVector,
    title: String,
    shapes: ListItemShapes,
    supporting: String? = null,
    tag: String? = null,
    enabled: Boolean = true,
    external: Boolean = false,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = shapes,
        enabled = enabled,
        colors = segmentColors(),
        leadingContent = { Icon(icon, contentDescription = null) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = if (external) {
            { Icon(AppIcons.External, contentDescription = null) }
        } else {
            null
        },
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
    ) { Text(title) }
}
