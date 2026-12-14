package cc.hyoban.moments.ui.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

import cc.hyoban.moments.ui.components.TooltipIconButton
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.plugins.Plugins
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.FlowRow
import cc.hyoban.moments.ui.components.SIDE_COLUMN
import cc.hyoban.moments.ui.components.railPadding
import cc.hyoban.moments.ui.components.isPhoneLandscape
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.lazy.items
import cc.hyoban.moments.ui.theme.tokens
import androidx.compose.foundation.clickable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.SearchField
import cc.hyoban.moments.ui.design.ShapePressIndication
import cc.hyoban.moments.ui.theme.cardBorder
import cc.hyoban.moments.ui.theme.SurfaceLevel
import cc.hyoban.moments.ui.components.AppColors
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Surface
import cc.hyoban.moments.ui.design.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.media.MediaUrls
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.trips.tripOf
import cc.hyoban.moments.ui.components.Thumbnail
import cc.hyoban.moments.ui.components.sharedCard
import cc.hyoban.moments.ui.format.formatDate
import cc.hyoban.moments.ui.format.formatTime
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.fill
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyRow
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.ui.components.imeVisible
import cc.hyoban.moments.ui.design.FilterChip
import cc.hyoban.moments.ui.design.LocalDesktop
import java.time.LocalDate

