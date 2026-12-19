package cc.hyoban.moments.plugins

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.entryPart
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.transit.TrainStops
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.ViaStation
import cc.hyoban.moments.data.transit.ride
import cc.hyoban.moments.data.transit.withRide
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.RideEdit
import cc.hyoban.moments.ui.RideImport
import cc.hyoban.moments.ui.Rides
import cc.hyoban.moments.ui.compose.AddChip
import cc.hyoban.moments.ui.compose.ComposerPart
import cc.hyoban.moments.ui.compose.ComposerScope
import cc.hyoban.moments.ui.compose.PartDraft
import cc.hyoban.moments.ui.compose.keptEntry
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AssistChip
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.publish.EntryDiff
import cc.hyoban.moments.ui.publish.PartDiff
import cc.hyoban.moments.ui.publish.entryDiffsOf
import cc.hyoban.moments.ui.publish.reachedByIcon
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import cc.hyoban.moments.ui.settings.PageCaption
import cc.hyoban.moments.ui.settings.PageRows
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.OffsetDateTime
import kotlinx.coroutines.launch

/** 出行: the ride a record was reached by from the one before it, its number, operator, times and distance. */
object TransitPlugin : Plugin {
    override val module = Module.TRANSIT

    override fun Contributions.contribute() {
        add(Points.modules, ModuleCard(Module.TRANSIT, Res.string.module_transit, AppIcons.Train))
        add(Points.pages, object : PageSet {
            override fun owns(route: Any) = route is Rides || route is RideEdit || route is RideImport
        })
        add(Points.partDiffs, TransitDiff)
        add(Points.composerParts, TransitComposer)
        add(Points.wayDetails, object : WayDetails {
            @Composable override fun details(parts: JsonObject): WayDetail? {
                if (!LocalSettings.current.isOn(Module.TRANSIT)) return null
                val ride = Transit.of(parts["transit"] as? JsonObject) ?: return null
                return WayDetail(
                    title = ride.number,
                    note = listOfNotNull(ride.operator, rideTimes(ride)).joinToString(" ").ifEmpty { null },
                    end = ride.distanceKm?.let { stringResource(Res.string.transit_distance, "%,d".format(it)) },
                )
            }
        })
    }
}

/** When it was due to leave and arrive: `08:00–10:30`, or either alone. */
private fun rideTimes(ride: Transit): String? {
    val departs = Transit.clockOf(ride.departs).ifEmpty { null }
    val arrives = Transit.clockOf(ride.arrives).ifEmpty { null }
    val later = ride.daysLater?.takeIf { it > 0 }?.let { "+$it" }.orEmpty()
    return when {
        departs != null && arrives != null -> "$departs–$arrives$later"
        else -> departs ?: arrives
    }
}

private fun rideOf(moment: MomentRecord): Transit? = moment.ride

/**
 * Fills in, once kept, the stations the train ride reaching [uid] called at on the way, from its
 * timetable ([TrainStops]), as a change of its own to publish; nothing when 出行 is off, the
 * ride isn't a train's with its number and both times, it has stations, or no timetable matches
 * it. The record is read again when they are found and left alone if its ride changed meanwhile.
 */
internal fun fillTrainStops(container: AppContainer, uid: String) {
    if (!container.settings.isOn(Module.TRANSIT)) return
    val record = { Plugins.stopAsMoment(container, uid) ?: container.repository.moment(uid) }
    val first = record() ?: return
    val ride = first.ride
    if (!TrainStops.wanted(first.reachedBy, ride)) return
    container.scope.launch {
        try {
            val via = TrainStops.of(ride!!, container.repository.places.value.values)?.takeIf { it.isNotEmpty() } ?: return@launch
            val now = record() ?: return@launch
            if (now.reachedBy != "train" || now.ride != ride) return@launch
            container.saveEntry(keptEntry(now.withRide(ride.copy(via = via)), null, placeChanged = false), null)
        } catch (error: Exception) {
            error.rethrowIfCancellation()
        }
    }
}

