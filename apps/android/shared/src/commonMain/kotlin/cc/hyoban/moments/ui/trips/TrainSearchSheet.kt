package cc.hyoban.moments.ui.trips

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.transit.RailStation
import cc.hyoban.moments.data.transit.TrainRun
import cc.hyoban.moments.data.transit.TrainSearch
import cc.hyoban.moments.data.transit.TrainStops
import cc.hyoban.moments.plugins.RowField
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.DateDialog
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.ListItemDefaults
import cc.hyoban.moments.ui.design.ModalBottomSheet
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDate

/** Where the search has got: not asked yet, asking (the last trains kept meanwhile), unreachable, or the trains found. */
private sealed interface Search {
    data object Idle : Search
    data class Asking(val previous: List<TrainRun>) : Search
    data object Unreachable : Search
    data class Found(val trains: List<TrainRun>) : Search
}

/**
 * 查车次: the trains between two stations on a day, as 12306's own search finds them (asked with the
 * two stations and the date alone), the stations starting as the ride's ends ([from], [to]) where
 * 12306 knows them and chosen by name, pinyin or initials. A train tapped is read from its
 * timetable, and [onPick] gets its number and what it fills in, as picking from [TimetableSheet].
 */
@Composable
internal fun TrainSearchSheet(
    from: String?,
    to: String?,
    date: LocalDate,
    places: Map<String, Place>,
    onDismiss: () -> Unit,
    onPick: (String, TimetablePick) -> Unit,
) {
    var stations by remember { mutableStateOf<List<RailStation>?>(null) }
    var leaving by remember { mutableStateOf<RailStation?>(null) }
    var arriving by remember { mutableStateOf<RailStation?>(null) }
    var day by remember { mutableStateOf(date) }
    // What each field holds: the station's name once chosen, else what is being typed.
    var fromText by remember { mutableStateOf("") }
    var toText by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf<String?>(null) }
    val fromFocus = remember { FocusRequester() }
    val toFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var dating by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf<Search>(Search.Idle) }
    var reading by remember { mutableStateOf(false) }
    var unlisted by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val known = TrainSearch.stations()
        stations = known
        if (known == null) search = Search.Unreachable
        else {
            leaving = from?.let { TrainSearch.named(known, it) }
            arriving = to?.let { TrainSearch.named(known, it) }
            fromText = leaving?.name.orEmpty()
            toText = arriving?.name.orEmpty()
        }
        // Typing starts at once in the first station still missing.
        when {
            leaving == null -> fromFocus.requestFocus()
            arriving == null -> toFocus.requestFocus()
        }
    }
    LaunchedEffect(leaving, arriving, day) {
        val start = leaving
        val end = arriving
        if (start == null || end == null) return@LaunchedEffect
        // The last trains stay, greyed, until the new ones come, so the sheet keeps its height.
        search = Search.Asking((search as? Search.Found)?.trains ?: (search as? Search.Asking)?.previous.orEmpty())
        unlisted = false
        search = TrainSearch.trains(start, end, day)?.let { Search.Found(it) } ?: Search.Unreachable
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AppColors.sheet, modifier = Modifier.testTag("ride_search")) {
        // A station chosen fills its field and moves on to the other one while it is empty.
        val choose = { which: String, station: RailStation ->
            if (which == "from") {
                leaving = station; fromText = station.name
                if (arriving == null) toFocus.requestFocus() else focusManager.clearFocus()
            } else {
                arriving = station; toText = station.name
                if (leaving == null) fromFocus.requestFocus() else focusManager.clearFocus()
            }
        }
        val suggestions = { which: String, text: String, chosen: RailStation? ->
            if (focused != which || text.isBlank() || text == chosen?.name) emptyList()
            else stations?.let { TrainSearch.find(it, text, limit = 6) }.orEmpty()
        }
        LazyColumn(Modifier.padding(bottom = Space.l)) {
            item {
                Text(
                    stringResource(Res.string.ride_search),
                    style = AppTheme.typography.title,
                    modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.s).semantics { heading() },
                )
                StationField(
                    fromText, { fromText = it; leaving = null }, Res.string.ride_search_from, "ride_search_from",
                    Modifier.focusRequester(fromFocus).onFocusChanged { if (it.isFocused) focused = "from" else if (focused == "from") focused = null },
                ) {
                    IconButton(
                        {
                            val was = leaving; leaving = arriving; arriving = was
                            val text = fromText; fromText = toText; toText = text
                        },
                        Modifier.testTag("ride_search_swap"),
                    ) {
                        Icon(AppIcons.Swap, contentDescription = stringResource(Res.string.ride_search_swap))
                    }
                }
                Suggestions(suggestions("from", fromText, leaving)) { choose("from", it) }
                StationField(
                    toText, { toText = it; arriving = null }, Res.string.ride_search_to, "ride_search_to",
                    Modifier.focusRequester(toFocus).onFocusChanged { if (it.isFocused) focused = "to" else if (focused == "to") focused = null },
                )
                Suggestions(suggestions("to", toText, arriving)) { choose("to", it) }
                ListItem(
                    headlineContent = { Text(formatDay(day.toString())) },
                    supportingContent = { Text(stringResource(Res.string.ride_search_date)) },
                    leadingContent = { Icon(AppIcons.Calendar, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { dating = true }.testTag("ride_search_date"),
                )
                val caption = when {
                    reading -> stringResource(Res.string.ride_search_finding)
                    unlisted -> stringResource(Res.string.ride_search_off_timetable)
                    else -> when (val now = search) {
                        Search.Idle -> null
                        is Search.Asking -> stringResource(Res.string.ride_search_asking)
                        Search.Unreachable -> stringResource(Res.string.ride_search_unreachable)
                        is Search.Found ->
                            if (now.trains.isEmpty()) stringResource(Res.string.ride_search_none)
                            else pluralStringResource(Res.plurals.ride_search_count, now.trains.size, now.trains.size)
                    }
                }
                caption?.let {
                    Text(it, style = AppTheme.typography.caption, color = tokens.tx2, modifier = Modifier.padding(horizontal = Space.xl).padding(top = Space.l, bottom = Space.s))
                }
            }
            val asking = search is Search.Asking
            val trains = when (val now = search) {
                is Search.Found -> now.trains
                is Search.Asking -> now.previous
                else -> emptyList()
            }
            items(trains, key = { it.trainNo + it.from + it.departs }) { run ->
                ListItem(
                    headlineContent = { Text("${run.number}　${run.departs} → ${run.arrives}", color = if (asking) tokens.tx3 else tokens.tx) },
                    supportingContent = { Text(duration(run.minutes) + " · ${run.from} → ${run.to}") },
                    leadingContent = { Icon(AppIcons.Train, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .clickable(enabled = !reading && !asking) {
                            reading = true
                            unlisted = false
                            scope.launch {
                                try {
                                    val chosen = choose(run, places)
                                    if (chosen == null) unlisted = true else onPick(run.number, chosen)
                                } finally {
                                    reading = false
                                }
                            }
                        }
                        .testTag("ride_search_${run.number}"),
                )
            }
        }
    }
    if (dating) {
        DateDialog(day, stringResource(Res.string.ride_search_date), onDismiss = { dating = false }) {
            day = it
            dating = false
        }
    }
}

/** A station typed where it is shown: its name once chosen, else what is being typed for it. */
@Composable
private fun StationField(text: String, onText: (String) -> Unit, label: StringResource, tag: String, fieldModifier: Modifier, trailing: (@Composable () -> Unit)? = null) {
    ListItem(
        headlineContent = {
            RowField(text, onText, stringResource(Res.string.ride_search_hint), AppTheme.typography.body, KeyboardOptions(imeAction = ImeAction.Search), fieldModifier.fillMaxWidth().testTag(tag))
        },
        supportingContent = { Text(stringResource(label)) },
        leadingContent = { Icon(AppIcons.Pin, contentDescription = null) },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** The stations what is typed names, under its field, one tapped to choose it. */
@Composable
private fun Suggestions(found: List<RailStation>, onChoose: (RailStation) -> Unit) {
    Column(Modifier.padding(start = Space.xl)) {
        found.forEach { station ->
            ListItem(
                headlineContent = { Text(station.name) },
                supportingContent = { Text(listOf(station.pinyin, station.city).filter { it.isNotBlank() }.joinToString(" · ")) },
                leadingContent = { Icon(AppIcons.Train, contentDescription = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { onChoose(station) }.testTag("ride_station_${station.code}"),
            )
        }
    }
}

/** How long a train takes, `1小时46分`. */
@Composable
private fun duration(minutes: Int): String = stringResource(Res.string.ride_duration, (minutes / 60).toString(), "%02d".format(minutes % 60))

/** What [run] fills in, from its timetable between the stations it was found for; null when they aren't in it. */
private suspend fun choose(run: TrainRun, places: Map<String, Place>): TimetablePick? {
    val timetable = TrainStops.timetable(run) ?: return null
    val on = timetable.stops.indexOfFirst { it.name == run.from && it.departs != null }
    val off = timetable.stops.withIndex().firstOrNull { (index, stop) -> index > on && stop.name == run.to }?.index ?: return null
    if (on < 0) return null
    return pick(timetable, on, off, places)
}
