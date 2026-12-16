package cc.hyoban.moments.ui.ledger

import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.theme.tokens
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.rememberHaptics
import cc.hyoban.moments.ui.design.cardSurface
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.format.formatDate
import cc.hyoban.moments.ui.format.weekdayLetters
import cc.hyoban.moments.ui.theme.LocalSurfaceLevel
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.fill
import java.time.LocalDate
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import java.time.YearMonth

// The ledger's charts, drawn on a canvas: thin marks from one baseline, a 2dp gap of the card
// between touching marks, a single series in the primary and categories in a fixed order of
// colour-blind-safe hues, each chart readable by tapping a mark and by TalkBack.

// The data-viz palette's categorical hues in their validated order, the tokens' series-1 …
// series-6 in each mode.

/** How many categories get a hue of their own; the rest are summed as 其他, in grey. */
const val SERIES_COUNT = 6

@Composable
fun seriesColors(): List<Color> =
    tokens.run { listOf(series1, series2, series3, series4, series5, series6) }

/** The colour of 其他 and of a period compared with: recessive, beside the series. */
@Composable
fun otherColor(): Color = tokens.borderStrong

/** A chart's marks growing in from nothing whenever [key] changes, read only while drawing. */
@Composable
private fun rememberReveal(key: Any?): Animatable<Float, *> {
    val progress = remember(key) { Animatable(0f) }
    val spec = AppTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(progress) { progress.animateTo(1f, spec) }
    return progress
}

/**
 * A chart on a card: its title, a line reading out what is picked or else what stands out,
 * and when the pick leads to bills, a button to them; a legend for two series or more.
 */
@Composable
fun ChartCard(
    title: String,
    readout: String,
    modifier: Modifier = Modifier,
    legend: List<Pair<String, Color>> = emptyList(),
    onOpen: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    StatCard(title, readout, modifier, onOpen) {
        Column(Modifier.padding(start = Space.l, end = Space.l, bottom = Space.l)) {
            if (legend.isNotEmpty()) {
                FlowRow(Modifier.padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                    legend.forEach { (label, color) -> LegendKey(label, color) }
                }
            }
            Spacer(Modifier.height(Space.m))
            content()
        }
    }
}

/** A card of the statistics, headed as [ChartCard] says, over [content] from edge to edge: a chart, or rows. */
@Composable
fun StatCard(
    title: String,
    readout: String,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.xs).cardSurface(LocalSurfaceLevel.current.raised.fill())) {
        Row(
            Modifier.fillMaxWidth().padding(start = Space.l, end = Space.s, top = Space.m).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = AppTheme.typography.body.strong)
                Text(
                    readout,
                    style = AppTheme.typography.body,
                    color = tokens.tx2,
                    maxLines = 2,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (onOpen != null) TextButton(onClick = onOpen) { Text(stringResource(Res.string.ledger_open_bills)) }
        }
        content()
    }
}

@Composable
private fun LegendKey(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(Space.xs))
        Text(label, style = AppTheme.typography.caption, color = tokens.tx2, maxLines = 1)
    }
}

/** Labels under a chart: one per mark when there are as many, else spread from end to end. */
@Composable
private fun Axis(labels: List<String>, count: Int) {
    Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = if (labels.size == count) Arrangement.Start else Arrangement.SpaceBetween) {
        labels.forEach {
            Text(
                it,
                style = AppTheme.typography.caption,
                color = tokens.tx2,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = if (labels.size == count) Modifier.weight(1f) else Modifier,
            )
        }
    }
}

/** A bar between [top] and [bottom], its data end rounded, at the bottom when it [falls], and square on the baseline. */
private fun DrawScope.bar(color: Color, left: Float, top: Float, width: Float, bottom: Float, round: Boolean, falls: Boolean = false, scratch: Path = Path()) {
    if (bottom - top <= 0f) return
    val corner = CornerRadius(if (round) min(4.dp.toPx(), min(width / 2, bottom - top)) else 0f)
    scratch.rewind()
    scratch.addRoundRect(
        if (falls) RoundRect(left, top, left + width, bottom, bottomLeftCornerRadius = corner, bottomRightCornerRadius = corner)
        else RoundRect(left, top, left + width, bottom, topLeftCornerRadius = corner, topRightCornerRadius = corner),
    )
    drawPath(scratch, color)
}

/**
 * Columns from one baseline, a column a slot: [series] side by side in each slot, or one on
 * another when [stacked]; with a [reference], an average, a dashed line across at it. A tap
 * picks a slot, and again lets it go; the others fade back.
 */