/**
 * What changed of the ride a record was reached by, field by field, each drawn as the way it was
 * reached by now: its number, who runs it, when it was due, how far, where it called on the way.
 */
internal object TransitDiff : PartDiff {
    override val part = "transit"

    @Composable
    override fun entryDiffs(before: JsonObject, after: JsonObject, places: Map<String, Place>): List<EntryDiff> =
        diffs(Transit.of(before.entryPart("transit")), Transit.of(after.entryPart("transit")), (after["reachedBy"] as? JsonPrimitive)?.contentOrNull)

    @Composable
    override fun momentDiffs(before: MomentRecord, after: MomentRecord): List<EntryDiff> = diffs(rideOf(before), rideOf(after), after.reachedBy)

    @Composable
    override fun addedEntryDiffs(after: JsonObject): List<EntryDiff> =
        diffs(null, Transit.of(after.entryPart("transit")), (after["reachedBy"] as? JsonPrimitive)?.contentOrNull)

    @Composable
    override fun addedMomentDiffs(after: MomentRecord): List<EntryDiff> = diffs(null, rideOf(after), after.reachedBy)

    @Composable
    private fun diffs(was: Transit?, now: Transit?, by: String?): List<EntryDiff> {
        val way = reachedByIcon(by)
        val distance = @Composable { ride: Transit? -> ride?.distanceKm?.let { stringResource(Res.string.transit_distance, "%,d".format(it)) } }
        val wasDistance = distance(was)
        val nowDistance = distance(now)
        return entryDiffsOf {
            add(Res.string.ride_number, was?.number, now?.number, way)
            add(Res.string.ride_operator, was?.operator, now?.operator, way)
            add(Res.string.ride_times, was?.let(::rideTimes), now?.let(::rideTimes), AppIcons.Clock)
            add(Res.string.ride_distance_change, wasDistance, nowDistance, AppIcons.Route)
            add(Res.string.ride_via, was?.via?.stationNames(), now?.via?.stationNames(), AppIcons.Route)
        }
    }
}

/**
 * The ride in the record's editor, from 加一项 while 出行 is on: its number, operator, the times it
 * was due to leave and arrive (on the record's day, leaving that day or as many days before as
 * chosen), and its distance; kept beside its `reachedBy`.
 */
internal object TransitComposer : ComposerPart {
    override val key = "transit"

