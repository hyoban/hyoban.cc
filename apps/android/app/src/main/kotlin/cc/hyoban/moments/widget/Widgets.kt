package cc.hyoban.moments.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import cc.hyoban.moments.BuildConfig
import cc.hyoban.moments.LinkActivity
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.R
import cc.hyoban.moments.container
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.store.Shown
import cc.hyoban.moments.data.store.shown
import cc.hyoban.moments.data.trips.countOf
import cc.hyoban.moments.data.trips.coversOf
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.DEEP_LINK_SCHEME
import cc.hyoban.moments.ui.components.readStill
import cc.hyoban.moments.ui.format.daysBetween
import cc.hyoban.moments.ui.format.formatDate
import cc.hyoban.moments.ui.format.formatRange
import cc.hyoban.moments.ui.theme.Space
import coil3.toBitmap
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// The home screen's widgets: a public Moment from an earlier year and a public trip (the
// heatmap is in HeatmapWidget.kt). Each is a photo with its words over a shade at the bottom,
// and opens its page in the app when tapped. They read the copy on the phone, so they
// draw without a network, and are drawn again after each sync and every few hours.

class MemoryWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        app.container.scope.launch {
            try {
                updateMemoryWidgets(app, appWidgetManager, appWidgetIds)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        val pending = goAsync()
        val app = context.applicationContext
        app.container.scope.launch {
            try {
                updateMemoryWidgets(app, appWidgetManager, intArrayOf(appWidgetId))
            } finally {
                pending.finish()
            }
        }
    }
}

class TripWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        app.container.scope.launch {
            try {
                updateTripWidgets(app, appWidgetManager, appWidgetIds)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        val pending = goAsync()
        val app = context.applicationContext
        app.container.scope.launch {
            try {
                updateTripWidgets(app, appWidgetManager, intArrayOf(appWidgetId))
            } finally {
                pending.finish()
            }
        }
    }
}

private suspend fun updateMemoryWidgets(context: Context, manager: AppWidgetManager, ids: IntArray) {
    if (ids.isEmpty()) return
    val views = buildResponsiveCard(context, memoryCard(context))
    for (id in ids) manager.updateAppWidget(id, views)
}

private suspend fun updateTripWidgets(context: Context, manager: AppWidgetManager, ids: IntArray) {
    if (ids.isEmpty()) return
    val views = buildResponsiveCard(context, tripCard(context))
    for (id in ids) manager.updateAppWidget(id, views)
}

private suspend fun memoryCard(context: Context): Card {
    val container = container(context)
    val history = history(context, "memory")
    val (memory, next) = memoryFor(public(container).lived, LocalDate.now(), history) { container.mediaUrls.still(it, PHOTO_WIDTH) != null }
        ?: return Card.Empty(textOf(Res.string.widget_memory_empty))
    keep(context, "memory", history, next)
    val moment = memory.moment
    val places = container.repository.places.value
    val words = moment.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    val where = moment.places.mapNotNull { places[it]?.name }.joinToString(" ").ifEmpty { null }

    return Card.Photo(
        photo = photo(context, container, memory.media),
        eyebrow = memory.yearsAgo?.let { pluralTextOf(Res.plurals.widget_years_ago, it, it) }
            // With its year always: a memory from this year still says which.
            ?: formatDate(moment.dateKey, today = LocalDate.MIN),
        title = words ?: where ?: formatDate(moment.dateKey),
        subtitle = if (words != null) where else null,
        link = "moment/${moment.uid}",
        text = moment.text.trim().ifEmpty { null },
    )
}

private suspend fun tripCard(context: Context): Card {
    val container = container(context)
    val today = LocalDate.now()
    val (moments, trips) = public(container)
    val history = history(context, "trip")
    val (trip, phase, next) = tripFor(trips, today, history) ?: return Card.Empty(textOf(Res.string.empty_trips))
    keep(context, "trip", history, next)
    val total = daysBetween(trip.start, trip.end)
    val when_ = when (phase) {
        TripPhase.ONGOING -> textOf(Res.string.trip_day, daysBetween(trip.start, today.toString())) + " " +
            pluralTextOf(Res.plurals.count_days_total, total, total)
        TripPhase.UPCOMING -> (daysBetween(today.toString(), trip.start) - 1).let { pluralTextOf(Res.plurals.widget_trip_in_days, it, it) }
        TripPhase.PAST -> formatRange(trip.start, trip.end, today)
    }
    val count = countOf(trip, moments, trips)
    val cover = coversOf(trip, moments, trips, limit = 1).firstOrNull()

    return Card.Photo(
        photo = cover?.let { photo(context, container, it) },
        eyebrow = when_,
        title = trip.title,
        subtitle = if (count > 0) pluralTextOf(Res.plurals.count_moments, count, count) else null,
        link = "trip/${trip.id}",
    )
}

