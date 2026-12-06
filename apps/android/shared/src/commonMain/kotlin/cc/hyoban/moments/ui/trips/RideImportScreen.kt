package cc.hyoban.moments.ui.trips

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.design.Checkbox
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import cc.hyoban.moments.ui.components.PressableCard
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.core.logWarning
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.ai.ReadRide
import cc.hyoban.moments.data.ai.RideReader
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.local.PhotoRef
import cc.hyoban.moments.data.local.PlaceSource
import cc.hyoban.moments.data.local.fix
import cc.hyoban.moments.data.local.modelImages
import cc.hyoban.moments.data.local.stamp
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.PlaceKind
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.RecordedRide
import cc.hyoban.moments.data.transit.knownPlaceNamed
import cc.hyoban.moments.data.transit.recordedRide
import cc.hyoban.moments.data.transit.rideTimes
import cc.hyoban.moments.data.transit.servesRide
import cc.hyoban.moments.data.trips.Way
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LocalDevice
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.components.fullWindowDialogProperties
import cc.hyoban.moments.ui.compose.PlaceChoice
import cc.hyoban.moments.ui.compose.PlacePicker
import cc.hyoban.moments.ui.compose.bySource
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Button
import cc.hyoban.moments.ui.design.DateTimeDialog
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.SegmentedListItem
import cc.hyoban.moments.ui.design.Spinner
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import cc.hyoban.moments.ui.format.failureReason
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.settings.PageCaption
import cc.hyoban.moments.ui.settings.PageRows
import cc.hyoban.moments.ui.settings.SwitchRow
import cc.hyoban.moments.ui.things.PageColumn
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

// 出行's 从截图识别: screenshots of a travel app's past flights and trains, picked by the owner, read
// by the owner's model (识图模型, else 和 AI 规划's), each ride then checked here: chosen or not (one
// already recorded, by its times or its number and day, starts not, the number it was recorded
// under shown where it differs), when it left and arrived, and where, each end matched to a known
// place by its name (a station's with or without 站, an airport's with or without its terminal) or
// else to what the map search finds for it. Saved, each is two check-ins as 新出行 keeps them, an
// end at a place new to the app made once for every ride that shares it.

private const val TAG = "RideImport"

/** How many screenshots are read at once. */
private const val MAX_SCREENSHOTS = 9

/** Where a station or airport is looked for when nothing else says: the middle of China, as the travel app's are. */
private val SEARCH_NEAR = Fix(32.0, 112.0)

/** A ride as it is checked: what was read, its times and ends as they now are, chosen or not, and the ride already recorded that it is. */
private data class RideDraft(
    val read: ReadRide,
    val leaves: OffsetDateTime?,
    val arrives: OffsetDateTime?,
    val from: PlaceChoice,
    val to: PlaceChoice,
    val recorded: RecordedRide?,
    val chosen: Boolean,
) {
    /** The day it left, as now set, else as read. */
    val day: LocalDate? get() = leaves?.toLocalDate() ?: read.date

    /** How many days after it left it arrives, by the days of the times now set. */
    val daysLater: Int? get() = if (leaves == null || arrives == null) null
    else java.time.temporal.ChronoUnit.DAYS.between(leaves.toLocalDate(), arrives.toLocalDate()).toInt()

    val complete: Boolean get() =
        leaves != null && arrives != null && arrives.isAfter(leaves) && from != PlaceChoice.None && to != PlaceChoice.None
}

private sealed interface Stage {
    data object Picking : Stage
    data object Reading : Stage
    data class Failed(val reason: String) : Stage
    data object Read : Stage
    data object Saving : Stage
}

/** The page's work, on the container's scope so an answer or a save started finishes. */
private class RideImport(private val container: AppContainer) {
    var stage by mutableStateOf<Stage>(Stage.Picking)
    var drafts by mutableStateOf(emptyList<RideDraft>())
    /** The model last asked, named when it reads no rides. */
    var model by mutableStateOf("")
    /** How many rides the answer coming in has begun. */
    var readSoFar by mutableStateOf(0)
    private var picked = emptyList<PhotoRef>()

