package cc.hyoban.moments.ui.design

import cc.hyoban.moments.res.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.theme.Corners
import cc.hyoban.moments.ui.theme.tokens
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import cc.hyoban.moments.ui.components.currentLocale

/**
 * Picking a day and the time on it in one dialog: a month of days, stepped through by its
 * arrows, the day chosen in the ink and today's number in the accent; under it the hour and
 * minute, typed. The design's own, in place of Material's date picker and clock dial. Given a
 * [reset], a button at the start of its buttons goes back to a time worked out elsewhere (用照片的时间).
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
    var chosen by rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    var month by rememberSaveable { mutableStateOf(YearMonth.from(day).toString()) }
    var hours by rememberSaveable { mutableStateOf("%02d".format(hour)) }
    var minutes by rememberSaveable { mutableStateOf("%02d".format(minute)) }
    val h = hours.toIntOrNull()?.takeIf { it in 0..23 }
    val m = minutes.toIntOrNull()?.takeIf { it in 0..59 }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { if (h != null && m != null) onPick(LocalDate.ofEpochDay(chosen), h, m) }, enabled = h != null && m != null, modifier = Modifier.testTag("time_confirm")) {
                Text(stringResource(Res.string.action_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
        startButton = reset?.let { (label, act) -> { TextButton(onClick = act, modifier = Modifier.testTag("time_reset")) { Text(label) } } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                MonthGrid(YearMonth.parse(month), LocalDate.ofEpochDay(chosen), onMonth = { month = it.toString() }, onDay = { chosen = it.toEpochDay() })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.label_time), style = AppTheme.typography.body, color = tokens.tx2, modifier = Modifier.weight(1f))
                    TimePart(hours, { hours = it }, "time_hour")
                    Text(":", style = AppTheme.typography.title)
                    TimePart(minutes, { minutes = it }, "time_minute")
                }
            }
        },
    )
}

/**
 * Picking a day alone, as [DateTimeDialog] does without the time, under a [title]; the days in
 * [marked] carry a dot under their number, as the days something was kept on.
 */
@Composable
fun DateDialog(day: LocalDate, title: String, onDismiss: () -> Unit, marked: Set<LocalDate> = emptySet(), onPick: (LocalDate) -> Unit) {
    var chosen by rememberSaveable { mutableLongStateOf(day.toEpochDay()) }
    var month by rememberSaveable { mutableStateOf(YearMonth.from(day).toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onPick(LocalDate.ofEpochDay(chosen)) }, modifier = Modifier.testTag("date_confirm")) {
                Text(stringResource(Res.string.action_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
        title = { Text(title) },
        text = { MonthGrid(YearMonth.parse(month), LocalDate.ofEpochDay(chosen), onMonth = { month = it.toString() }, onDay = { chosen = it.toEpochDay() }, marked = marked) },
    )
}

/** Two digits of the time, typed into a capsule on the pressed grey. */
@Composable
private fun TimePart(value: String, onChange: (String) -> Unit, tag: String) {
    BasicTextField(
        rememberFieldState(value, onChange),
        inputTransformation = {
            val digits = asCharSequence().filter(Char::isDigit).take(2)
            if (digits.length != length) replace(0, length, digits)
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = AppTheme.typography.title.copy(color = tokens.tx, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(tokens.tx),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(64.dp).clip(Corners.full).background(tokens.fill).padding(vertical = 8.dp).testTag(tag),
    )
}

/** A month's days under its name and the weekdays, Monday first, [chosen] in the ink, [marked] dotted. */
@Composable
private fun MonthGrid(month: YearMonth, chosen: LocalDate, onMonth: (YearMonth) -> Unit, onDay: (LocalDate) -> Unit, marked: Set<LocalDate> = emptySet()) {
    val locale = currentLocale()
    val today = remember { LocalDate.now() }
    val title = month.format(DateTimeFormatter.ofPattern(if (locale.language == "zh") "yyyy年M月" else "MMMM yyyy", locale))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = AppTheme.typography.body.strong, modifier = Modifier.weight(1f).padding(start = 4.dp))
            IconButton(onClick = { onMonth(month.minusMonths(1)) }) {
                Icon(AppIcons.ChevronLeft, contentDescription = stringResource(Res.string.action_previous_month), tint = tokens.tx2)
            }
            IconButton(onClick = { onMonth(month.plusMonths(1)) }) {
                Icon(AppIcons.ChevronRight, contentDescription = stringResource(Res.string.action_next_month), tint = tokens.tx2)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            DayOfWeek.entries.forEach { weekday ->
                Text(
                    weekday.getDisplayName(TextStyle.NARROW, locale),
                    style = AppTheme.typography.caption,
                    color = tokens.tx3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                )
            }
        }
        val first = month.atDay(1)
        val lead = first.dayOfWeek.value - 1
        val cells = (List(lead) { null } + (1..month.lengthOfMonth()).map(month::atDay)).chunked(7)
        cells.forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                        if (date != null) {
                            val on = date == chosen
                            val label = date.toString()
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape)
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
                repeat(7 - week.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}
