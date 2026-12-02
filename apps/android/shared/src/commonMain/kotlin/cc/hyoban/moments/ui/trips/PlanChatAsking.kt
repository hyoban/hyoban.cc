package cc.hyoban.moments.ui.trips

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.ai.PlanAssistant
import cc.hyoban.moments.data.ai.PlanContext
import cc.hyoban.moments.data.ai.PlanItem
import cc.hyoban.moments.data.ai.PlanProgress
import cc.hyoban.moments.data.local.fix
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.trips.isInTrip
import cc.hyoban.moments.data.trips.momentsOf
import cc.hyoban.moments.core.logWarning
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.compose.PlaceChoice
import cc.hyoban.moments.ui.format.failureReason
import cc.hyoban.moments.ui.format.formatTime
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// What the plan's conversation does, run on the container's scope rather than the page's: an
// answer being written, a place being looked for and 全部加入 go on when the page is left, as
// the conversation itself is kept (PlanChats), and are stopped only by 停止.

/**
 * Asks the model the conversation's [PlanChat.draft]; [onFailed] is told why an answer failed,
 * with a way to ask again. False when nothing was asked: an empty question, one already being
 * answered, or no AI service set.
 */
fun PlanChat.ask(container: AppContainer, onFailed: (String, () -> Unit) -> Unit): Boolean {
    val settings = container.settings
    val trips = container.shownTrips.value
    val trip = trips.firstOrNull { it.id == this.trip } ?: return false
    val places = container.repository.places.value
    val text = draft.trim()
    if (text.isEmpty() || thinking || !settings.aiReady) return false
    val stops = Plugins.keptStops(container) { settings.isOn(it) }
    val records = planRecords(trip, container.repository.moments.value, stops, trips, places)
    val now = ZonedDateTime.now()
    val context = PlanContext(trip.title, trip.start, trip.end, records, now = "${now.toOffsetDateTime().withNano(0)} ${now.zone.id}", notes = settings.aiNotes.value)
    // What came of each earlier list, told to the model in its memory of it.
    noteOutcomes { outcomeOf(it.suggestions.toList()) }
    // The ways the model looked up in this conversation, to reuse for each day's driving.
    val looked = lookedUpWays
    val days = planDays(emptyList(), trip, container.repository.moments.value, stops, trips, places)
    val assistant = assistant(settings.aiUrl.value, settings.aiKey.value, settings.aiModel.value)
    // The question and its answer's bubble come at once, the answer saying it thinks until anything comes.
    val asked = PlanTurn.Asked(text)
    val answered = PlanTurn.Answered()
    turns += asked
    turns += answered
    draft = ""
    changed()
    thinking = true
    val askedAt = System.currentTimeMillis()
    // Each suggestion's place looked for as soon as it is written in full.
    // What the plan holds now that may be changed: its planned Moments, by uid.
    val plannedNow = momentsOf(trip, container.repository.moments.value, trips)
        .filter { it.planned == true && it.locked != true }.associateBy { it.uid }
    // And the modules' own stops still to come (the check-ins), as the Moments the editor opens them as: those to change, and those locked.
    val ahead = stops.mapNotNull { stop ->
        if (!isAhead(stop.at) || !isInTrip(trip, stop.at)) return@mapNotNull null
        Plugins.stopAsMoment(container, stop.uid)?.let { stop.uid to it }
    }.toMap()
    val checkinsAhead = ahead.filterValues { it.locked != true }
    // Those records as what the model lists is matched against them.
    // Locked ones among them, so what the model still lists against one is let go rather than added again.
    val lockedNow = momentsOf(trip, container.repository.moments.value, trips)
        .filter { it.planned == true && it.locked == true }.associateBy { it.uid } + ahead.filterValues { it.locked == true }
    val targets = (plannedNow + checkinsAhead + lockedNow).values.map { moment ->
        val place = moment.places.firstOrNull()?.let { places[it] }
        PlanTarget(
            moment.uid,
            moment.occurredAt.take(10),
            formatTime(moment.occurredAt),
            moment.text,
            place?.name,
            place?.let { it.fix() },
            stop = moment.uid in ahead,
            locked = moment.uid in lockedNow,
        )
    }
    // What this answer listed so far, and the records its items stand for.
    val seen = mutableListOf<PlanItem>()
    val claimed = HashSet<String>()
    val suggest = suggest@{ given: PlanItem ->
        seen += given
        // One the plan already holds as it is goes unshown; one added again where a record is, a change of it.
        var item = when (val match = matchPlan(given, targets, claimed)) {
            is PlanMatch.Same -> {
                claimed += match.uid
                return@suggest
            }
            is PlanMatch.Settled -> {
                claimed += match.uid
                return@suggest
            }
            is PlanMatch.Edits -> {
                claimed += match.uid
                given.copy(edits = match.uid)
            }
            PlanMatch.AsWritten -> given.also { it.edits?.let(claimed::add) }
        }
        // One that names a record this plan doesn't hold as planned is passed over.
        val target = item.edits?.let { plannedNow[it] ?: checkinsAhead[it] ?: return@suggest }
        // A change that leaves the words out keeps the record's.
        if (target != null && !item.delete && item.text.isBlank()) item = item.copy(text = target.text.trim())
        val kept = target?.places?.firstOrNull()
        val suggestion = PlanSuggestion(item, target, kept?.let { places[it]?.name }, stop = target != null && target.uid in checkinsAhead)
        // This answer's list stands for every earlier one's.
        if (answered.suggestions.isEmpty()) turns.forEach { if (it is PlanTurn.Answered && it !== answered) it.retired = true }
        answered.suggestions += suggestion
        // A deletion, or a change that keeps the place, stays where the record is.
        val keeps = target != null && (item.delete || item.place == null || item.place.name == suggestion.targetPlace)
        if (keeps) {
            suggestion.spot = if (kept != null) PlanSpot.At(PlaceChoice.Known(kept), suggestion.targetPlace ?: "") else PlanSpot.Nowhere
        } else {
            container.scope.launch {
                suggestion.spot = findSpot(item, places, container.placeSearch)
                // A change whose place came to the one it has, and that changes nothing else, is nothing to do.
                if (target != null && changesNothing(suggestion)) answered.suggestions.remove(suggestion)
                changed()
            }
        }
    }
    asking = container.scope.launch {
        try {
            // Each day's driving as the plan stands, the days worked out in time, for the model to see a day too full.
            val driving = drivingByDay(days, looked, container.placeSearch)
            val answer = assistant.ask(text, context.copy(driving = driving), PhoneLookups(container.placeSearch), container) { progress ->
                changed()
                when (progress) {
                    is PlanProgress.Thought -> {
                        if (answered.thoughtFor != null) answered.working()
                        answered.thought(progress.round, progress.text)
                    }
                    is PlanProgress.Looked -> {
                        if (answered.thoughtFor != null) answered.working()
                        answered.looked(progress.lookup)
                    }
                    is PlanProgress.Said -> {
                        answered.doneThinking(askedAt)
                        answered.text = progress.text
                    }
                    is PlanProgress.Suggested -> {
                        answered.doneThinking(askedAt)
                        suggest(progress.item)
                    }
                    // Listed again in full: what it listed before in this answer goes, unless already applied.
                    PlanProgress.Replanned -> {
                        answered.suggestions.removeAll { it.added == null && !it.adding }
                        seen.clear()
                        claimed.clear()
                        answered.suggestions.forEach { it.item.edits?.let(claimed::add) }
                    }
                }
            }
            // As read in full: the words the reply carried too, and any suggestion the stream didn't finish.
            answered.doneThinking(askedAt)
            answered.text = answer.text
            answer.items.filter { it !in seen }.forEach(suggest)
        } catch (stopped: CancellationException) {
            // What came stays, said to be stopped; the model remembers only the question, left
            // unanswered, so what the owner writes next reads as about it.
            answered.doneThinking(askedAt)
            answered.stopped = true
            synchronized(memory) { memory += PlanAssistant.unanswered(text) }
            answered.stoppedKept = true
            throw stopped
        } catch (error: Exception) {
            // Why, as the service said it, for the log; the owner is told in words.
            logWarning("Moments", "Plan chat failed", error)
            answered.doneThinking(askedAt)
            val retry = if (answered.worked || answered.text.isNotEmpty() || answered.suggestions.isNotEmpty()) {
                // What it did stays, said to have come to no answer; trying again asks the same anew, in its place.
                answered.failed = true
                {
                    val typed = draft
                    turns.remove(answered)
                    turns.remove(asked)
                    draft = text
                    ask(container, onFailed)
                    if (typed.isNotBlank()) draft = typed
                }
            } else {
                // Nothing came: the turn goes, and what was asked back into the field, to send again.
                turns.remove(answered)
                turns.remove(asked)
                if (draft.isBlank()) draft = text
                { ask(container, onFailed) }
            }
            onFailed(textOf(Res.string.plan_chat_failed, failureReason(error))) { retry() }
        } finally {
            thinking = false
            changed()
            asking = null
        }
    }
    return true
}