    fun read(refs: List<PhotoRef>) {
        if (refs.isEmpty()) return
        picked = refs
        stage = Stage.Reading
        container.scope.launch {
            try {
                val settings = container.settings
                // A long screenshot goes in overlapping pieces, each legible.
                val images = refs.flatMap { modelImages(it) }
                // Never asked without a picture: the model would only answer that it saw no rides.
                if (images.isEmpty()) {
                    logWarning(TAG, "None of ${refs.size} screenshots could be read")
                    stage = Stage.Failed(textOf(Res.string.ride_import_unreadable))
                    return@launch
                }
                model = settings.visionModel.value.ifBlank { settings.aiModel.value }
                val reader = RideReader(settings.aiUrl.value, settings.aiKey.value, model)
                readSoFar = 0
                val started = System.nanoTime()
                val read = reader.read(images) { readSoFar = it }
                val seconds = (System.nanoTime() - started) / 1_000_000_000
                // What was sent and how much came back, never what the screenshots or rides say.
                logWarning(TAG, "Sent ${refs.size} screenshots as ${images.size} pieces (${images.sumOf { it.bytes.size } / 1024} KiB) to $model; read ${read.size} rides in ${seconds}s")
                drafts = draftsOf(read)
                stage = Stage.Read
            } catch (error: Exception) {
                error.rethrowIfCancellation()
                logWarning(TAG, "Couldn't read the screenshots", error)
                stage = Stage.Failed(failureReason(error))
            }
        }
    }

    fun retry() = read(picked)

    /** Each ride with its times on the device's clock and its ends matched, each name looked up once. */
    private suspend fun draftsOf(read: List<ReadRide>): List<RideDraft> {
        val zone = ZoneId.systemDefault()
        val places = container.repository.places.value
        val sources = bySource(places)
        val rides = container.rides.value
        val found = mutableMapOf<Triple<String, String?, Way>, PlaceChoice>()
        suspend fun placeOf(name: String, terminal: String?, way: Way) = found.getOrPut(Triple(name, terminal, way)) { matched(name, terminal, way, places, sources) }
        return read.map { ride ->
            val (leaves, arrives) = rideTimes(ride, zone)
            val recorded = recordedRide(ride.number, leaves, arrives, rides)
            val draft = RideDraft(ride, leaves, arrives, placeOf(ride.from, ride.fromTerminal, ride.way), placeOf(ride.to, ride.toTerminal, ride.way), recorded, chosen = false)
            draft.copy(chosen = recorded == null && draft.complete)
        }
    }

    /** A known place of [name], else the search's best station (or airport, for a flight) of that name as a new one; none when the search finds no such place. */
    private suspend fun matched(name: String, terminal: String?, way: Way, places: Map<String, Place>, sources: Map<PlaceSource, String>): PlaceChoice {
        knownPlaceNamed(name, places, terminal)?.let { return PlaceChoice.Known(it) }
        val results = runCatching { container.placeSearch.search(name, SEARCH_NEAR) }
            .onFailure { it.rethrowIfCancellation() }.getOrNull().orEmpty()
        // Only a station for a train and an airport for a flight: a shop or a metro stop of the same name is left for the owner to choose.
        val fitting = results.filter { servesRide(it, way) }
        val best = fitting.firstOrNull { it.name == name } ?: fitting.firstOrNull() ?: return PlaceChoice.None
        best.source?.let(sources::get)?.let { return PlaceChoice.Known(it) }
        val kind = if (way == Way.PLANE) PlaceKind.AIRPORT else PlaceKind.STATION
        return PlaceChoice.New(best.name, best.fix, kind, best.source)
    }

