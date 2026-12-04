package cc.hyoban.moments.ui.trips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.trips.Ride
import cc.hyoban.moments.data.trips.Way
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LocalMomentActions
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.PressableCard
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.FilterChip
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.PressIndication
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.settings.PageCaption
import cc.hyoban.moments.ui.things.PageColumn
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDate
import kotlin.math.roundToInt

// 出行, a page of the tab bar's menu: every ride taken, as a boarding pass each, the latest first
// by year, and how many and how far above them. A ride is how a record was reached other than by
// car, from the record before it, as the maps draw it (`rides`). Each end opens its record in the
// editor where it can be edited; the rest of the pass opens the day it arrived.

/** A ride as its card shows it: where from and to, and how far, as typed or else as the crow flies. */
private class RideCard(val ride: Ride, val from: Place, val to: Place) {
    val transit: Transit? get() = ride.to.transit
    val typedKm: Int? get() = transit?.distanceKm
    val km: Int = typedKm ?: haversineKm(from.latitude, from.longitude, to.latitude, to.longitude).roundToInt()
    val year: Int = ride.to.at.take(4).toInt()

    /** How long it took by its times, in minutes. */
    val minutes: Long? get() {
        val (start, end) = transit?.window ?: return null
        return end?.let { (it - start) / 60_000 }?.takeIf { it > 0 }
    }
}

/** 出行: every ride, the latest first by year, one mode or all. */
@Composable
fun RidesScreen(container: AppContainer, onBack: () -> Unit, onDay: (String) -> Unit) {
    val rides by container.rides.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val cards = remember(rides, places) {
        rides.mapNotNull { ride -> RideCard(ride, places[ride.from.place] ?: return@mapNotNull null, places[ride.to.place] ?: return@mapNotNull null) }.asReversed()
    }
    var mode by rememberSaveable { mutableStateOf<String?>(null) }
    val modes = remember(cards) { cards.groupingBy { it.ride.by }.eachCount().entries.sortedByDescending { it.value } }
    val shown = cards.filter { mode == null || it.ride.by.value == mode }
    val subtitle = if (shown.isEmpty()) null else pluralStringResource(Res.plurals.rides_count, shown.size, shown.size) + " " +
        stringResource(Res.string.rides_distance, "%,d".format(shown.sumOf { it.km }))
    SubPage(stringResource(Res.string.module_transit), onBack, Modifier.background(AppColors.page), subtitle = subtitle) {
        PageColumn {
            if (cards.isEmpty()) {
                Text(stringResource(Res.string.rides_empty), color = tokens.tx2, modifier = Modifier.padding(Space.gutter))
                return@PageColumn
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = Space.xs),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                FilterChip(mode == null, { mode = null }, label = { Text(stringResource(Res.string.rides_filter, stringResource(Res.string.rides_all), cards.size)) }, Modifier.testTag("rides_all"))
                modes.forEach { (by, count) ->
                    val way = Way.of(by.value) ?: return@forEach
                    FilterChip(
                        mode == by.value,
                        { mode = if (mode == by.value) null else by.value },
                        label = { Text(stringResource(Res.string.rides_filter, wayName(way), count)) },
                        Modifier.testTag("rides_${by.value}"),
                        leadingIcon = { Icon(wayIcon(way), null, Modifier.size(18.dp)) },
                    )
                }
            }
            shown.groupBy { it.year }.forEach { (year, inYear) ->
                PageCaption(stringResource(Res.string.rides_year, year) + " " + pluralStringResource(Res.plurals.rides_count, inYear.size, inYear.size))
                Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    inYear.forEach { card -> RidePass(card) { onDay(card.ride.to.at.take(10)) } }
                }
            }
        }
    }
}