/**
 * Searching everything recorded, full screen on a phone: a destination of its own, the field
 * at the top on the surface, focused and ready to type, back leaving it; under it the filters
 * the timeline gave up, what kind (Moments, bills, charges, check-ins, each with how many) and when (a
 * year, then a month); what matches below as a list, said how many, newest first. A Moment
 * matches by its words, the names of its places or its trip's title, a bill by its category
 * and note, a check-in by its venue or its place's name; with nothing typed, a filter chosen lists all it lets through.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(container: AppContainer, onMoment: (String) -> Unit, onBack: () -> Unit) {
    // What happened: a plan is found on the map and in its trip.
    val moments by container.livedMoments.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val trips by container.shownTrips.collectAsStateWithLifecycle()
    val query = rememberTextFieldState()
    val text = query.text.toString().trim()
    var kind by rememberSaveable { mutableStateOf(KIND_ALL) }
    // The kinds to choose from: everything, the Moments, and those of the modules that are on (记录项).
    val settings = LocalSettings.current
    val moduleKinds = Plugins.registry.on(Points.searchKinds, settings::isOn)
    val kinds = listOf(KIND_ALL, KIND_MOMENTS) + moduleKinds.map { it.key }
    LaunchedEffect(kinds) { if (kind !in kinds) kind = KIND_ALL }
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    var month by rememberSaveable { mutableStateOf<Int?>(null) }
    val filter = TimeFilter(year, month)
    val years = remember(moments) { yearsOf(moments) }
    val months = remember(moments, year) { year?.let { monthsOf(moments, it) }.orEmpty() }
    val filtering = kind != KIND_ALL || filter != TimeFilter()
    val searching = text.isNotEmpty() || filtering
    val inTime = remember(moments, filter) { moments.filtered(filter) }
    val records = rememberTimelineRecords(container, moments, filter)
    // Debounce typed search and compute matches off the main thread so typing never stalls.
    val scope = remember(text, records, places) { SearchScope(text, records, places) }
    val searchResult by produceState(
        initialValue = Triple(
            if (text.isEmpty()) inTime else emptyList(),
            if (text.isEmpty()) moduleKinds.associate { it.key to it.matches(scope) } else emptyMap(),
            text,
        ),
        key1 = inTime,
        key2 = places,
        key3 = Triple(trips, records, text),
        key4 = moduleKinds,
    ) {
        if (text.isNotEmpty()) delay(120L)
        val (m, byK) = withContext(Dispatchers.Default) {
            val matchedM = if (text.isEmpty()) inTime else inTime.filter { it.matches(text, places, trips) }
            val matchedK = moduleKinds.associate { it.key to it.matches(scope) }
            matchedM to matchedK
        }
        value = Triple(m, byK, text)
    }
    val (matchedMoments, matchedByKind, activeText) = searchResult
    val found = remember(kind, matchedMoments, matchedByKind, searching) {
        if (!searching) emptyList() else buildList<Found> {
            if (kind == KIND_ALL || kind == KIND_MOMENTS) matchedMoments.forEach { add(Found.Moment(it)) }
            matchedByKind.forEach { (key, matched) -> if (kind == KIND_ALL || kind == key) matched.forEach { add(Found.Module(it)) } }
        }.sortedByDescending { it.at }
    }
    val counts = mapOf(
        KIND_ALL to matchedMoments.size + matchedByKind.values.sumOf { it.size },
        KIND_MOMENTS to matchedMoments.size,
    ) + matchedByKind.mapValues { it.value.size }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }

    // The page, the field on the surface with its hairline at the top, its edges on the page's
    // gutter, where the chips and the results below start and end.
    Column(Modifier.fillMaxSize().background(AppColors.page).imePadding()) {
        Surface(
            shape = CircleShape,
            color = SurfaceLevel.Card.fill(),
            border = cardBorder(),
            modifier = Modifier.statusBarsPadding().padding(horizontal = Space.gutter, vertical = Space.s).fillMaxWidth(),
        ) {
            SearchField(
                state = query,
                // Searched, the keyboard goes, so what was found has the screen.
                onSearch = { keyboard?.hide() },
                placeholder = stringResource(Res.string.hint_search_everything),
                leadingIcon = {
                    TooltipIconButton(stringResource(Res.string.action_back), AppIcons.ArrowLeft, onBack, modifier = Modifier.testTag("back"), below = true)
                },
                trailingIcon = if (text.isNotEmpty()) {
                    {
                        TooltipIconButton(stringResource(Res.string.action_clear), AppIcons.Close, { query.clearText() }, modifier = Modifier.testTag("search_clear"), below = true)
                    }
                } else {
                    null
                },
                modifier = Modifier.focusRequester(focus).testTag("search_field"),
            )
        }
        // One kind's chip: its name and, searching, how many it found.
        val kindChip: @Composable (String) -> Unit = { option ->
            val count = counts.getValue(option)
            FilterChip(
                selected = option == kind,
                onClick = { kind = option },
                // Its name, and how many it found in figures.
                label = {
                    val name = stringResource(
                        when (option) {
                            KIND_ALL -> Res.string.filter_all
                            KIND_MOMENTS -> Res.string.filter_moments
                            else -> moduleKinds.first { it.key == option }.label
                        },
                    )
                    val figures = AppTheme.typography.caption.fontFamily
                    Text(
                        buildAnnotatedString {
                            append(name)
                            if (searching) withStyle(SpanStyle(fontFamily = figures)) { append(" $count") }
                        },
                    )
                },
                leadingIcon = if (option == kind) ({ SelectedCheck() }) else null,
                modifier = Modifier.testTag("kind_$option"),
            )
        }
        val time: @Composable () -> Unit = {
            if (years.size > 1) {
                TimeFilterRows(filter, years, months) { next ->
                    year = next.year
                    month = next.month
                }
            }
        }
        // On a phone on its side, the keyboard down, the kinds and the time stand in a column at
        // the start, wrapped rather than scrolled, the results beside them (H06).
        // A desktop has them so too, its kinds and years in a column on the left (D06).
        val sideways = LocalDesktop.current || (isPhoneLandscape() && !imeVisible())
        val results: @Composable ColumnScope.() -> Unit = {
            // What the search found, said as it changes, so a screen reader hears it too; shown only
            // when there is nothing to list, as the kinds' counts say how many there are.
            // Nothing to list says why, and under it, when a year narrows it, to loosen that.
            val status = when {
                !searching -> stringResource(Res.string.search_prompt)
                found.isEmpty() && text.isNotEmpty() -> stringResource(Res.string.search_none_for, text)
                found.isEmpty() -> stringResource(Res.string.search_none)
                else -> pluralStringResource(Res.plurals.count_results, found.size, found.size)
            }
            val note = when {
                found.isEmpty() && filter != TimeFilter() -> stringResource(Res.string.search_none_note_time)
                else -> null
            }
            val announce = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("search_status")
            // Before a search, the field's hint says what can be searched, so only a screen reader hears it.
            if (found.isEmpty() && searching) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Space.xl * 2, vertical = Space.xl * 3).then(announce),
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(status, style = AppTheme.typography.body, color = tokens.tx2, textAlign = TextAlign.Center)
                    if (note != null) Text(note, style = AppTheme.typography.caption, color = tokens.tx3, textAlign = TextAlign.Center)
                }
            } else {
                Box(announce.semantics { contentDescription = status })
            }
            // The results on the page under their years, newest first: a Moment its first photo,
            // its words around what was searched for, that marked, and when and where under them;
            // a bill or a charge as the timeline lists it.
            val years = remember(found) { found.groupBy { it.at.take(4) }.toList() }
            @OptIn(ExperimentalFoundationApi::class)
            val searchCache = remember { LazyLayoutCacheWindow(aheadFraction = 0.8f, behindFraction = 0.4f) }
            Box(Modifier.weight(1f)) {
                @OptIn(ExperimentalFoundationApi::class)
                LazyColumn(Modifier.fillMaxSize(), cacheWindow = searchCache, contentPadding = PaddingValues(bottom = Space.xl)) {
                    years.forEach { (year, items) ->
                        // Held at the top while its year is in sight, on the page's colour, so the
                        // rows under it say which year they are of; the next year's pushes it off.
                        // In the middle of the photos' column, as the icons in it are.
                        stickyHeader(key = "year-$year", contentType = "year") {
                            Box(
                                Modifier.fillMaxWidth().background(AppColors.page).padding(start = Space.gutter, top = Space.l, bottom = Space.xs),
                            ) {
                                Text(
                                    stringResource(Res.string.filter_year, year.toInt()),
                                    style = AppTheme.typography.caption,
                                    color = tokens.tx2,
                                    textAlign = TextAlign.Center,
                                    softWrap = false,
                                    modifier = Modifier.width(LEAD).semantics { heading() },
                                )
                            }
                        }
                        items(items, key = { it.key }, contentType = { it::class }) { item ->
                            val row = Modifier.padding(horizontal = Space.gutter)
                            when (item) {
                                is Found.Moment -> SearchResult(item.moment, activeText, places, trips, container.mediaUrls, row) { onMoment(item.moment.uid) }
                                is Found.Module -> item.found.Row(scope, row)
                            }
                        }
                    }
                    item { Box(Modifier.navigationBarsPadding()) }
                }
            }
        }
        if (sideways) {
            Row(Modifier.fillMaxSize().railPadding()) {
                Column(Modifier.width(SIDE_COLUMN).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = Space.gutter, top = Space.xs, bottom = Space.xl)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        kinds.forEach { kindChip(it) }
                    }
                    Box(Modifier.offset(x = -Space.gutter)) { time() }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) { results() }
            }
        } else {
            // What kind and when: everything until one is chosen.
            LazyRow(
                contentPadding = PaddingValues(horizontal = Space.gutter),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                modifier = Modifier.padding(vertical = Space.xs),
            ) {
                items(kinds, key = { it }) { kindChip(it) }
            }
            time()
            results()
        }
    }
}

/** One thing the search found: a Moment, or what a module's kind found, newest first by [at]. */
private sealed interface Found {
    val key: String
    val at: String