    /** Keeps the chosen rides, earliest first, then [done]: a new place made once, kept for every end at it. */
    fun save(private: Boolean, done: () -> Unit) {
        val chosen = drafts.filter { it.chosen && it.complete }.sortedBy { it.leaves }
        stage = Stage.Saving
        container.scope.launch {
            try {
                val places = container.repository.places.value
                val made = mutableMapOf<PlaceChoice, String>()
                suspend fun keep(choice: PlaceChoice, at: OffsetDateTime, way: Way?, ride: Transit?) {
                    val place = made[choice]?.let { PlaceChoice.Known(it) } ?: choice
                    val id = keepEnd(container, RideEnd(null, stop = true, place = place, at = at, planned = at), places, private, way, ride)
                    if (choice is PlaceChoice.New && id != null) made[choice] = id
                }
                chosen.forEach { draft ->
                    val transit = Transit(
                        number = draft.read.number,
                        operator = draft.read.operator,
                        departs = stamp(draft.leaves!!),
                        arrives = stamp(draft.arrives!!),
                    )
                    keep(draft.from, draft.leaves, way = null, ride = null)
                    keep(draft.to, draft.arrives, draft.read.way, transit)
                }
            } finally { done() }
        }
    }
}

@Composable
fun RideImportScreen(container: AppContainer, onBack: () -> Unit) {
    val state = remember { RideImport(container) }
    val places by container.repository.places.collectAsStateWithLifecycle()
    val settings = container.settings
    val ready = settings.aiUrl.isSet && settings.aiKey.isSet && (settings.visionModel.value.isNotBlank() || settings.aiModel.isSet)
    var picking by remember { mutableStateOf(ready) }
    var private by remember { mutableStateOf(false) }
    var showRecorded by remember { mutableStateOf(false) }
    // Which end's place or time is being chosen: the ride's index and "from" or "to".
    var placing by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var timing by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val stage = state.stage
    val chosen = state.drafts.count { it.chosen && it.complete }

    val read = state.drafts.size
    val subtitle = if (stage == Stage.Read || stage == Stage.Saving) {
        if (read == 0) null else pluralStringResource(Res.plurals.ride_import_summary, read, read, state.drafts.count { it.recorded == null })
    } else null
    SubPage(stringResource(Res.string.ride_import), onBack, Modifier.background(AppColors.page), subtitle = subtitle, close = true) {
        PageColumn {
            when {
                !ready -> Message(stringResource(Res.string.ride_import_need_ai))
                stage == Stage.Picking -> {
                    Message(stringResource(Res.string.ride_import_note))
                    Actions { Button(onClick = { picking = true }, modifier = Modifier.testTag("ride_import_pick")) { Text(stringResource(Res.string.ride_import_pick)) } }
                }
                stage == Stage.Reading -> Row(
                    Modifier.fillMaxWidth().padding(Space.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    Spinner()
                    val so = state.readSoFar
                    Text(
                        if (so == 0) stringResource(Res.string.ride_import_reading) else pluralStringResource(Res.plurals.ride_import_reading_count, so, so),
                        color = tokens.tx2,
                    )
                }
                stage is Stage.Failed -> {
                    Message(stringResource(Res.string.ride_import_failed, stage.reason))
                    Actions {
                        TextButton(onClick = { picking = true }) { Text(stringResource(Res.string.ride_import_again)) }
                        Button(onClick = state::retry, modifier = Modifier.testTag("ride_import_retry")) { Text(stringResource(Res.string.action_retry)) }
                    }
                }
                state.drafts.isEmpty() -> {
                    // Most often a model that can't see pictures, which answers that it read none.
                    Message(stringResource(Res.string.ride_import_none, state.model))
                    Actions { Button(onClick = { picking = true }) { Text(stringResource(Res.string.ride_import_again)) } }
                }
                else -> {
                    // New rides by the day they left; those already recorded folded away at the end.
                    val indexed = state.drafts.withIndex()
                    val fresh = indexed.filter { it.value.recorded == null }
                    val recorded = indexed.filter { it.value.recorded != null }
                    val choose = { index: Int ->
                        val draft = state.drafts[index]
                        state.drafts = state.drafts.toMutableList().also { it[index] = draft.copy(chosen = !draft.chosen) }
                    }
                    val rides: @Composable (List<IndexedValue<RideDraft>>) -> Unit = { list ->
                        list.groupBy { it.value.day }.forEach { (day, group) ->
                            PageCaption(day?.let { formatDay(it.toString()) } ?: stringResource(Res.string.ride_import_no_day))
                            Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                                group.forEach { (index, draft) ->
                                RideCard(
                                    draft,
                                    places,
                                    index,
                                    onChoose = { choose(index) },
                                    onPlace = { end -> placing = index to end },
                                    onTime = { end -> timing = index to end },
                                )
                                }
                            }
                        }
                    }
                    rides(fresh)
                    if (recorded.isNotEmpty()) {
                        PageRows(Modifier.padding(top = Space.l)) { shapes ->
                            val turn by animateFloatAsState(if (showRecorded) 90f else 0f, label = "recorded")
                            SegmentedListItem(
                                { showRecorded = !showRecorded },
                                shapes,
                                Modifier.testTag("ride_import_recorded"),
                                trailingContent = { Icon(AppIcons.ChevronRight, null, Modifier.rotate(turn), tint = tokens.tx3) },
                            ) { Text(pluralStringResource(Res.plurals.ride_import_recorded_count, recorded.size, recorded.size)) }
                        }
                        AnimatedVisibility(showRecorded) { Column { rides(recorded) } }
                    }
                    PageRows(Modifier.padding(top = Space.xl)) { shapes ->
                        SwitchRow(private, AppIcons.Lock, stringResource(Res.string.visibility_private), "ride_import_private", shapes) { private = !private }
                    }
                    Actions {
                        TextButton(onClick = { picking = true }) { Text(stringResource(Res.string.ride_import_again)) }
                        Button(
                            enabled = chosen > 0 && stage != Stage.Saving,
                            onClick = { state.save(private, onBack) },
                            modifier = Modifier.testTag("ride_import_save"),
                        ) { Text(pluralStringResource(Res.plurals.ride_import_save, chosen, chosen)) }
                    }
                }
            }
        }
    }

    if (picking) LocalDevice.current.PhotoPicker(container, limit = MAX_SCREENSHOTS, onDismiss = { picking = false }) { refs ->
        picking = false
        state.read(refs)
    }
    placing?.let { (index, end) ->
        val draft = state.drafts.getOrNull(index) ?: return@let
        val current = if (end == "from") draft.from else draft.to
        val fix = (current as? PlaceChoice.Known)?.let { places[it.id]?.fix() } ?: (current as? PlaceChoice.New)?.fix
        Dialog({ placing = null }, fullWindowDialogProperties()) {
            PlacePicker(current = current, fix = fix, places = places, search = container.placeSearch, onDismiss = { placing = null }) { picked ->
                val changed = if (end == "from") draft.copy(from = picked) else draft.copy(to = picked)
                state.drafts = state.drafts.toMutableList().also { it[index] = changed.copy(chosen = changed.chosen || (changed.recorded == null && changed.complete)) }
                placing = null
            }
        }
    }
    timing?.let { (index, end) ->
        val draft = state.drafts.getOrNull(index) ?: return@let
        val time = (if (end == "from") draft.leaves else draft.arrives) ?: draft.leaves ?: draft.arrives
        val day = time?.toLocalDate() ?: draft.read.date ?: LocalDate.now()
        val clock = (if (end == "from") draft.read.departs else draft.read.arrives)
        DateTimeDialog(day, time?.hour ?: clock?.hour ?: 0, time?.minute ?: clock?.minute ?: 0, onDismiss = { timing = null }) { picked, hour, minute ->
            val at = picked.atTime(hour, minute).atZone(ZoneId.systemDefault()).toOffsetDateTime()
            var changed = if (end == "from") draft.copy(leaves = at) else draft.copy(arrives = at)
            // A day chosen for one end without one gives the other end, not yet set, the ride's own clock on it.
            if (end == "from" && changed.arrives == null && draft.read.arrives != null) {
                val arrival = picked.plusDays(draft.read.daysLater.toLong()).atTime(draft.read.arrives).atZone(ZoneId.systemDefault()).toOffsetDateTime()
                changed = changed.copy(arrives = if (arrival.isAfter(at)) arrival else arrival.plusDays(1))
            }
            changed = changed.copy(recorded = recordedRide(draft.read.number, changed.leaves, changed.arrives, container.rides.value))
            state.drafts = state.drafts.toMutableList().also { it[index] = changed.copy(chosen = changed.complete && (changed.chosen || changed.recorded == null)) }
            timing = null
        }
    }
}