object Widgets {
    /** The widgets whose picker preview the system has taken this run. */
    private val previewsSet = HashSet<Class<*>>()

    /**
     * Draws every widget on the home screen again from the copy on the phone, and, once a
     * run on Android 15 and later, gives the widget picker a preview of each as it is now.
     */
    suspend fun update(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        updateMemoryWidgets(app, manager, manager.getAppWidgetIds(ComponentName(app, MemoryWidgetReceiver::class.java)))
        updateTripWidgets(app, manager, manager.getAppWidgetIds(ComponentName(app, TripWidgetReceiver::class.java)))
        updateAllHeatmaps(app, manager)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val entries: List<Pair<Class<*>, suspend () -> RemoteViews>> = listOf(
                MemoryWidgetReceiver::class.java to { buildResponsiveCard(app, memoryCard(app)) },
                TripWidgetReceiver::class.java to { buildResponsiveCard(app, tripCard(app)) },
                HeatmapWidgetReceiver::class.java to { buildHeatmapPreview(app) },
            )
            // The system allows only a few a day; one turned down is tried again at the next update.
            for ((cls, buildPreview) in entries) {
                if (cls in previewsSet) continue
                val ok = runCatching {
                    manager.setWidgetPreview(
                        ComponentName(app, cls),
                        AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
                        buildPreview(),
                    )
                }.onFailure { Log.w("Moments", "Widget preview for ${cls.simpleName} not set", it) }
                    .getOrDefault(false)
                if (ok) previewsSet += cls
                Log.i("Moments", "Widget preview for ${cls.simpleName}: $ok")
            }
        }
    }
}

/** What a widget shows: a photo with its words, or a line saying there is nothing yet. */
private sealed interface Card {
    /** [text], the Moment's words whole, is what a large widget shows in place of [title]. */
    data class Photo(val photo: Bitmap?, val eyebrow: String, val title: String, val subtitle: String?, val link: String, val text: String? = null) : Card
    data class Empty(val message: String) : Card
}

// The sizes a widget is laid out for, as ColorOS's cards come: a row (4×1), a square
// (2×2), a wide card (4×2) and a large one (4×4). The launcher takes the largest that fits.
private val STRIP = SizeF(160f, 50f)
private val SMALL = SizeF(110f, 110f)
internal val WIDE = DpSize(220.dp, 100.dp)
private val WIDE_SIZE = SizeF(220f, 100f)
private val LARGE = SizeF(220f, 220f)

private fun buildResponsiveCard(context: Context, card: Card): RemoteViews {
    if (card is Card.Empty) return emptyCardViews(context, card.message)
    val photoCard = card as Card.Photo
    return RemoteViews(
        mapOf(
            STRIP to stripCardViews(context, photoCard),
            SMALL to overlayCardViews(context, photoCard, large = false),
            WIDE_SIZE to if (photoCard.photo != null) wideCardViews(context, photoCard) else overlayCardViews(context, photoCard, large = false),
            LARGE to overlayCardViews(context, photoCard, large = true),
        ),
    )
}

private fun emptyCardViews(context: Context, message: String): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_empty).apply {
        setTextViewText(R.id.widget_empty_text, message)
        setOnClickPendingIntent(android.R.id.background, openIntent(context, "moments"))
    }