@Composable
fun BarChart(
    series: List<List<Long>>,
    colors: List<Color>,
    axis: List<String>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    height: Dp = 120.dp,
    reference: Long? = null,
) {
    val count = series.firstOrNull()?.size ?: 0
    if (count == 0) return
    val reveal = rememberReveal(series)
    val base = tokens.border
    val referenceColor = tokens.tx2
    val select by rememberUpdatedState(onSelect)
    val picked by rememberUpdatedState(selected)
    val haptics = rememberHaptics()
    val barPath = remember { Path() }
    val (max, min) = remember(series, stacked, count) {
        val hi = (if (stacked) (0 until count).maxOf { i -> series.sumOf { it[i].coerceAtLeast(0) } } else series.maxOf { s -> s.maxOf { it } }).coerceAtLeast(1)
        val lo = if (stacked) 0 else series.minOf { s -> s.minOf { it } }.coerceAtMost(0)
        hi to lo
    }
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .semantics { contentDescription = description }
                .pointerInput(count) {
                    detectTapGestures { offset ->
                        val index = (offset.x / (size.width.toFloat() / count)).toInt().coerceIn(0, count - 1)
                        if (index != picked) haptics.tick()
                        select(if (index == picked) null else index)
                    }
                },
        ) {
            val slot = size.width / count
            val gap = 2.dp.toPx()
            val group = min(slot * 0.7f, if (stacked) 24.dp.toPx() else 24.dp.toPx() * series.size + gap * (series.size - 1))
            val width = if (stacked) group else (group - gap * (series.size - 1)) / series.size
            val scale = (size.height - gap) / (max - min)
            val bottom = size.height + min * scale
            for (i in 0 until count) {
                val alpha = if (picked == null || picked == i) 1f else 0.4f
                val left = i * slot + (slot - group) / 2
                if (stacked) {
                    var top = bottom
                    val last = series.indices.lastOrNull { series[it][i] > 0 }
                    series.forEachIndexed { s, values ->
                        val value = values[i].coerceAtLeast(0)
                        if (value == 0L) return@forEachIndexed
                        val h = value * scale * reveal.value
                        bar(colors[s].copy(alpha = alpha), left, top - h + if (s == last) 0f else gap, width, top, s == last, scratch = barPath)
                        top -= h
                    }
                } else {
                    series.forEachIndexed { s, values ->
                        val h = values[i] * scale * reveal.value
                        val x = left + s * (width + gap)
                        if (h >= 0) bar(colors[s].copy(alpha = alpha), x, bottom - h, width, bottom, true, scratch = barPath)
                        else bar(colors[s].copy(alpha = alpha), x, bottom, width, bottom - h, true, falls = true, scratch = barPath)
                    }
                }
            }
            drawLine(base, Offset(0f, bottom), Offset(size.width, bottom), strokeWidth = 1.dp.toPx())
            if (reference != null) {
                val y = bottom - reference * scale
                val dash = 3.dp.toPx()
                drawLine(referenceColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
            }
        }
        Axis(axis, count)
    }
}

/**
 * Lines over [length] steps, each from the first and as far as it has values; with [area], a
 * wash under the first. From zero unless [zeroBased] is off, when it spans the values' range.
 * A tap picks a step, marked down the chart, and again lets it go.
 */
