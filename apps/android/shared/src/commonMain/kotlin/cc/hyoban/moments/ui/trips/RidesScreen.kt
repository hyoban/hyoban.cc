package cc.hyoban.moments.ui.trips

import cc.hyoban.moments.ui.components.LocalTabRoot
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.drawWithCache
import cc.hyoban.moments.ui.LocalBottomClearance
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.design.IconButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.Place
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
import cc.hyoban.moments.ui.design.DropdownMenu
import cc.hyoban.moments.ui.design.DropdownMenuItem
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.settings.PageCaption
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDate
import kotlin.math.roundToInt

// 出行, a page of the tab bar's menu: every ride taken, as a boarding pass each, the latest first
// by year, and how many and how far above them. A ride is how a record was reached other than by
// car, from the record before it, as the maps draw it (`rides`). A pass opens the ride in its editor
// (`RideEditScreen`) where both its records can be edited, else the day it arrived; + writes a new
// one or reads them off screenshots (`RideImportScreen`).

/** A ride as its card shows it: where from and to, and how far, as typed or else as the crow flies. */
private class RideCard(val ride: Ride, val from: Place, val to: Place) {
    val transit: Transit? get() = ride.to.transit
    val typedKm: Int? get() = transit?.distanceKm
    val km: Int = typedKm ?: haversineKm(from.latitude, from.longitude, to.latitude, to.longitude).roundToInt()
    /** The day it left: its scheduled departure's, else the record it left from's. */
    val day: String = (ride.to.transit?.departs ?: ride.from.at).take(10)
    val year: Int = day.take(4).toInt()

    /** How long it took by its times, in minutes. */
    val minutes: Long? get() {
        val (start, end) = transit?.window ?: return null
        return end?.let { (it - start) / 60_000 }?.takeIf { it > 0 }
    }
}

/** 出行: every ride, the latest first by year, one mode or all; a new one from 新出行. */
@Composable
fun RidesScreen(container: AppContainer, onBack: () -> Unit, onDay: (String) -> Unit, onRide: (String?, String?) -> Unit, onImport: () -> Unit) {
    val rides by container.rides.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val cards = remember(rides, places) {
        rides.mapNotNull { ride -> RideCard(ride, places[ride.from.place] ?: return@mapNotNull null, places[ride.to.place] ?: return@mapNotNull null) }.asReversed()
    }
    var mode by rememberSaveable { mutableStateOf<String?>(null) }
    val modes = remember(cards) { cards.groupingBy { it.ride.by }.eachCount().entries.sortedByDescending { it.value } }
    val shown = remember(cards, mode) { cards.filter { mode == null || it.ride.by.value == mode } }
    val totalKm = remember(shown) { shown.sumOf { it.km } }
    val byYear = remember(shown) { shown.groupBy { it.year }.entries.toList() }
    val subtitle = if (shown.isEmpty()) null else pluralStringResource(Res.plurals.rides_count, shown.size, shown.size) + " " +
        stringResource(Res.string.rides_distance, "%,d".format(totalKm))
    // A ride is edited where both its records can be, as a card's menu would allow each.
    val actions = LocalMomentActions.current
    val editable = { card: RideCard -> actions != null && actions.canEdit(card.ride.from.uid) && actions.canEdit(card.ride.to.uid) }
    // 新出行 floats over the tab (its plugin's), else stays in the bar.
    val floats = LocalTabRoot.current != null
    SubPage(
        stringResource(Res.string.module_transit),
        onBack,
        Modifier.background(AppColors.page),
        subtitle = subtitle,
        actions = {
            // 新出行 or 从截图识别, as 记录 offers them.
            if (!floats) Box {
                var adding by remember { mutableStateOf(false) }
                IconButton(onClick = { adding = true }, modifier = Modifier.testTag("ride_add")) {
                    Icon(AppIcons.Plus, contentDescription = stringResource(Res.string.ride_new))
                }
                DropdownMenu(adding, onDismissRequest = { adding = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.ride_new)) },
                        onClick = { adding = false; onRide(null, null) },
                        leadingIcon = { Icon(AppIcons.Plus, null) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.ride_import)) },
                        onClick = { adding = false; onImport() },
                        modifier = Modifier.testTag("ride_import"),
                        leadingIcon = { Icon(AppIcons.Image, null) },
                    )
                }
            }
        },
    ) {
        PageWidth(maxColumns = 1) { columns ->
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = columns.margin,
                    top = LocalTopClearance.current,
                    end = columns.margin,
                    bottom = LocalBottomClearance.current + Space.xl,
                ),
            ) {
                if (cards.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        Text(stringResource(Res.string.rides_empty), color = tokens.tx2, modifier = Modifier.padding(Space.gutter))
                    }
                    return@LazyColumn
                }
                item(key = "filters", contentType = "filters") {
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
                }
                byYear.forEach { (year, inYear) ->
                    item(key = "year-$year", contentType = "year") {
                        PageCaption(stringResource(Res.string.rides_year, year) + " " + pluralStringResource(Res.plurals.rides_count, inYear.size, inYear.size))
                    }
                    items(inYear, key = { it.ride.to.uid }, contentType = { "ride" }) { card ->
                        Box(Modifier.padding(horizontal = Space.gutter, vertical = Space.s)) {
                            RidePass(card) { if (editable(card)) onRide(card.ride.from.uid, card.ride.to.uid) else onDay(card.ride.to.at.take(10)) }
                        }
                    }
                }
            }
        }
    }
}