    data class Moment(val moment: MomentRecord) : Found {
        override val key get() = moment.uid
        override val at get() = moment.occurredAt
    }

    data class Module(val found: SearchFound) : Found {
        override val key get() = found.key
        override val at get() = found.at
    }
}

/** Whether [text] is in the Moment's words, one of its places' names or its trip's title, case aside. */
private fun MomentRecord.matches(text: String, places: Map<String, Place>, trips: List<TripRecord>): Boolean =
    this.text.contains(text, ignoreCase = true) ||
        this.places.any { places[it]?.name?.contains(text, ignoreCase = true) == true } ||
        tripOf(this, trips)?.title?.contains(text, ignoreCase = true) == true

/**
 * One Moment found, a row on the page: its first photo, its words run together, from a little
 * before where [text] first is, so the part searched for shows, and under them when and where,
 * its trip instead when the trip is why it was found; every [text] marked on the accent's soft
 * tint, its colour left as it is. It grows into the Moment's page when opened, as a card on a
 * list does.
 */
@Composable
private fun SearchResult(
    moment: MomentRecord,
    text: String,
    places: Map<String, Place>,
    trips: List<TripRecord>,
    urls: MediaUrls,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val mark = SpanStyle(background = tokens.accentSoft)
    val words = remember(moment.text) { moment.text.replace(SEARCH_WHITESPACE, " ").trim() }
    // The trip says where only when it is why the Moment was found and nothing else says so.
    val byTrip = remember(moment, text, places, trips) {
        text.isNotEmpty() && !words.contains(text, ignoreCase = true) &&
            moment.places.none { places[it]?.name?.contains(text, ignoreCase = true) == true }
    }
    val where = remember(moment, byTrip, places, trips) {
        if (byTrip) listOfNotNull(tripOf(moment, trips)?.title) else moment.places.map { places[it]?.name ?: it }
    }
    val noWords = stringResource(Res.string.label_no_words)
    val titleText = remember(words, text, mark, noWords) {
        marked(around(words, text), text, mark).ifEmpty { AnnotatedString(noWords) }
    }
    val dateStr = remember(moment.occurredAt) {
        listOfNotNull(formatDate(moment.occurredAt, ownYear(moment.occurredAt)), formatTime(moment.occurredAt)).joinToString(" ")
    }
    val metaText = remember(dateStr, where, text, mark) {
        marked((listOf(dateStr) + where).joinToString(" "), text, mark)
    }
    SearchRow(
        lead = {
            val media = moment.media.firstOrNull()
            if (media != null) Thumbnail(media, urls, size = LEAD.value.toInt()) else Icon(AppIcons.Notes, contentDescription = null, tint = tokens.tx2)
        },
        onClick = onClick,
        modifier = modifier.sharedCard(moment.uid).testTag("moment_${moment.uid}"),
    ) {
        Text(
            titleText,
            style = AppTheme.typography.body,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            metaText,
            style = AppTheme.typography.caption,
            color = tokens.tx2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A day in its own year, for a date said without its year: the year's caption above it says that. */
fun ownYear(at: String): LocalDate = LocalDate.parse(at.take(10))

/** How wide what leads a result is: a Moment's photo, or an icon in the middle of the same room, so every result's words start on one edge. */
val LEAD = 56.dp

private val SEARCH_WHITESPACE = Regex("\\s+")

/**
 * A result, a row on the page: what leads it in [LEAD]'s room, its lines, and [trailing] at the
 * end; pressed, its wash reaches a little past the gutter.
 */
@Composable
fun SearchRow(
    lead: @Composable () -> Unit,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    trailing: @Composable ColumnScope.() -> Unit = {},
    lines: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier
            .then(if (onClick != null) Modifier.clickable(interactionSource = null, indication = ShapePressIndication(AppTheme.shapes.medium), onClick = onClick) else Modifier)
            .padding(vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        // As wide as a photo, but only as tall as what is in it, so a row of an icon stays a line's height.
        Box(Modifier.width(LEAD), contentAlignment = Alignment.Center) { lead() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs), content = lines)
        Column(horizontalAlignment = Alignment.End, content = trailing)
    }
}




/** The kinds that are no module's: everything, and the Moments. */
private const val KIND_ALL = "all"
private const val KIND_MOMENTS = "moments"

/** [words] from a little before where [text] first is, when that is further in than the start shows. */
private fun around(words: String, text: String): String {
    val at = words.indexOf(text, ignoreCase = true)
    return if (at <= LEAD_IN) words else "…" + words.substring(at - LEAD_IN / 2)
}

/** How far into the words [text] may first be before they're shown from just before it. */
private const val LEAD_IN = 24

/** [words] with every [text] in them, case aside, in [style]. */
fun marked(words: String, text: String, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    append(words)
    if (text.isEmpty()) return@buildAnnotatedString
    var from = 0
    while (true) {
        val at = words.indexOf(text, from, ignoreCase = true)
        if (at < 0) break
        addStyle(style, at, at + text.length)
        from = at + text.length
    }
}
