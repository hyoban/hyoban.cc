package cc.hyoban.moments.ui.trips

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.PlaceKind
import cc.hyoban.moments.data.transit.Timetable
import cc.hyoban.moments.data.transit.TimetableStop
import cc.hyoban.moments.data.transit.TrainStops
import cc.hyoban.moments.data.transit.ViaStation
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.compose.PlaceChoice
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.FilterChip
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.ListItemDefaults
import cc.hyoban.moments.ui.design.ModalBottomSheet
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * What picking from a train's timetable fills in: each end's station (null where none was found,
 * leaving the end as it was), when it was due to leave and arrive, and the stations between.
 */
internal data class TimetablePick(
    val from: PlaceChoice?,
    val to: PlaceChoice?,
    val departs: OffsetDateTime,
    val arrives: OffsetDateTime,
    val via: List<ViaStation>,
)

/** Where the lookup has got: asking 12306, found nothing for that day, or the timetable. */
private sealed interface Lookup {
    data object Asking : Lookup
    data object Missing : Lookup
    data class Found(val timetable: Timetable) : Lookup
}

/**
 * The train [number]'s timetable setting out on [date], from 12306 (asked with the number and date
 * alone): the station tapped first is where the ride got on, the one tapped after it where it got
 * off, and [onPick] gets both ends as places (a known station of that name, else a new one where
 * OpenStreetMap has it), their times and the stations between.
 */
@Composable
internal fun TimetableSheet(number: String, date: LocalDate, places: Map<String, Place>, onDismiss: () -> Unit, onPick: (TimetablePick) -> Unit) {
    var lookup by remember(number, date) { mutableStateOf<Lookup>(Lookup.Asking) }
    var boarding by remember(number, date) { mutableStateOf<Int?>(null) }
    var finding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(number, date) {
        lookup = TrainStops.timetable(number, date)?.let { Lookup.Found(it) } ?: Lookup.Missing
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = AppColors.sheet, modifier = Modifier.testTag("ride_timetable")) {
        LazyColumn(Modifier.padding(bottom = Space.l)) {
            item {
                Text(
                    "${number.trim().uppercase()} · ${formatDay(date.toString())}",
                    style = AppTheme.typography.title,
                    modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.s).semantics { heading() },
                )
                val found = (lookup as? Lookup.Found)?.timetable
                val caption = when {
                    finding -> stringResource(Res.string.ride_timetable_finding)
                    found != null -> stringResource(Res.string.ride_timetable_route, found.stops.first().name, found.stops.last().name)
                    lookup == Lookup.Missing -> stringResource(Res.string.ride_timetable_missing)
                    else -> stringResource(Res.string.ride_timetable_asking)
                }
                Text(caption, style = AppTheme.typography.caption, color = tokens.tx2, modifier = Modifier.padding(horizontal = Space.xl).padding(bottom = Space.s))
            }
            val timetable = (lookup as? Lookup.Found)?.timetable ?: return@LazyColumn
            itemsIndexed(timetable.stops) { index, stop ->
                val on = boarding
                // Before where it got on, or the first station once it has, there is nowhere to get off.
                val open = !finding && if (on == null) stop.departs != null else index == on || (index > on && stop.arrives != null)
                val mark = when (index) {
                    on -> Res.string.ride_timetable_on
                    else -> null
                }
                val markText = mark?.let { stringResource(it) }
                ListItem(
                    headlineContent = { Text(stop.name, color = if (open) tokens.tx else tokens.tx3) },
                    supportingContent = { Text(stopTimes(stop)) },
                    leadingContent = { Icon(if (mark != null) AppIcons.Train else AppIcons.Route, contentDescription = null) },
                    trailingContent = markText?.let { { FilterChip(true, { boarding = null }, label = { Text(it) }) } },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .clickable(enabled = open) {
                            when {
                                on == null -> boarding = index
                                index == on -> boarding = null
                                else -> {
                                    finding = true
                                    scope.launch {
                                        try {
                                            onPick(pick(timetable, on, index, places))
                                        } finally {
                                            finding = false
                                        }
                                    }
                                }
                            }
                        }
                        .semantics { markText?.let { stateDescription = it } }
                        .testTag("ride_stop_$index"),
                )
            }
        }
    }
}

/** When the train arrives and leaves a station, or that it starts or ends there. */
@Composable
private fun stopTimes(stop: TimetableStop): String = when {
    stop.arrives == null -> stringResource(Res.string.ride_stop_first, stop.departs.orEmpty())
    stop.departs == null -> stringResource(Res.string.ride_stop_last, stop.arrives)
    else -> stringResource(Res.string.ride_stop_times, stop.arrives, stop.departs)
}

/** The ride from the [from]th call of [timetable] to the [to]th, its stations found. */
internal suspend fun pick(timetable: Timetable, from: Int, to: Int, places: Map<String, Place>): TimetablePick {
    val zone = ZoneId.systemDefault()
    val leaving = timetable.stops[from]
    val arriving = timetable.stops[to]
    val between = timetable.stops.subList(from + 1, to).map { TrainStops.station(it.name, places.values) }
    return TimetablePick(
        from = stationChoice(leaving.name, places),
        to = stationChoice(arriving.name, places),
        departs = leaving.departsOn(timetable.start, zone)!!,
        arrives = arriving.arrivesOn(timetable.start, zone)!!,
        via = if (between.all { it != null }) between.filterNotNull() else emptyList(),
    )
}

/** The station called [name] as a place: a known one, else a new one where OpenStreetMap has it; null if neither. */
private suspend fun stationChoice(name: String, places: Map<String, Place>): PlaceChoice? {
    TrainStops.knownStation(name, places)?.let { return PlaceChoice.Known(it) }
    val found = TrainStops.station(name, emptyList()) ?: return null
    return PlaceChoice.New("${name}站", Fix(found.latitude, found.longitude), PlaceKind.STATION)
}