/** A ride as a boarding pass: how and which, a lock when it is private, the day it left; from and to with their times; how long between them and how far. */
@Composable
private fun RidePass(card: RideCard, onClick: () -> Unit) {
    val way = Way.of(card.ride.by.value) ?: Way.WALK
    val transit = card.transit
    val name = wayName(way)
    val day = card.day
    val distance = "%,d".format(card.km).let {
        if (card.typedKm != null) stringResource(Res.string.transit_distance, it) else stringResource(Res.string.rides_distance, it)
    }
    PressableCard(onClick, Modifier.testTag("ride_${card.ride.to.uid}")) {
        RidePassBody(
            way = way,
            title = listOfNotNull(transit?.number, transit?.operator).joinToString(" · ").ifEmpty { name },
            from = PassEnd(Transit.clockOf(transit?.departs).ifEmpty { null }, card.from.name),
            to = PassEnd(Transit.clockOf(transit?.arrives).ifEmpty { null }, card.to.name),
            daysLater = transit?.daysLater,
            minutes = card.minutes,
            below = distance,
            dashed = !card.ride.by.road,
        ) {
            // Private as the record it reached, which carries the ride, is: off the site.
            if (card.ride.to.private) Icon(AppIcons.Lock, stringResource(Res.string.visibility_private), Modifier.size(16.dp).testTag("ride_private"), tint = tokens.tx3)
            Text(formatDay(day, LocalDate.parse(day)), style = AppTheme.typography.caption, color = tokens.tx2)
        }
    }
}

/**
 * One end of a pass: its time ([time] null for none), its place; faint where still to be chosen,
 * and, where given, what tapping the time or the place does.
 */
internal class PassEnd(
    val time: String?,
    val place: String,
    val timeFaint: Boolean = false,
    val placeFaint: Boolean = false,
    val onTime: (() -> Unit)? = null,
    val onPlace: (() -> Unit)? = null,
    val tag: String? = null,
)

/**
 * A boarding pass's inside, as 出行 and 从截图识别 show a ride: its mode's icon and [title], then
 * [trailing] (a lock, its day, a check); from and to with their times, how long between them over a
 * line, dashed but on the roads, and [below] it, like how far.
 */
@Composable
internal fun RidePassBody(
    way: Way,
    title: String,
    from: PassEnd,
    to: PassEnd,
    daysLater: Int?,
    minutes: Long?,
    below: String?,
    dashed: Boolean,
    trailing: @Composable RowScope.() -> Unit,
) {
    val middle = when {
        minutes == null -> wayName(way)
        minutes >= 60 -> stringResource(Res.string.ride_hours, (minutes / 60).toInt(), (minutes % 60).toInt())
        else -> stringResource(Res.string.ride_minutes, minutes.toInt())
    }
    Column(Modifier.padding(Space.l)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Icon(wayIcon(way), null, tint = tokens.tx2)
            Text(title, style = AppTheme.typography.body.strong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            trailing()
        }
        Row(Modifier.padding(top = Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            End(from, Alignment.Start, Modifier.weight(1f))
            Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(middle, style = AppTheme.typography.caption, color = tokens.tx3, maxLines = 1)
                Way(dashed)
                if (below != null) Text(below, style = AppTheme.typography.caption, color = tokens.tx3, maxLines = 1)
            }
            End(to, Alignment.End, Modifier.weight(1f), daysLater)
        }
    }
}

/**
 * One end of a ride: its time above its place when it has one, else its place alone; [daysLater]
 * marks an arrival days after the day it left (+1).
 */
@Composable
private fun End(end: PassEnd, alignment: Alignment.Horizontal, modifier: Modifier, daysLater: Int? = null) {
    val align = if (alignment == Alignment.End) TextAlign.End else TextAlign.Start
    fun Modifier.tap(onClick: (() -> Unit)?, tag: String?) =
        if (onClick == null) this else clickable(onClick = onClick).then(if (tag != null) Modifier.testTag(tag) else Modifier)
    Column(modifier, horizontalAlignment = alignment) {
        val time = end.time
        if (time != null) {
            val later = daysLater?.takeIf { it > 0 }
            val timeColour = if (end.timeFaint) tokens.tx3 else tokens.tx
            val said = later?.let { pluralStringResource(Res.plurals.ride_days_later, it, it) }
            Row(Modifier.tap(end.onTime, end.tag?.let { "${it}_time" }).semantics(mergeDescendants = true) { if (said != null) stateDescription = said }) {
                Text(time, style = AppTheme.typography.title.strong, color = timeColour)
                if (later != null) Text("+$later", style = AppTheme.typography.caption.strong, color = tokens.tx2, modifier = Modifier.padding(start = 2.dp))
            }
            Text(
                end.place,
                style = AppTheme.typography.caption,
                color = if (end.placeFaint) tokens.tx3 else tokens.tx2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = align,
                modifier = Modifier.tap(end.onPlace, end.tag),
            )
        } else {
            Text(end.place, style = AppTheme.typography.body, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = align, modifier = Modifier.tap(end.onPlace, end.tag))
        }
    }
}

/** The line between the ends, dashed as the maps draw all but the roads. */
@Composable
private fun Way(dashed: Boolean) {
    val colour = tokens.tx3
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).height(2.dp).drawWithCache {
            val dash = if (!dashed) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            onDrawBehind {
                drawLine(colour, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = size.height, pathEffect = dash)
            }
        },
    )
}