/** The photo filling the card, the words over a shade at its foot; a large card gives the words more room. */
private fun overlayCardViews(context: Context, card: Card.Photo, large: Boolean): RemoteViews {
    val onPhoto = card.photo != null
    val layoutId = if (onPhoto) R.layout.widget_card_overlay else R.layout.widget_card_overlay_plain
    val padPx = ((if (large) Space.xl else Space.l).value * context.resources.displayMetrics.density).roundToInt()
    return RemoteViews(context.packageName, layoutId).apply {
        if (onPhoto) setImageViewBitmap(R.id.widget_photo, card.photo)
        setViewPadding(R.id.widget_words, padPx, padPx, padPx, padPx)
        setTextViewText(R.id.widget_eyebrow, card.eyebrow)
        setTextViewTextSize(R.id.widget_eyebrow, TypedValue.COMPLEX_UNIT_SP, if (large) 14f else 12f)
        val shownTitle = if (large) card.text ?: card.title else card.title
        setTextViewText(R.id.widget_title, shownTitle)
        setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, if (large) 16f else 14f)
        setInt(R.id.widget_title, "setMaxLines", if (large) 4 else 2)
        if (card.subtitle != null) {
            setViewVisibility(R.id.widget_subtitle, View.VISIBLE)
            setTextViewText(R.id.widget_subtitle, card.subtitle)
            setTextViewTextSize(R.id.widget_subtitle, TypedValue.COMPLEX_UNIT_SP, if (large) 14f else 12f)
        } else {
            setViewVisibility(R.id.widget_subtitle, View.GONE)
        }
        setOnClickPendingIntent(android.R.id.background, openIntent(context, card.link))
    }
}

/** The photo down the start half, the words beside it on the card's surface. */
private fun wideCardViews(context: Context, card: Card.Photo): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_card_wide).apply {
        setImageViewBitmap(R.id.widget_photo, card.photo)
        setTextViewText(R.id.widget_eyebrow, card.eyebrow)
        setTextViewText(R.id.widget_title, card.text ?: card.title)
        if (card.subtitle != null) {
            setViewVisibility(R.id.widget_subtitle, View.VISIBLE)
            setTextViewText(R.id.widget_subtitle, card.subtitle)
        } else {
            setViewVisibility(R.id.widget_subtitle, View.GONE)
        }
        setOnClickPendingIntent(android.R.id.background, openIntent(context, card.link))
    }

/** One row: a square of the photo, then when and what on a single line each. */
private fun stripCardViews(context: Context, card: Card.Photo): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_card_strip).apply {
        if (card.photo != null) {
            setViewVisibility(R.id.widget_photo, View.VISIBLE)
            setImageViewBitmap(R.id.widget_photo, card.photo)
        } else {
            setViewVisibility(R.id.widget_photo, View.GONE)
        }
        setTextViewText(R.id.widget_eyebrow, card.eyebrow)
        setTextViewText(R.id.widget_title, card.title)
        setOnClickPendingIntent(android.R.id.background, openIntent(context, card.link))
    }

/** Opens a page of the app by its link, as `moments://moment/{uid}`. */
internal fun openIntent(context: Context, link: String): PendingIntent =
    PendingIntent.getActivity(
        context,
        link.hashCode(),
        Intent(Intent.ACTION_VIEW, "$DEEP_LINK_SCHEME://$link".toUri())
            .setClassName(BuildConfig.APPLICATION_ID, LinkActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

/** The app's container, its copy of the records read before anything is picked from it. */
internal suspend fun container(context: Context): PhoneContainer =
    context.applicationContext.container.also { it.repository.loaded.first { loaded -> loaded } }

/** The Moments and trips the heatmap counts: all of them, or in demo mode only the public's. */
internal fun shown(container: PhoneContainer): Shown {
    val repository = container.repository
    return shown(repository.moments.value, repository.trips.value, container.settings.demo, repository::isTripPrivate)
}

/**
 * The Moments and trips the photo widgets may show: only what the public sees, demo mode or not,
 * as a home screen is seen by others too.
 */
private fun public(container: PhoneContainer): Shown {
    val repository = container.repository
    return shown(repository.moments.value, repository.trips.value, demo = true, repository::isTripPrivate)
}

private fun widgetPrefs(context: Context) = context.getSharedPreferences("widget-picks", Context.MODE_PRIVATE)

/** What the [widget] showed on earlier days. */
private fun history(context: Context, widget: String): PickHistory = widgetPrefs(context).run {
    PickHistory(getString("$widget.day", null), getString("$widget.id", null), getStringSet("$widget.seen", null).orEmpty())
}

private fun keep(context: Context, widget: String, old: PickHistory, new: PickHistory) {
    if (new != old) widgetPrefs(context).edit {
        putString("$widget.day", new.day).putString("$widget.id", new.id).putStringSet("$widget.seen", new.seen)
    }
}

/** A media item's still, from Coil's cache when it has it, small enough for a widget to carry. */
private suspend fun photo(context: Context, container: PhoneContainer, media: MomentMedia): Bitmap? =
    container.mediaUrls.readStill(context, media, PHOTO_WIDTH)?.toBitmap()

private const val PHOTO_WIDTH = 720