@Composable
fun LineChart(
    lines: List<List<Long>>,
    colors: List<Color>,
    length: Int,
    axis: List<String>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    area: Boolean = false,
    zeroBased: Boolean = true,
) {
    if (length < 2 || lines.all { it.isEmpty() }) return
    val reveal = rememberReveal(lines)
    val base = tokens.border
    val surface = LocalSurfaceLevel.current.raised.fill()
    val select by rememberUpdatedState(onSelect)
    val picked by rememberUpdatedState(selected)
    val haptics = rememberHaptics()
    val (low, span) = remember(lines, zeroBased) {
        val values = lines.flatten()
        val hi = values.max().coerceAtLeast(if (zeroBased) 1 else values.max())
        val lo = if (zeroBased) min(0, values.min()) else values.min()
        lo to (hi - lo).coerceAtLeast(1).toFloat()
    }
    val linePath = remember { Path() }
    val washPath = remember { Path() }
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(120.dp)
                .semantics { contentDescription = description }
                .pointerInput(length) {
                    detectTapGestures { offset ->
                        val index = (offset.x / size.width * (length - 1)).roundToInt().coerceIn(0, length - 1)
                        if (index != picked) haptics.tick()
                        select(if (index == picked) null else index)
                    }
                },
        ) {
            val inset = 6.dp.toPx()
            val h = size.height - inset * 2
            fun x(i: Int) = i.toFloat() / (length - 1) * size.width
            fun y(v: Long) = inset + h - (v - low) / span * h
            if (low < 0) drawLine(base, Offset(0f, y(0)), Offset(size.width, y(0)), strokeWidth = 1.dp.toPx())
            drawLine(base, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            clipRect(right = size.width * reveal.value) {
                // Drawn last to first, so the first, the period itself, is over what it is compared with.
                lines.indices.reversed().forEach { index ->
                    val line = lines[index]
                    if (line.isEmpty()) return@forEach
                    linePath.rewind()
                    linePath.moveTo(x(0), y(line[0]))
                    for (i in 1 until line.size) linePath.lineTo(x(i), y(line[i]))
                    if (area && index == 0) {
                        washPath.rewind()
                        washPath.addPath(linePath)
                        washPath.lineTo(x(line.size - 1), size.height)
                        washPath.lineTo(x(0), size.height)
                        washPath.close()
                        drawPath(washPath, colors[0].copy(alpha = 0.1f))
                    }
                    drawPath(linePath, colors[index], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            val mark = picked ?: lines[0].lastIndex.takeIf { it >= 0 && reveal.value == 1f }
            if (picked != null) drawLine(base, Offset(x(picked!!), 0f), Offset(x(picked!!), size.height), strokeWidth = 1.dp.toPx())
            if (mark != null) {
                lines.forEachIndexed { index, line ->
                    if (mark > line.lastIndex || (picked == null && index > 0)) return@forEachIndexed
                    val center = Offset(x(mark), y(line[mark]))
                    drawCircle(surface, 6.dp.toPx(), center)
                    drawCircle(colors[index], 4.dp.toPx(), center)
                }
            }
        }
        Axis(axis, -1)
    }
}

/**
 * Shares of a whole as a ring, clockwise from the top, a 2dp gap of the card between them;
 * a tap on one picks it, drawn wider while the rest fade, and [center] says what it is.
 */
@Composable
fun DonutChart(
    slices: List<Pair<Long, Color>>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    center: @Composable () -> Unit,
) {
    val total = slices.sumOf { it.first }.coerceAtLeast(1)
    val reveal = rememberReveal(slices)
    val select by rememberUpdatedState(onSelect)
    val picked by rememberUpdatedState(selected)
    val haptics = rememberHaptics()
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = description }
                    .pointerInput(slices) {
                        detectTapGestures { offset ->
                            val dx = offset.x - size.width / 2f
                            val dy = offset.y - size.height / 2f
                            val radius = size.width / 2f
                            if (hypot(dx, dy) !in radius * 0.55f..radius) return@detectTapGestures select(null)
                            val angle = (Math.toDegrees(atan2(dy, dx).toDouble()) + 90 + 360) % 360
                            var start = 0.0
                            val index = slices.indexOfFirst { (cents, _) -> start += cents * 360.0 / total; angle < start }
                            if (index >= 0 && index != picked) haptics.tick()
                            select(if (index == picked || index < 0) null else index)
                        }
                    },
            ) {
                val wide = 36.dp.toPx()
                val thin = 26.dp.toPx()
                val radius = size.width / 2 - wide / 2
                val gap = if (slices.size > 1) Math.toDegrees(2.dp.toPx() / radius.toDouble()).toFloat() else 0f
                var start = -90f
                slices.forEachIndexed { index, (cents, color) ->
                    val sweep = cents * 360f / total * reveal.value
                    val stroke = if (picked == index) wide else thin
                    val alpha = if (picked == null || picked == index) 1f else 0.4f
                    if (sweep > gap) {
                        drawArc(
                            color.copy(alpha = alpha),
                            startAngle = start + gap / 2,
                            sweepAngle = sweep - gap,
                            useCenter = false,
                            topLeft = Offset(size.width / 2 - radius, size.height / 2 - radius),
                            size = Size(radius * 2, radius * 2),
                            style = Stroke(stroke),
                        )
                    }
                    start += sweep
                }
            }
            Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) { center() }
        }
    }
}

/** Which of four steps of the primary a day's spending is, by its quartile among the days with any; 0 for none. */
private fun levelsOf(values: Collection<Long>): (Long) -> Int {
    val sorted = values.filter { it > 0 }.sorted()
    if (sorted.isEmpty()) return { 0 }
    val cuts = listOf(0.25, 0.5, 0.75).map { sorted[((sorted.size - 1) * it).roundToInt()] }
    return { value -> if (value <= 0) 0 else 1 + cuts.count { value > it } }
}

private val LEVEL_ALPHA = listOf(0f, 0.2f, 0.4f, 0.65f, 0.9f)

/**
 * A month's days as a calendar from Monday, each filled with the primary as deep as what was
 * spent that day, leading to its bills.
 */
