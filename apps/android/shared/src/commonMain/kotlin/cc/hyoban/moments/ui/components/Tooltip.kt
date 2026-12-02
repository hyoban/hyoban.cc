package cc.hyoban.moments.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton

/**
 * Where an icon-only button is placed, with what it does said when a pointer rests on it: on a
 * computer a small label ([label]) under or over it ([below]); on the phone, whose buttons a
 * screen reader names by their own descriptions, nothing more. [modifier] places it among what
 * is around it, as an alignment in a box doesn't reach through to it.
 */
@Composable
expect fun Tooltip(label: String, modifier: Modifier = Modifier, below: Boolean = false, enabled: Boolean = true, content: @Composable () -> Unit)

/** An icon-only button named [label], for screen readers and in its tooltip alike. */
@Composable
fun TooltipIconButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    below: Boolean = false,
    enabled: Boolean = true,
) {
    Tooltip(label, below = below, enabled = enabled) {
        IconButton(onClick = onClick, modifier = modifier, enabled = enabled) {
            Icon(icon, contentDescription = label)
        }
    }
}