    @Composable override fun draft(scope: ComposerScope): PartDraft {
        val original = scope.original?.let(::rideOf)
        var number by rememberSaveable { mutableStateOf(original?.number.orEmpty()) }
        var operator by rememberSaveable { mutableStateOf(original?.operator.orEmpty()) }
        var departs by rememberSaveable { mutableStateOf(Transit.clockOf(original?.departs)) }
        var arrives by rememberSaveable { mutableStateOf(Transit.clockOf(original?.arrives)) }
        var days by rememberSaveable { mutableStateOf(original?.daysLater ?: 0) }
        var distance by rememberSaveable { mutableStateOf(original?.distanceKm?.toString().orEmpty()) }
        var added by rememberSaveable { mutableStateOf(original != null) }
        val on = LocalSettings.current.isOn(Module.TRANSIT)
        val ride = if (!added) null else rideFrom(scope.time, number, operator, departs, arrives, days, distance, original)
        return object : PartDraft {
            override val offered = on && scope.withMoment
            override val changed = ride != original
            override val written = ride != null && scope.original == null

            @Composable override fun Chips() {
                if (!offered) return
                AddChip(added, AppIcons.Train, stringResource(Res.string.ride_number), "add_transit") {
                    added = !added
                    if (!added) {
                        number = ""; operator = ""; departs = ""; arrives = ""; distance = ""; days = 0
                    }
                }
            }

            @Composable override fun Fields(keypad: Boolean) {
                if (!scope.withMoment || !added || !on) return
                PageCaption(stringResource(Res.string.module_transit))
                PageRows { _ ->
                    RideRow(AppIcons.Train, number, { number = it }, Res.string.ride_number, "transit_number")
                    RideRow(AppIcons.Tag, operator, { operator = it }, Res.string.ride_operator, "transit_operator")
                    RideRow(AppIcons.Clock, departs, { departs = clockTyped(it) }, Res.string.ride_departs, "transit_departs", KeyboardType.Number)
                    // Arriving the day it left or days later, as the times can't tell; days the times
                    // need on their own (leaving after the arrival's time) are shown as chosen.
                    val shown = ride?.daysLater ?: days
                    RideRow(AppIcons.Clock, arrives, { arrives = clockTyped(it) }, Res.string.ride_arrives, "transit_arrives", KeyboardType.Number) {
                        if (ride?.daysLater != null) DaysLater(shown) { days = if (shown >= 2) 0 else shown + 1 }
                    }
                    RideRow(AppIcons.Route, distance, { typed -> distance = typed.filter { it.isDigit() }.take(5) }, Res.string.ride_distance, "transit_distance", KeyboardType.Number)
                }
            }

            override fun into(moment: MomentRecord): MomentRecord = moment.withRide(ride)

            override suspend fun saved(moment: MomentRecord?) {
                if (moment != null && added) fillTrainStops(scope.container, moment.uid)
            }
        }
    }
}

/** The ride as typed, arriving on the record's day and leaving [days] before; null when nothing is typed. */
private fun rideFrom(at: OffsetDateTime, number: String, operator: String, departs: String, arrives: String, days: Int, distance: String, original: Transit?): Transit? {
    val (leaves, comes) = Transit.times(at, departs, arrives, days)
    // A time not changed keeps its stamp, as the record's own time may have moved since.
    val keep = { typed: String, stamp: String?, worked: String? -> if (stamp != null && typed == Transit.clockOf(stamp)) stamp else worked }
    val sameDays = original?.daysLater == null || original.daysLater == days
    return Transit(
        number = number.trim().ifEmpty { null },
        operator = operator.trim().ifEmpty { null },
        departs = if (sameDays) keep(departs, original?.departs, leaves) else leaves,
        arrives = keep(arrives, original?.arrives, comes),
        distanceKm = distance.toIntOrNull(),
    ).takeUnless { it.isEmpty }
}

/** A time as it is typed, digits and one colon, `0830` read as `08:30`. */
private fun clockTyped(typed: String): String {
    val kept = typed.filter { it.isDigit() || it == ':' }.take(5)
    return if (':' !in kept && kept.length == 4) "${kept.take(2)}:${kept.drop(2)}" else kept
}

/** Which day the ride arrived, after the day it left: 当天, +1 or +2, the next on each tap. */
@Composable
private fun DaysLater(days: Int, onNext: () -> Unit) {
    val said = if (days == 0) stringResource(Res.string.ride_same_day) else pluralStringResource(Res.plurals.ride_days_later, days, days)
    AssistChip(
        onNext,
        label = { Text(if (days == 0) stringResource(Res.string.ride_same_day) else "+$days") },
        modifier = Modifier.testTag("transit_days").semantics { stateDescription = said },
    )
}

@Composable
private fun RideRow(
    icon: ImageVector,
    value: String,
    onValue: (String) -> Unit,
    hint: StringResource,
    tag: String,
    keyboard: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = trailing,
        headlineContent = {
            RowField(
                value,
                onValue,
                stringResource(hint),
                AppTheme.typography.body,
                KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next),
                Modifier.fillMaxWidth().testTag(tag),
            )
        },
    )
}

/** The stations a ride called at, by name in order, or null for none. */
private fun List<ViaStation>.stationNames(): String? = takeIf { it.isNotEmpty() }?.joinToString("、") { it.name }
