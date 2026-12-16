package cc.hyoban.moments.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.theme.tokens

// A grouped list whose rows are laid out one by one, in a lazy list say, rather than inside one
// group: each row draws its part of the group, the surface, the hairline round the whole and
// the hairline between it and the row above, so together they read as the settings' groups do.

/** The shape of the row at [index] of [count]: the group's corners on the first and the last, square between. */
@Composable
@ReadOnlyComposable
fun groupedShape(index: Int, count: Int): Shape {
    if (index > 0 && index < count - 1) return RectangleShape
    val corners = AppTheme.shapes.large
    return corners.copy(
        topStart = if (index == 0) corners.topStart else ZeroCornerSize,
        topEnd = if (index == 0) corners.topEnd else ZeroCornerSize,
        bottomStart = if (index == count - 1) corners.bottomStart else ZeroCornerSize,
        bottomEnd = if (index == count - 1) corners.bottomEnd else ZeroCornerSize,
    )
}

/** [groupedShape] for a list item, the same in every state. */
@Composable
@ReadOnlyComposable
fun groupedShapes(index: Int, count: Int): ListItemShapes = groupedShape(index, count).let { ListItemShapes(it, it, it, it, it, it) }

/** The row at [index] of [count] drawn as its part of the group: the surface, its edges' hairline, and the one between it and the row above, from [inset]. */
@Composable
fun Modifier.groupedRow(index: Int, count: Int, inset: Float = 16f): Modifier {
    val shape = groupedShape(index, count)
    val line = tokens.border
    val middle = index > 0 && index < count - 1
    return background(tokens.surface, shape).drawWithCache {
        val stroke = 1.dp.toPx()
        val insetPx = inset.dp.toPx()
        val halfStroke = stroke / 2f
        // Half a stroke in from the group's own edges, and past the row where it goes on into the next.
        val top = if (index == 0) halfStroke else -stroke
        val bottom = if (index == count - 1) size.height - halfStroke else size.height + stroke
        val outline = if (middle) null else shape.createOutline(Size(size.width - stroke, bottom - top), layoutDirection, this)
        val borderStyle = Stroke(stroke)
        onDrawWithContent {
            drawContent()
            if (middle) {
                drawLine(line, Offset(halfStroke, 0f), Offset(halfStroke, size.height), stroke)
                drawLine(line, Offset(size.width - halfStroke, 0f), Offset(size.width - halfStroke, size.height), stroke)
            } else {
                clipRect { translate(halfStroke, top) { drawOutline(outline!!, line, style = borderStyle) } }
            }
            if (index > 0) drawLine(line, Offset(insetPx, halfStroke), Offset(size.width, halfStroke), stroke)
        }
    }
}
