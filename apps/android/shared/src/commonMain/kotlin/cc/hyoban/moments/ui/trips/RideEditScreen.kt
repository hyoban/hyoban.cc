package cc.hyoban.moments.ui.trips

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.local.Ulid
import cc.hyoban.moments.data.local.fix
import cc.hyoban.moments.data.local.newPlaceId
import cc.hyoban.moments.data.local.parseStamp
import cc.hyoban.moments.data.local.recordTime
import cc.hyoban.moments.data.local.stamp
import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.PlaceKind
import cc.hyoban.moments.data.transit.RideDeletion
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.ride
import cc.hyoban.moments.data.transit.withRide
import cc.hyoban.moments.data.trips.Way
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.fillTrainStops
import cc.hyoban.moments.plugins.RowField
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.components.fullWindowDialogProperties
import cc.hyoban.moments.ui.compose.PlaceChoice
import cc.hyoban.moments.ui.compose.PlacePicker
import cc.hyoban.moments.ui.compose.keptEntry
import cc.hyoban.moments.ui.compose.toPlace
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.AssistChip
import cc.hyoban.moments.ui.design.Button
import cc.hyoban.moments.ui.design.DateTimeDialog
import cc.hyoban.moments.ui.design.FilterChip
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.ListItemShapes
import cc.hyoban.moments.ui.design.SegmentedListItem
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import kotlinx.serialization.json.JsonObject
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.settings.PageCaption
import cc.hyoban.moments.ui.settings.PageRows
import cc.hyoban.moments.ui.settings.SwitchRow
import cc.hyoban.moments.ui.things.PageColumn
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// 出行's editor for one ride: how it went, where and when it left and arrived, and its number,
// operator and distance. A new ride is two check-ins, where it left and where it arrived (reached
// by the ride); a ride listed is the two records it runs between. Each end has its record's own
// time (the check-in's or the Moment's) and, apart from it, the ride's scheduled time, which may be
// left out. Either set follows the other while that one isn't set by hand and was empty or the same
// (a new record's time always, until set); an empty scheduled time can be filled from the record's
// own by its button. 私有 keeps both
// check-ins off the site (a Moment end keeps its own setting). Kept as unpublished changes.

/** The ways a ride is offered as, the one it is first. */
private val RIDE_WAYS = listOf(Way.PLANE, Way.TRAIN, Way.METRO, Way.BUS, Way.FERRY)

/**
 * One end of the ride as the form holds it: the record it was, if any, whether that is a check-in,
 * where, the record's time, the ride's scheduled time there, and which of the two were set by hand.
 */
internal data class RideEnd(
    val record: MomentRecord?,
    val stop: Boolean,
    val place: PlaceChoice,
    val at: OffsetDateTime,
    val planned: OffsetDateTime?,
    val atSet: Boolean = false,
    val plannedSet: Boolean = false,
) {
    /** With its own time set to [time], the scheduled time following while not set by hand and empty or the same. */
    fun withAt(time: OffsetDateTime) = copy(at = time, atSet = true, planned = if (!plannedSet && (planned == null || planned == at)) time else planned)

    /** With the scheduled time set to [time], or left out, its own following while not set by hand and new or the same. */
    fun withPlanned(time: OffsetDateTime?) =
        copy(planned = time, plannedSet = true, at = if (time != null && !atSet && (record == null || at == planned)) time else at)
}