/** A ride as a boarding pass: how and which, the day; from and to with their times; how long between them and how far. */
@Composable
private fun RidePass(card: RideCard, onClick: () -> Unit) {
    val way = Way.of(card.ride.by.value) ?: Way.WALK
    val transit = card.transit
    val name = wayName(way)
    val title = listOfNotNull(transit?.number, transit?.operator).joinToString(" · ").ifEmpty { name }
    val day = card.ride.to.at.take(10)
    val departs = Transit.clockOf(transit?.departs).ifEmpty { null }
    val arrives = Transit.clockOf(transit?.arrives).ifEmpty { null }
    val minutes = card.minutes
    val middle = when {
        minutes == null -> name
        minutes >= 60 -> stringResource(Res.string.ride_hours, (minutes / 60).toInt(), (minutes % 60).toInt())
        else -> stringResource(Res.string.ride_minutes, minutes.toInt())
    }
    // Each end edits its own record, as a card's menu would allow; else it is part of the pass.
    val actions = LocalMomentActions.current
    val edit = { uid: String -> actions?.takeIf { it.canEdit(uid) }?.let { { it.onEdit(uid) } } }
    val distance = "%,d".format(card.km).let {
        if (card.typedKm != null) stringResource(Res.string.transit_distance, it) else stringResource(Res.string.rides_distance, it)
    }
    PressableCard(onClick, Modifier.testTag("ride_${card.ride.to.uid}")) {
        Column(Modifier.padding(Space.l)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Icon(wayIcon(way), null, tint = tokens.tx2)
                Text(title, style = AppTheme.typography.body.strong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(formatDay(day, LocalDate.parse(day)), style = AppTheme.typography.caption, color = tokens.tx2)
            }
            Row(Modifier.padding(top = Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                End(departs, card.from.name, Alignment.Start, Modifier.weight(1f).testTag("ride_from_${card.ride.from.uid}"), edit(card.ride.from.uid))
                Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(middle, style = AppTheme.typography.caption, color = tokens.tx3, maxLines = 1)
                    Way(card.ride.by)
                    Text(distance, style = AppTheme.typography.caption, color = tokens.tx3, maxLines = 1)
                }
                End(arrives, card.to.name, Alignment.End, Modifier.weight(1f).testTag("ride_to_${card.ride.to.uid}"), edit(card.ride.to.uid), transit?.daysLater)
            }
        }
    }
}

/**
 * One end of a ride: its time above its place when it has one, else its place alone; [onEdit] opens
 * its record, and [daysLater] marks an arrival days after the day it left (+1).
 */
@Composable
private fun End(time: String?, place: String, alignment: Alignment.Horizontal, modifier: Modifier, onEdit: (() -> Unit)?, daysLater: Int? = null) {
    val align = if (alignment == Alignment.End) TextAlign.End else TextAlign.Start
    val label = stringResource(Res.string.action_edit)
    // The press reaches past the text by [Space.s] all round, so its rounded corners clip none of
    // it, while the end keeps its place.
    val tap = if (onEdit == null) Modifier else {
        Modifier.bleed(Space.s).clip(AppTheme.shapes.medium)
            .clickable(interactionSource = null, indication = PressIndication, onClickLabel = label, onClick = onEdit)
            .padding(Space.s)
    }
    Column(modifier.then(tap), horizontalAlignment = alignment) {
        if (time != null) {
            val later = daysLater?.takeIf { it > 0 }
            if (later == null) Text(time, style = AppTheme.typography.title.strong)
            else {
                val said = pluralStringResource(Res.plurals.ride_days_later, later, later)
                Row(Modifier.semantics(mergeDescendants = true) { stateDescription = said }) {
                    Text(time, style = AppTheme.typography.title.strong)
                    Text("+$later", style = AppTheme.typography.caption.strong, color = tokens.tx2, modifier = Modifier.padding(start = 2.dp))
                }
            }
            Text(place, style = AppTheme.typography.caption, color = tokens.tx2, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = align)
        } else {
            Text(place, style = AppTheme.typography.body, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = align)
        }
    }
}

/** Lays out [by] larger on every side than it takes, the space around it left where it was. */
private fun Modifier.bleed(by: Dp) = layout { measurable, constraints ->
    val px = by.roundToPx()
    val placeable = measurable.measure(constraints.offset(2 * px, 2 * px))
    layout(placeable.width - 2 * px, placeable.height - 2 * px) { placeable.place(-px, -px) }
}

/** The line between the ends, dashed as the maps draw all but the roads. */
@Composable
private fun Way(by: TravelMode) {
    val colour = tokens.tx3
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).height(2.dp).drawBehind {
            val dash = if (by.road) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            drawLine(colour, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = size.height, pathEffect = dash)
        },
    )
}
