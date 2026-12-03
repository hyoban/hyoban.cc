package cc.hyoban.moments.ui.design

import cc.hyoban.moments.res.*
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.components.currentLocale
import cc.hyoban.moments.ui.theme.Corners
import cc.hyoban.moments.ui.theme.tokens
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Picking a day and the time on it in one dialog: a month of days, swiped or stepped through by
 * its arrows, its title opening the year's months; the day chosen in the ink and today's number in
 * the accent. Under it 今天 and 昨天, and the hour and minute on wheels. The design's own, in place of
 * Material's date picker and clock dial. Given a [reset], a button at the start of its buttons goes
 * back to a time worked out elsewhere (用照片的时间).
 */
@Composable
fun DateTimeDialog(
    day: LocalDate,
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    reset: Pair<String, () -> Unit>? = null,
    onPick: (LocalDate, Int, Int) -> Unit,
) {
    val calendar = rememberCalendar(day)
    var hours by rememberSaveable { mutableIntStateOf(hour.coerceIn(0, 23)) }
    var minutes by rememberSaveable { mutableIntStateOf(minute.coerceIn(0, 59)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onPick(calendar.chosen, hours, minutes) }, modifier = Modifier.testTag("time_confirm")) {
                Text(stringResource(Res.string.action_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
        startButton = reset?.let { (label, act) -> { TextButton(onClick = act, modifier = Modifier.testTag("time_reset")) { Text(label) } } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Calendar(calendar)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Shortcuts(calendar, Modifier.weight(1f))
                    Wheel(hours, 24, { hours = it }, stringResource(Res.string.label_hour), "time_hour")
                    Text(":", style = AppTheme.typography.title, modifier = Modifier.padding(horizontal = 4.dp))
                    Wheel(minutes, 60, { minutes = it }, stringResource(Res.string.label_minute), "time_minute")
                }
            }
        },
    )
}

/**
 * Picking a day alone, as [DateTimeDialog] does without the time, under a [title] if there is
 * one; the days in [marked] carry a dot under their number, as the days something was kept on.
 */