/** A ride written or changed: [from] and [to] the uids of the records it runs between, none for a new one. */
@Composable
fun RideEditScreen(container: AppContainer, from: String?, to: String?, onBack: () -> Unit) {
    val places by container.repository.places.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val opened = remember(from, to) {
        val record = { uid: String? -> uid?.let { container.repository.moment(it) ?: Plugins.stopAsMoment(container, it) } }
        val stop = { uid: String? -> uid == null || container.repository.moment(uid) == null }
        val left = record(from)
        val reached = record(to)
        val ride = reached?.ride
        val start = OffsetDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val end = { record: MomentRecord?, uid: String?, planned: String?, otherwise: OffsetDateTime ->
            RideEnd(
                record,
                stop(uid),
                record?.places?.firstOrNull()?.let { PlaceChoice.Known(it) } ?: PlaceChoice.None,
                record?.occurredAt?.let(::parseStamp) ?: otherwise,
                planned?.let(::parseStamp),
            )
        }
        end(left, from, ride?.departs, start) to end(reached, to, ride?.arrives, start.plusHours(1))
    }
    val original = opened.second.record
    val ride = original?.ride
    var way by remember { mutableStateOf(Way.of(original?.reachedBy)?.takeUnless { it == Way.DRIVE } ?: Way.PLANE) }
    var leave by remember { mutableStateOf(opened.first) }
    var come by remember { mutableStateOf(opened.second) }
    var number by remember { mutableStateOf(ride?.number.orEmpty()) }
    var operator by remember { mutableStateOf(ride?.operator.orEmpty()) }
    var distance by remember { mutableStateOf(ride?.distanceKm?.toString().orEmpty()) }
    // The stations it called at: the ride's own, or those its timetable gave; another number has none of them.
    var via by remember { mutableStateOf(ride?.via.orEmpty()) }
    var timetable by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    // Private as the record it reached is, as 出行 marks it; a new one starts public, as check-ins do.
    var private by remember { mutableStateOf(original?.hidden == true) }
    var picking by remember { mutableStateOf<String?>(null) }
    var timing by remember { mutableStateOf<String?>(null) }
    val scheduled = leave.planned != null && come.planned != null
    val valid = leave.place != PlaceChoice.None && come.place != PlaceChoice.None && come.at.isAfter(leave.at) &&
        (!scheduled || come.planned!!.isAfter(leave.planned))

    SubPage(
        stringResource(if (to == null) Res.string.ride_new else Res.string.ride_edit),
        onBack,
        Modifier.background(AppColors.page),
        close = true,
    ) {
        PageColumn {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = Space.xs),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                (RIDE_WAYS + listOfNotNull(way.takeUnless { it in RIDE_WAYS })).forEach { each ->
                    FilterChip(
                        way == each,
                        { way = each },
                        label = { Text(wayName(each)) },
                        Modifier.testTag("ride_way_${each.value}"),
                        leadingIcon = { Icon(wayIcon(each), null, Modifier.size(18.dp)) },
                    )
                }
            }
            // A train's number comes first, as its timetable fills in the rest.
            val train = way == Way.TRAIN
            val rideRows: @Composable () -> Unit = {
                PageCaption(stringResource(Res.string.ride_number))
                PageRows { _ ->
                    // With no number yet, the trains between its ends are searched; with one, its timetable is read.
                    val lookUp = when {
                        !train -> null
                        number.isBlank() -> stringResource(Res.string.ride_search) to { searching = true }
                        else -> stringResource(Res.string.ride_timetable) to { timetable = true }
                    }
                    FieldRow(AppIcons.Train, number, { typed -> number = typed; via = if (typed.trim() == ride?.number) ride.via else emptyList() }, Res.string.ride_number, "ride_number", trailing = lookUp)
                    if (train && via.isNotEmpty()) {
                        ListItem(
                            leadingContent = { Icon(AppIcons.Route, contentDescription = null) },
                            headlineContent = { Text(via.joinToString("、") { it.name }) },
                            supportingContent = { Text(stringResource(Res.string.ride_via)) },
                            modifier = Modifier.testTag("ride_via"),
                        )
                    }
                    FieldRow(AppIcons.Tag, operator, { operator = it }, Res.string.ride_operator, "ride_operator")
                    FieldRow(AppIcons.Route, distance, { typed -> distance = typed.filter { it.isDigit() }.take(5) }, Res.string.ride_distance, "ride_distance", KeyboardType.Number)
                }
            }
            if (train) rideRows()
            PageCaption(stringResource(Res.string.ride_from))
            PageRows { shapes ->
                PlaceRow(leave.place, places, shapes, "ride_from_place") { picking = "from" }
                TimeRow(leave.at, recordLabel(leave), null, shapes, "ride_from_time") { timing = "from" }
                TimeRow(leave.planned, stringResource(Res.string.ride_planned_departs), null, shapes, "ride_from_planned", fill(leave) { leave = leave.withPlanned(leave.at) }) { timing = "fromPlan" }
            }
            PageCaption(stringResource(Res.string.ride_to))
            PageRows { shapes ->
                PlaceRow(come.place, places, shapes, "ride_to_place") { picking = "to" }
                TimeRow(come.at, recordLabel(come), null, shapes, "ride_to_time") { timing = "to" }
                val later = if (scheduled) ChronoUnit.DAYS.between(leave.planned!!.toLocalDate(), come.planned!!.toLocalDate()).toInt() else null
                TimeRow(come.planned, stringResource(Res.string.ride_planned_arrives), later, shapes, "ride_to_planned", fill(come) { come = come.withPlanned(come.at) }) { timing = "toPlan" }
            }
            if (!train) rideRows()
            PageRows(Modifier.padding(top = Space.l)) { shapes ->
                SwitchRow(private, AppIcons.Lock, stringResource(Res.string.visibility_private), "ride_private", shapes) { private = !private }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.xl), verticalAlignment = Alignment.CenterVertically) {
                // A ride kept goes with the check-ins nothing else needs; a Moment end only loses the ride.
                if (to != null) {
                    TextButton(
                        onClick = {
                            val ends = listOfNotNull(leave.takeIf { from != null }?.let { from!! to it }, to to come).toMap()
                            val deletion = RideDeletion.of(from, to, container.rides.value) { uid ->
                                val end = ends[uid]
                                end != null && end.stop && end.record?.let(::holdsNothing) == true
                            }
                            container.deleteTogether(deletion.delete, Res.string.message_ride_deleted) {
                                deletion.strip?.let { uid ->
                                    val record = Plugins.stopAsMoment(container, uid) ?: container.repository.moment(uid) ?: return@let
                                    container.saveEntry(keptEntry(record.copy(reachedBy = null, updatedAt = recordTime()).withRide(null), null, placeChanged = false), null)
                                }
                            }
                            onBack()
                        },
                        modifier = Modifier.testTag("ride_delete"),
                    ) { Text(stringResource(Res.string.action_delete), color = tokens.danger) }
                }
                Box(Modifier.weight(1f))
                Button(
                    enabled = valid,
                    onClick = {
                        val transit = Transit(
                            number = number.trim().ifEmpty { null },
                            operator = operator.trim().ifEmpty { null },
                            departs = leave.planned?.let(::stamp),
                            arrives = come.planned?.let(::stamp),
                            distanceKm = distance.toIntOrNull(),
                            via = if (way == Way.TRAIN) via else emptyList(),
                        ).takeUnless { it.isEmpty }
                        val ends = leave to come
                        // Closed once both are kept: closing first would take this scope, and the keeping, with it.
                        scope.launch {
                            try {
                                keepEnd(container, ends.first, places, private, way = null, ride = null)
                                keepEnd(container, ends.second, places, private, way, transit)
                            } finally { onBack() }
                        }
                    },
                    modifier = Modifier.testTag("ride_save"),
                ) { Text(stringResource(Res.string.action_save)) }
            }
        }
    }

    val apply = { pick: TimetablePick ->
        leave = leave.withPlanned(pick.departs).let { end -> pick.from?.let { end.copy(place = it) } ?: end }
        come = come.withPlanned(pick.arrives).let { end -> pick.to?.let { end.copy(place = it) } ?: end }
        via = pick.via
    }
    if (timetable) {
        TimetableSheet(number, (leave.planned ?: leave.at).toLocalDate(), places, onDismiss = { timetable = false }) { pick ->
            apply(pick)
            timetable = false
        }
    }
    if (searching) {
        TrainSearchSheet(stationName(leave.place, places), stationName(come.place, places), (leave.planned ?: leave.at).toLocalDate(), places, onDismiss = { searching = false }) { found, pick ->
            number = found
            apply(pick)
            searching = false
        }
    }
    picking?.let { which ->
        val end = if (which == "from") leave else come
        val fix = (end.place as? PlaceChoice.Known)?.let { places[it.id]?.fix() } ?: (end.place as? PlaceChoice.New)?.fix
        Dialog({ picking = null }, fullWindowDialogProperties()) {
            PlacePicker(current = end.place, fix = fix, places = places, search = container.placeSearch, onDismiss = { picking = null }) { chosen ->
                if (which == "from") leave = leave.copy(place = chosen) else come = come.copy(place = chosen)
                picking = null
            }
        }
    }
    timing?.let { which ->
        val leaving = which.startsWith("from")
        val plan = which.endsWith("Plan")
        val end = if (leaving) leave else come
        val time = (if (plan) end.planned else end.at) ?: end.at
        // A scheduled time may be left out; the record's time may not.
        val clear = if (plan && end.planned != null) {
            stringResource(Res.string.ride_unset) to {
                val cleared = end.withPlanned(null)
                if (leaving) leave = cleared else come = cleared
                timing = null
            }
        } else null
        DateTimeDialog(time.toLocalDate(), time.hour, time.minute, onDismiss = { timing = null }, reset = clear) { day, hour, minute ->
            val picked = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toOffsetDateTime()
            val changed = if (plan) end.withPlanned(picked) else end.withAt(picked)
            if (leaving) {
                leave = changed
                // A new arrival not yet set moves to the day it now leaves, at its own hour.
                if (come.record == null && !come.atSet && !come.plannedSet) {
                    val day = (changed.planned ?: changed.at).toLocalDate()
                    come = come.copy(at = come.at.with(day), planned = come.planned?.with(day))
                }
            } else come = changed
            timing = null
        }
    }
}