@Composable
fun MonthHeatmap(month: LocalDate, byDay: Map<LocalDate, Long>, currency: String, onDay: (LocalDate) -> Unit) {
    val primary = tokens.accent
    val level = remember(byDay) { levelsOf(byDay.values) }
    val lead = month.dayOfWeek.value - 1
    val days = month.lengthOfMonth()
    val weeks = (lead + days + 6) / 7
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            weekdayLetters().forEach {
                Text(it, style = AppTheme.typography.caption, color = tokens.tx2, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        for (week in 0 until weeks) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (column in 0 until 7) {
                    val day = week * 7 + column - lead + 1
                    Box(Modifier.weight(1f).aspectRatio(1f)) {
                        if (day in 1..days) {
                            val date = month.withDayOfMonth(day)
                            val cents = byDay[date] ?: 0
                            val step = level(cents)
                            val description = listOfNotNull(formatDate(date.toString(), today = date), moneyOrNull(cents, currency)).joinToString(" ")
                            val cellShape = AppTheme.shapes.medium
                            Box(
                                if (step == 0) {
                                    Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = description }
                                } else {
                                    Modifier.fillMaxSize()
                                        .background(primary.copy(alpha = LEVEL_ALPHA[step]), cellShape)
                                        .clickable { onDay(date) }
                                        .clearAndSetSemantics {
                                            contentDescription = description
                                            role = Role.Button
                                            onClick { onDay(date); true }
                                        }
                                        .testTag("heat_$date")
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$day",
                                    style = AppTheme.typography.caption,
                                    color = when {
                                        step >= 3 -> tokens.onAccent
                                        step > 0 -> tokens.tx
                                        else -> tokens.tx2
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun moneyOrNull(cents: Long, currency: String) = if (cents == 0L) null else money(cents, currency)

/**
 * A year's days, its months down and their days across, each as deep a step of the primary as
 * what was spent; a tap picks a day, marked with a ring, and again lets it go.
 */
@Composable
fun YearHeatmap(year: Int, byDay: Map<LocalDate, Long>, selected: LocalDate?, onSelect: (LocalDate?) -> Unit, description: String) {
    val primary = tokens.accent
    val empty = tokens.border.copy(alpha = 0.5f)
    val ink = tokens.tx
    val labelColor = tokens.tx2
    val measurer = rememberTextMeasurer()
    val labelStyle = AppTheme.typography.caption
    val level = remember(year, byDay) { levelsOf(byDay.filterKeys { it.year == year }.values) }
    // Precompute month lengths, per-day steps, and the 4 quarter labels outside the Canvas draw loop.
    val monthLengths = remember(year) { IntArray(12) { YearMonth.of(year, it + 1).lengthOfMonth() } }
    val steps = remember(year, byDay, level) {
        Array(12) { m ->
            val ym = YearMonth.of(year, m + 1)
            IntArray(ym.lengthOfMonth()) { d -> level(byDay[ym.atDay(d + 1)] ?: 0) }
        }
    }
    val quarterLabels = remember(labelStyle, labelColor) {
        val style = labelStyle.copy(color = labelColor)
        listOf(1, 4, 7, 10).map { m -> m to measurer.measure("$m", style) }
    }
    val select by rememberUpdatedState(onSelect)
    val picked by rememberUpdatedState(selected)
    val haptics = rememberHaptics()
    val gutter = 20.dp
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(31f / 12f * 0.9f)
            .semantics { contentDescription = description }
            .pointerInput(year) {
                detectTapGestures { offset ->
                    val left = gutter.toPx()
                    val cell = (size.width - left) / 31f
                    val row = (offset.y / (size.height / 12f)).toInt().coerceIn(0, 11)
                    val column = ((offset.x - left) / cell).toInt()
                    val month = YearMonth.of(year, row + 1)
                    val date = if (column in 0 until month.lengthOfMonth()) month.atDay(column + 1) else null
                    if (date != null && date != picked) haptics.tick()
                    select(if (date == picked) null else date)
                }
            },
    ) {
        val left = gutter.toPx()
        val cellWidth = (size.width - left) / 31f
        val cellHeight = size.height / 12f
        val gap = 2.dp.toPx()
        val radius = CornerRadius(2.dp.toPx())
        val cell = Size(cellWidth - gap, cellHeight - gap)
        val pickedStroke = Stroke(1.5.dp.toPx())
        val pickedMonth = if (picked?.year == year) picked!!.monthValue - 1 else -1
        val pickedDay = if (pickedMonth >= 0) picked!!.dayOfMonth - 1 else -1
        for ((month, text) in quarterLabels) {
            drawText(text, topLeft = Offset(0f, (month - 1) * cellHeight + (cellHeight - text.size.height) / 2))
        }
        for (m in 0 until 12) {
            val rowSteps = steps[m]
            val y = m * cellHeight + gap / 2
            for (d in 0 until monthLengths[m]) {
                val step = rowSteps[d]
                val topLeft = Offset(left + d * cellWidth + gap / 2, y)
                drawRoundRect(if (step == 0) empty else primary.copy(alpha = LEVEL_ALPHA[step]), topLeft, cell, radius)
                if (m == pickedMonth && d == pickedDay) drawRoundRect(ink, topLeft, cell, radius, style = pickedStroke)
            }
        }
    }
}