@Composable
fun DateDialog(day: LocalDate, title: String?, onDismiss: () -> Unit, marked: Set<LocalDate> = emptySet(), onPick: (LocalDate) -> Unit) {
    val calendar = rememberCalendar(day)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onPick(calendar.chosen) }, modifier = Modifier.testTag("date_confirm")) {
                Text(stringResource(Res.string.action_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
        title = title?.let { { Text(it) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Calendar(calendar, marked)
                Shortcuts(calendar)
            }
        },
    )
}

/** Months a calendar can page through, either side of the day it opened on. */
private const val MONTHS = 12 * 200

/** The day chosen, the month shown (a page of [pager], counted from [anchor]) and whether the year's months are open. */
private class CalendarState(val anchor: YearMonth, val pager: PagerState, chosenDay: androidx.compose.runtime.MutableLongState, choosingMonth: androidx.compose.runtime.MutableState<Boolean>, shownYear: androidx.compose.runtime.MutableIntState) {
    private var chosenEpoch by chosenDay
    var choosingMonth by choosingMonth
    var year by shownYear
    val chosen: LocalDate get() = LocalDate.ofEpochDay(chosenEpoch)
    fun choose(day: LocalDate) { chosenEpoch = day.toEpochDay() }
    fun monthAt(page: Int): YearMonth = anchor.plusMonths((page - MONTHS / 2).toLong())
    fun pageOf(month: YearMonth): Int = (MONTHS / 2 + ChronoUnit.MONTHS.between(anchor, month).toInt()).coerceIn(0, MONTHS - 1)
    val shown: YearMonth get() = monthAt(pager.currentPage)
}

@Composable
private fun rememberCalendar(day: LocalDate): CalendarState {
    val anchor = YearMonth.parse(rememberSaveable { YearMonth.from(day).toString() })
    val pager = rememberPagerState(initialPage = MONTHS / 2) { MONTHS }
    val chosen = rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    val choosing = rememberSaveable { mutableStateOf(false) }
    val year = rememberSaveable { mutableIntStateOf(day.year) }
    return remember(anchor, pager) { CalendarState(anchor, pager, chosen, choosing, year) }
}

/**
 * The month's title and arrows over its days, swiped a month at a time. A tap on the title
 * opens the year's twelve months in the days' place, the arrows then stepping a year.
 */
@Composable
private fun Calendar(state: CalendarState, marked: Set<LocalDate> = emptySet()) {
    val locale = currentLocale()
    val zh = locale.language == "zh"
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val shown = state.shown
    val title = if (state.choosingMonth) {
        if (zh) "${state.year}年" else state.year.toString()
    } else {
        shown.format(DateTimeFormatter.ofPattern(if (zh) "yyyy年M月" else "MMMM yyyy", locale))
    }
    fun step(by: Int) {
        if (state.choosingMonth) state.year += by
        else scope.launch { state.pager.animateScrollToPage(state.pager.currentPage + by) }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(Corners.full)
                    .clickable(role = Role.Button) {
                        if (!state.choosingMonth) state.year = shown.year
                        state.choosingMonth = !state.choosingMonth
                        haptics.tick()
                    }
                    .semantics { contentDescription = title }
                    .padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
                    .testTag("calendar_title"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = AppTheme.typography.body.strong)
                Icon(
                    AppIcons.CaretDown,
                    contentDescription = stringResource(Res.string.action_choose_month),
                    tint = tokens.tx2,
                    modifier = Modifier.size(20.dp).rotate(if (state.choosingMonth) 180f else 0f),
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { step(-1) }) {
                Icon(AppIcons.ChevronLeft, contentDescription = stringResource(if (state.choosingMonth) Res.string.action_previous_year else Res.string.action_previous_month), tint = tokens.tx2)
            }
            IconButton(onClick = { step(1) }) {
                Icon(AppIcons.ChevronRight, contentDescription = stringResource(if (state.choosingMonth) Res.string.action_next_year else Res.string.action_next_month), tint = tokens.tx2)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Six weeks always, so the dialog keeps its height from month to month and with the months open.
            val cell = maxWidth / 7
            val weekdays = 28.dp
            Crossfade(state.choosingMonth, Modifier.fillMaxWidth().height(weekdays + cell * 6), label = "calendar") { months ->
                if (months) {
                    Months(state.year, shown, Modifier.fillMaxSize()) { month ->
                        scope.launch { state.pager.scrollToPage(state.pageOf(YearMonth.of(state.year, month))) }
                        state.choosingMonth = false
                    }
                } else {
                    Column {
                        Row(Modifier.fillMaxWidth().height(weekdays), verticalAlignment = Alignment.CenterVertically) {
                            DayOfWeek.entries.forEach { weekday ->
                                Text(
                                    weekday.getDisplayName(TextStyle.NARROW, locale),
                                    style = AppTheme.typography.caption,
                                    color = tokens.tx3,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        HorizontalPager(state.pager, Modifier.fillMaxWidth(), key = { it }) { page ->
                            Days(state.monthAt(page), state.chosen, cell, marked) { state.choose(it) }
                        }
                    }
                }
            }
        }
    }
}

/** A month's days in six weeks of [cell]s, Monday first, [chosen] in the ink, [marked] dotted. */
@Composable
private fun Days(month: YearMonth, chosen: LocalDate, cell: Dp, marked: Set<LocalDate>, onDay: (LocalDate) -> Unit) {
    val today = remember { LocalDate.now() }
    val lead = month.atDay(1).dayOfWeek.value - 1
    val cells = (List(lead) { null } + (1..month.lengthOfMonth()).map(month::atDay)).let { it + List(42 - it.size) { null } }.chunked(7)
    Column {
        cells.forEach { week ->
            Row(Modifier.fillMaxWidth().height(cell)) {
                week.forEach { date ->
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                        if (date != null) {
                            val on = date == chosen
                            val label = date.toString()
                            Box(
                                Modifier.fillMaxSize().clip(CircleShape)
                                    .then(if (on) Modifier.background(tokens.tx) else Modifier)
                                    .clickable(role = Role.RadioButton) { onDay(date) }
                                    .semantics { selected = on; contentDescription = label },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    date.dayOfMonth.toString(),
                                    style = AppTheme.typography.label,
                                    color = when {
                                        on -> tokens.bg
                                        date == today -> tokens.accent
                                        else -> tokens.tx
                                    },
                                )
                                if (date in marked) Box(
                                    Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(4.dp)
                                        .background(if (on) tokens.bg else tokens.tx2, CircleShape),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A [year]'s twelve months, three a row, the one [shown] in the ink and this month in the accent. */
@Composable
private fun Months(year: Int, shown: YearMonth, modifier: Modifier, onMonth: (Int) -> Unit) {
    val locale = currentLocale()
    val now = remember { YearMonth.now() }
    Column(modifier, verticalArrangement = Arrangement.SpaceEvenly) {
        (1..12).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { m ->
                    val month = YearMonth.of(year, m)
                    val on = month == shown
                    val name = Month.of(m).getDisplayName(TextStyle.SHORT, locale)
                    Box(
                        Modifier.weight(1f).height(44.dp).clip(Corners.full)
                            .background(if (on) tokens.tx else tokens.fill)
                            .clickable(role = Role.RadioButton) { onMonth(m) }
                            .semantics { selected = on }
                            .testTag("calendar_month_$m"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name,
                            style = AppTheme.typography.label,
                            color = when {
                                on -> tokens.bg
                                month == now -> tokens.accent
                                else -> tokens.tx
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 今天 and 昨天: a tap chooses the day and turns the calendar to it. */
@Composable
private fun Shortcuts(state: CalendarState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(today to Res.string.label_today, today.minusDays(1) to Res.string.label_yesterday).forEach { (day, label) ->
            FilterChip(
                selected = state.chosen == day,
                onClick = {
                    state.choose(day)
                    state.choosingMonth = false
                    scope.launch { state.pager.animateScrollToPage(state.pageOf(YearMonth.from(day))) }
                },
                label = { Text(stringResource(label)) },
            )
        }
    }
}

/** Rows of a wheel, three showing, the middle one chosen. */
private val WheelRow = 36.dp

/** Rounds a wheel goes either way, so it turns past 59 to 00 as a clock does. */
private const val WheelLoops = 200

/**
 * One of [count] two-digit numbers on a wheel: dragged or flung, it settles on a row, ticking at
 * each; a tap on a row turns it there. Mouse wheels scroll it and it settles once they stop.
 */
@Composable
private fun Wheel(value: Int, count: Int, onChange: (Int) -> Unit, label: String, tag: String) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = count * WheelLoops / 2 + value)
    val fling = rememberSnapFlingBehavior(state, SnapPosition.Start)
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val rowPx = with(LocalDensity.current) { WheelRow.toPx() }
    val centred by remember { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > rowPx / 2) 1 else 0 } }
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(state, count) {
        snapshotFlow { centred % count }.distinctUntilChanged().drop(1).collect { haptics.tick(); change(it) }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.distinctUntilChanged().filter { !it }.collect {
            if (state.firstVisibleItemScrollOffset != 0) state.animateScrollToItem(centred)
        }
    }
    val current = centred % count
    Box(
        Modifier.width(56.dp).height(WheelRow * 3).semantics { contentDescription = "$label ${"%02d".format(current)}" }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(WheelRow).clip(Corners.full).background(tokens.fill))
        LazyColumn(state = state, flingBehavior = fling, contentPadding = PaddingValues(vertical = WheelRow), modifier = Modifier.fillMaxSize()) {
            items(count * WheelLoops) { index ->
                val on = index == centred
                Box(
                    Modifier.fillMaxWidth().height(WheelRow).clickable(indication = null, interactionSource = null) {
                        scope.launch { state.animateScrollToItem(index) }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "%02d".format(index % count),
                        style = if (on) AppTheme.typography.title else AppTheme.typography.body,
                        color = if (on) tokens.tx else tokens.tx3,
                    )
                }
            }
        }
    }
}