/** Whether a check-in holds nothing beside its place and time: no words, photos or bill. */
private fun holdsNothing(record: MomentRecord): Boolean =
    record.text.isBlank() && record.media.isEmpty() && (record.extra[Entries.OTHER_PARTS] as? JsonObject)?.containsKey("bill") != true

/** The name of an end's place where it is a station, for 12306 to know it by. */
private fun stationName(choice: PlaceChoice, places: Map<String, Place>): String? = when (choice) {
    is PlaceChoice.Known -> places[choice.id]?.takeIf { it.kind == "station" }?.name
    is PlaceChoice.New -> choice.name.takeIf { choice.kind == PlaceKind.STATION }
    PlaceChoice.None -> null
}

/** What an end's own time is the time of: its check-in's, or its Moment's. */
@Composable
private fun recordLabel(end: RideEnd) = stringResource(if (end.stop) Res.string.ride_checkin_time else Res.string.ride_moment_time)

/**
 * Keeps one end of a ride: its record at its place and its own time, a check-in [private] or not,
 * the arrival reached [way] by [ride]. Left as it was when nothing about it changed. Gives the id
 * of its place, a new one's as kept, none without a place.
 */
internal suspend fun keepEnd(container: AppContainer, end: RideEnd, places: Map<String, Place>, private: Boolean, way: Way?, ride: Transit?): String? {
    val now = recordTime()
    val newPlace = (end.place as? PlaceChoice.New)?.let { newPlaceId() to it.toPlace(now) }
    val placeId = when (val choice = end.place) {
        is PlaceChoice.Known -> choice.id
        is PlaceChoice.New -> newPlace!!.first
        PlaceChoice.None -> return null
    }
    val venue = (end.place as? PlaceChoice.Known)?.let { places[it.id]?.name } ?: newPlace?.second?.name
    val was = end.record
    val base = was ?: MomentRecord(uid = Ulid.next(), occurredAt = stamp(end.at), text = "", createdAt = now, updatedAt = now)
    // A time not changed keeps its stamp as it was written.
    val at = if (was != null && parseStamp(was.occurredAt) == end.at) was.occurredAt else stamp(end.at)
    var moment = base.copy(
        occurredAt = at,
        places = listOf(placeId) + base.places.drop(1),
        hidden = if (end.stop) private else base.hidden,
    )
    if (way != null) moment = moment.copy(reachedBy = way.value).withRide(ride)
    if (was == null || moment != was) {
        container.saveEntry(keptEntry(moment.copy(updatedAt = now), venue, placeChanged = was == null || was.places.firstOrNull() != placeId), newPlace)
    }
    if (way != null) fillTrainStops(container, moment.uid)
    return placeId
}