/**
 * A ride to check, as 出行's boarding pass: chosen or not by a tap on it, its check at the end of its
 * head and its edge in the accent while chosen, with the number it was recorded under where that
 * differs; each end's time tapped to change it, its place to choose another.
 */
@Composable
private fun RideCard(draft: RideDraft, places: Map<String, Place>, index: Int, onChoose: () -> Unit, onPlace: (String) -> Unit, onTime: (String) -> Unit) {
    val read = draft.read
    val shape = AppTheme.shapes.large
    val edge = if (draft.chosen) Modifier.border(BorderStroke(1.5.dp, tokens.accent), shape) else Modifier
    val minutes = if (draft.leaves != null && draft.arrives != null) {
        java.time.Duration.between(draft.leaves, draft.arrives).toMinutes().takeIf { it > 0 }
    } else null
    val chosen = if (draft.chosen) stringResource(Res.string.ride_import_chosen) else stringResource(Res.string.ride_import_not_chosen)
    PressableCard(
        { if (draft.complete) onChoose() },
        edge
            .semantics { stateDescription = chosen }
            .testTag("ride_import_$index"),
    ) {
        RidePassBody(
            way = read.way,
            title = listOfNotNull(read.number, read.operator).joinToString(" · ").ifEmpty { wayName(read.way) },
            from = end(draft.from, draft.leaves, places, "ride_import_${index}_from", { onPlace("from") }) { onTime("from") },
            to = end(draft.to, draft.arrives, places, "ride_import_${index}_to", { onPlace("to") }) { onTime("to") },
            daysLater = draft.daysLater,
            minutes = minutes,
            below = null,
            dashed = true,
        ) {
            // Recorded under another number, that number, so a number typed wrong shows.
            draft.recorded?.let { recorded ->
                val other = recorded.number?.takeUnless { it.equals(read.number, ignoreCase = true) }
                Text(
                    if (other != null) stringResource(Res.string.ride_import_recorded_as, other) else stringResource(Res.string.ride_import_recorded),
                    style = AppTheme.typography.caption,
                    color = tokens.tx2,
                )
            }
            // The card is what's tapped: the check only shows it, as tall as the head's line.
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Checkbox(draft.chosen, null, Modifier.requiredSize(48.dp).alpha(if (draft.complete) 1f else 0.38f))
            }
        }
    }
}

/** An end as the pass shows it: its time and place, faint where still to be chosen. */
@Composable
private fun end(place: PlaceChoice, time: OffsetDateTime?, places: Map<String, Place>, tag: String, onPlace: () -> Unit, onTime: () -> Unit): PassEnd {
    val name = when (place) {
        is PlaceChoice.Known -> places[place.id]?.name
        is PlaceChoice.New -> place.name.ifBlank { null }
        PlaceChoice.None -> null
    }
    return PassEnd(
        time = time?.let { Transit.clockOf(stamp(it)) } ?: stringResource(Res.string.ride_import_no_time),
        place = name ?: stringResource(Res.string.ride_place_pick),
        timeFaint = time == null,
        placeFaint = name == null,
        onTime = onTime,
        onPlace = onPlace,
        tag = tag,
    )
}

@Composable
private fun Message(text: String) {
    Text(text, color = tokens.tx2, style = AppTheme.typography.body, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.l))
}

@Composable
private fun Actions(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.xl),
        horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