/** [suggestion] taking effect in [trip], when it can: not yet, or already; [onFailed] is told why it didn't. */
fun PlanChat.apply(container: AppContainer, trip: TripRecord, suggestion: PlanSuggestion, onFailed: (String) -> Unit) {
    container.scope.launch { applyNow(container, trip, suggestion, onFailed) }
}

/** 全部加入: each of [suggestions] in order of time, one after another, each once its place is found. */
fun PlanChat.applyAll(container: AppContainer, trip: TripRecord, suggestions: List<PlanSuggestion>, onFailed: (String) -> Unit) {
    container.scope.launch {
        suggestions.filter { it.added == null && !it.adding }.sortedWith(BY_TIME).forEach { suggestion ->
            snapshotFlow { suggestion.spot }.first { it != PlanSpot.Finding }
            applyNow(container, trip, suggestion, onFailed)
        }
    }
}

private suspend fun PlanChat.applyNow(container: AppContainer, trip: TripRecord, suggestion: PlanSuggestion, onFailed: (String) -> Unit) {
    if (suggestion.added != null || suggestion.adding || suggestion.spot == PlanSpot.Finding) return
    suggestion.adding = true
    try {
        suggestion.added = applyToPlan(container, trip, suggestion)
    } catch (error: Exception) {
        error.rethrowIfCancellation()
        val failed = when (suggestion.kind) {
            PlanChange.Add -> Res.string.plan_add_failed
            PlanChange.Change -> Res.string.plan_change_failed
            PlanChange.Delete -> Res.string.plan_delete_failed
        }
        onFailed(textOf(failed, failureReason(error)))
    } finally {
        suggestion.adding = false
        changed()
    }
}