/** Where an end is, tapped to choose it on the map. */
@Composable
internal fun PlaceRow(place: PlaceChoice, places: Map<String, Place>, shapes: ListItemShapes, tag: String, onClick: () -> Unit) {
    val name = when (place) {
        is PlaceChoice.Known -> places[place.id]?.name
        is PlaceChoice.New -> place.name.ifBlank { null }
        PlaceChoice.None -> null
    }
    SegmentedListItem(onClick, shapes, Modifier.testTag(tag), leadingContent = { Icon(AppIcons.Pin, null) }) {
        Text(name ?: stringResource(Res.string.ride_place_pick), color = if (name == null) tokens.tx3 else tokens.tx)
    }
}

/** The button that fills an end's empty scheduled time from its record's own: its words and what it does. */
@Composable
private fun fill(end: RideEnd, onFill: () -> Unit): Pair<String, () -> Unit>? =
    if (end.planned != null) null
    else stringResource(if (end.stop) Res.string.ride_fill_checkin else Res.string.ride_fill_moment) to onFill

/**
 * A time of an end, under what it is the time of, and for the scheduled arrival how many days after
 * leaving (+1), with [fill]'s button when given; none shows as 不填.
 */
@Composable
private fun TimeRow(time: OffsetDateTime?, label: String, later: Int?, shapes: ListItemShapes, tag: String, fill: Pair<String, () -> Unit>? = null, onClick: () -> Unit) {
    val days = later?.takeIf { it > 0 }
    SegmentedListItem(
        onClick,
        shapes,
        Modifier.testTag(tag),
        leadingContent = { Icon(AppIcons.Clock, null) },
        trailingContent = if (days == null && fill == null) null else { {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                days?.let { Text(pluralStringResource(Res.plurals.ride_days_later, it, it), style = AppTheme.typography.caption) }
                fill?.let { (words, onFill) -> AssistChip(onFill, label = { Text(words) }, modifier = Modifier.testTag("${tag}_fill")) }
            }
        } },
        supportingContent = { Text(label) },
    ) {
        if (time == null) Text(stringResource(Res.string.ride_unset), color = tokens.tx3)
        else Text(formatDay(time.toLocalDate().toString()) + " " + Transit.clockOf(stamp(time)))
    }
}

@Composable
private fun FieldRow(
    icon: ImageVector,
    value: String,
    onValue: (String) -> Unit,
    hint: StringResource,
    tag: String,
    keyboard: KeyboardType = KeyboardType.Text,
    trailing: Pair<String, () -> Unit>? = null,
) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = trailing?.let { (words, onTap) -> { AssistChip(onTap, label = { Text(words) }, modifier = Modifier.testTag("${tag}_action")) } },
        headlineContent = {
            RowField(value, onValue, stringResource(hint), AppTheme.typography.body, KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next), Modifier.fillMaxWidth().testTag(tag))
        },
    )
}
