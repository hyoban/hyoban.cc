package cc.hyoban.moments.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import cc.hyoban.moments.R
import cc.hyoban.moments.container
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.DEEP_LINK_SCHEME
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.SegmentedListItem
import cc.hyoban.moments.ui.design.Text as AppText
import cc.hyoban.moments.ui.settings.SegmentedGroup
import cc.hyoban.moments.ui.settings.segmentColors
import cc.hyoban.moments.ui.theme.MomentsTheme
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// The heatmap widget: a square a day, as deep as that day's Moments, spending or footprints,
// the weeks across as wide as the widget is, a year by months when it is large and a row of
// days when it is a strip. The squares are drawn as masks the theme's colours tint, so they
// turn light or dark with the system as the words do.

class HeatmapWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        app.container.scope.launch {
            try {
                for (id in appWidgetIds) updateHeatmapWidget(app, appWidgetManager, id)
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
                updateHeatmapWidget(app, appWidgetManager, appWidgetId)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        heatmapPrefs(context).edit {
            for (id in appWidgetIds) {
                remove("source.$id")
                File(context.filesDir, "datastore/appWidget-$id.preferences_pb").delete()
            }
        }
    }
}

private fun heatmapPrefs(context: Context) = context.getSharedPreferences("widget-heatmap", Context.MODE_PRIVATE)

private fun readHeatmapSource(context: Context, widgetId: Int): HeatSource {
    val prefs = heatmapPrefs(context)
    val stored = prefs.getString("source.$widgetId", null)
    if (stored != null) return HeatSource.of(stored)
    // Preserve any source chosen before Glance's PreferencesDataStore was retired.
    val legacyFile = File(context.filesDir, "datastore/appWidget-$widgetId.preferences_pb")
    if (legacyFile.isFile) {
        val raw = runCatching { legacyFile.readBytes().decodeToString() }.getOrNull().orEmpty()
        val migrated = HeatSource.all.firstOrNull { it.key != MomentsHeat.key && raw.contains(it.key) }
            ?: HeatSource.all.firstOrNull { raw.contains(it.key) }
        if (migrated != null) {
            prefs.edit { putString("source.$widgetId", migrated.key) }
            runCatching { legacyFile.delete() }
            return migrated
        }
    }
    return MomentsHeat
}

private fun writeHeatmapSource(context: Context, widgetId: Int, source: HeatSource) {
    heatmapPrefs(context).edit { putString("source.$widgetId", source.key) }
}

internal suspend fun updateAllHeatmaps(context: Context, manager: AppWidgetManager) {
    val ids = manager.getAppWidgetIds(ComponentName(context, HeatmapWidgetReceiver::class.java))
    for (id in ids) updateHeatmapWidget(context, manager, id)
}

internal suspend fun updateHeatmapWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
    val source = readHeatmapSource(context, widgetId)
    val today = LocalDate.now()
    val sizes = widgetSizesOf(manager.getAppWidgetOptions(widgetId))
    // Read only as far back as the widget's sizes reach, the footprints being the slow ones.
    val from = sizes.minOf { layoutFor(it, today).grid.start }
    val days = heatDays(context, source, from, today)
    val choose = chooseSourceIntent(context, widgetId)
    val viewsBySize = sizes.associate { size ->
        SizeF(size.width.value, size.height.value) to buildHeatCardViews(context, size, source, days, today, choose)
    }
    val views = if (viewsBySize.size == 1) viewsBySize.values.single() else RemoteViews(viewsBySize)
    manager.updateAppWidget(widgetId, views)
}

internal suspend fun buildHeatmapPreview(context: Context): RemoteViews {
    val today = LocalDate.now()
    val days = heatDays(context, MomentsHeat, layoutFor(WIDE, today).grid.start, today)
    return buildHeatCardViews(context, WIDE, MomentsHeat, days, today, choose = null)
}

private fun widgetSizesOf(options: Bundle?): List<DpSize> {
    if (options != null) {
        val reported: List<SizeF>? =
            options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
        val valid = reported.orEmpty()
            .filter { it.width > 0f && it.height > 0f }
            .map { DpSize(it.width.dp, it.height.dp) }
            .distinct()
        if (valid.isNotEmpty()) return valid
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        val pair = listOf(DpSize(minW.dp, maxH.dp), DpSize(maxW.dp, minH.dp))
            .filter { it.width.value > 0f && it.height.value > 0f }
            .distinct()
        if (pair.isNotEmpty()) return pair
    }
    return listOf(DpSize(220.dp, 220.dp))
}

/** What each day from [from] through [to] had of [source]. */
private suspend fun heatDays(context: Context, source: HeatSource, from: LocalDate, to: LocalDate): Map<LocalDate, Double> =
    source.days(context, from, to)

/** The Moments the public sees that happened, plans aside, each day's count. */
object MomentsHeat : HeatSource {
    override val key = "moments"
    override val link = "moments"
    override val icon get() = AppIcons.Pen

    override fun name(context: Context): String = context.getString(R.string.widget_heatmap_moments)

    @Composable override fun title(): String = androidx.compose.ui.res.stringResource(R.string.widget_heatmap_moments)

    @Composable override fun note(): String = stringResource(Res.string.widget_heatmap_moments_note)

    override suspend fun days(context: Context, from: LocalDate, to: LocalDate): Map<LocalDate, Double> =
        shown(container(context)).lived
            .mapNotNull { runCatching { LocalDate.parse(it.dateKey) }.getOrNull() }
            .filter { it in from..to }
            .groupingBy { it }.eachCount()
            .mapValues { it.value.toDouble() }
}

/** Where the widget puts its squares at [size]: a row of days, the weeks, or a year by months. */
private data class HeatLayout(val shape: Shape, val grid: HeatGrid, val padding: Dp, val gridWidth: Dp, val gridHeight: Dp) {
    enum class Shape { STRIP, WEEKS, YEAR }
}

private fun layoutFor(size: DpSize, today: LocalDate): HeatLayout {
    val (width, height) = size
    return when {
        height < 100.dp -> {
            val padding = Space.l
            val gridWidth = width - padding * 2 - STRIP_WORDS - Space.l
            val weeks = (((gridWidth + GAP) / (STRIP_CELL + GAP)).toInt() / 7).coerceIn(1, 5)
            HeatLayout(HeatLayout.Shape.STRIP, dayRow(today, weeks * 7), padding, gridWidth, height - padding * 2)
        }
        width >= 200.dp && height >= 200.dp -> {
            val padding = Space.xl
            HeatLayout(HeatLayout.Shape.YEAR, monthGrid(today), padding, width - padding * 2, height - padding * 2 - HEADER - Space.m)
        }
        else -> {
            val padding = Space.l
            val gridWidth = width - padding * 2
            val gridHeight = height - padding * 2 - HEADER - Space.s
            val cell = ((gridHeight - GAP * 6) / 7).coerceAtLeast(4.dp)
            val weeks = ((gridWidth + GAP) / (cell + GAP)).toInt().coerceIn(4, 53)
            HeatLayout(HeatLayout.Shape.WEEKS, weekGrid(today, weeks), padding, gridWidth, gridHeight)
        }
    }
}

private fun buildHeatCardViews(
    context: Context,
    size: DpSize,
    source: HeatSource,
    days: Map<LocalDate, Double>,
    today: LocalDate,
    choose: PendingIntent?,
): RemoteViews {
    val layout = layoutFor(size, today)
    val grid = layout.grid
    val shown = grid.cells.associate { it.date to (days[it.date] ?: 0.0) }
    val level = heatLevels(shown.values)
    val pictures = drawHeat(context, layout, level, shown)
    val name = source.name(context)
    val range = when (layout.shape) {
        HeatLayout.Shape.YEAR -> textOf(Res.string.widget_heatmap_year)
        else -> ((grid.end.toEpochDay() - grid.start.toEpochDay()) / 7 + 1).toInt().let { pluralTextOf(Res.plurals.widget_heatmap_weeks, it, it) }
    }
    val amount = source.amount(shown.values)
    val summary = textOf(Res.string.widget_heatmap_summary, range, amount)
    val density = context.resources.displayMetrics.density
    val padPx = (layout.padding.value * density).roundToInt()

    val layoutRes = if (layout.shape == HeatLayout.Shape.STRIP) R.layout.widget_heatmap_strip else R.layout.widget_heatmap_card
    return RemoteViews(context.packageName, layoutRes).apply {
        if (layout.shape == HeatLayout.Shape.STRIP) {
            setViewPadding(android.R.id.background, padPx, 0, padPx, 0)
        } else {
            setViewPadding(android.R.id.background, padPx, padPx, padPx, padPx)
            val topPx = ((if (layout.shape == HeatLayout.Shape.YEAR) Space.m else Space.s).value * density).roundToInt()
            setViewPadding(R.id.widget_heat_grid, 0, topPx, 0, 0)
        }
        setTextViewText(R.id.widget_heat_name, name)
        setTextViewText(R.id.widget_heat_summary, summary)
        if (choose != null) {
            setViewVisibility(R.id.widget_heat_caret, View.VISIBLE)
            setOnClickPendingIntent(R.id.widget_heat_name_row, choose)
        } else {
            setViewVisibility(R.id.widget_heat_caret, View.GONE)
        }
        setImageViewBitmap(R.id.widget_heat_empty, pictures.empty)
        setImageViewBitmap(R.id.widget_heat_filled, pictures.filled)
        if (pictures.labels != null) {
            setViewVisibility(R.id.widget_heat_labels, View.VISIBLE)
            setImageViewBitmap(R.id.widget_heat_labels, pictures.labels)
        } else {
            setViewVisibility(R.id.widget_heat_labels, View.GONE)
        }
        setOnClickPendingIntent(android.R.id.background, openIntent(context, source.link))
    }
}

/** Opens the page that chooses what widget [widgetId] shows, each widget's its own. */
private fun chooseSourceIntent(context: Context, widgetId: Int): PendingIntent =
    PendingIntent.getActivity(
        context,
        widgetId,
        Intent(context, HeatmapSettingsActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            // Told apart by its data, so each widget's tap carries its own id.
            .setData("$DEEP_LINK_SCHEME://heatmap-widget/$widgetId".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

private class HeatPictures(val empty: Bitmap, val filled: Bitmap, val labels: Bitmap?)

/**
 * The squares as three masks of one size, white at the opacity each is to be drawn at: the
 * grid laid into [HeatLayout.gridWidth] by [HeatLayout.gridHeight], square but for a year's,
 * whose months are as tall as the space allows, up to half again as wide.
 */
private fun drawHeat(context: Context, layout: HeatLayout, level: (Double) -> Int, shown: Map<LocalDate, Double>): HeatPictures {
    val density = context.resources.displayMetrics.density
    val grid = layout.grid
    val gap = GAP.value * density
    val gutter = if (layout.shape == HeatLayout.Shape.YEAR) YEAR_GUTTER.value * density else 0f
    val areaWidth = layout.gridWidth.value.coerceAtLeast(1f) * density
    val areaHeight = layout.gridHeight.value.coerceAtLeast(1f) * density
    var cellWidth = (areaWidth - gutter - gap * (grid.columns - 1)) / grid.columns
    var cellHeight = (areaHeight - gap * (grid.rows - 1)) / grid.rows
    if (layout.shape == HeatLayout.Shape.YEAR) cellHeight = cellHeight.coerceAtMost(cellWidth * 1.5f)
    else cellWidth.coerceAtMost(cellHeight).let { cellWidth = it; cellHeight = it }
    cellWidth = cellWidth.coerceAtLeast(1f)
    cellHeight = cellHeight.coerceAtLeast(1f)
    val width = (gutter + cellWidth * grid.columns + gap * (grid.columns - 1)).toInt().coerceAtLeast(1)
    val height = (cellHeight * grid.rows + gap * (grid.rows - 1)).toInt().coerceAtLeast(1)
    val empty = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
    val filled = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
    val radius = minOf(2 * density, cellWidth / 3, cellHeight / 3)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val emptyCanvas = Canvas(empty)
    val filledCanvas = Canvas(filled)
    for (cell in grid.cells) {
        val left = gutter + cell.column * (cellWidth + gap)
        val top = cell.row * (cellHeight + gap)
        val rect = RectF(left, top, left + cellWidth, top + cellHeight)
        val step = level(shown[cell.date] ?: 0.0)
        paint.alpha = if (step == 0) 255 else (HEAT_ALPHA[step] * 255).toInt()
        (if (step == 0) emptyCanvas else filledCanvas).drawRoundRect(rect, radius, radius, paint)
    }
    val labels = if (layout.shape == HeatLayout.Shape.YEAR) {
        Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8).also { bitmap ->
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * density * context.resources.configuration.fontScale }
            val canvas = Canvas(bitmap)
            val first = grid.start
            for (row in 0 until grid.rows) {
                val month = first.plusMonths(row.toLong()).monthValue
                // Every third month named, the first row always.
                if (row % 3 != 0) continue
                val baseline = row * (cellHeight + gap) + (cellHeight - text.ascent() - text.descent()) / 2
                canvas.drawText("$month", 0f, baseline, text)
            }
        }
    } else null
    return HeatPictures(empty, filled, labels)
}

private val GAP = 3.dp
private val HEADER = 20.dp
private val STRIP_WORDS = 72.dp
private val STRIP_CELL = 10.dp
private val YEAR_GUTTER = 18.dp

/**
 * Chooses what a heatmap widget shows, when it is added and when its name is tapped (or the
 * launcher sets it up again): a tap on one shows it and closes the page; closed without one,
 * it keeps what it had.
 */
class HeatmapSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        // Closed without choosing, a widget being added is added all the same, showing Moments.
        setResult(RESULT_OK, result)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val initial = readHeatmapSource(this, widgetId)
        setContent {
            MomentsTheme {
                var chosen by remember { mutableStateOf<HeatSource?>(initial) }
                val scope = rememberCoroutineScope()
                HeatmapSettings(chosen, onBack = ::finish) { source ->
                    chosen = source
                    writeHeatmapSource(this@HeatmapSettingsActivity, widgetId, source)
                    scope.launch {
                        updateHeatmapWidget(this@HeatmapSettingsActivity, AppWidgetManager.getInstance(this@HeatmapSettingsActivity), widgetId)
                        finish()
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapSettings(chosen: HeatSource?, onBack: () -> Unit, onChoose: (HeatSource) -> Unit) {
    SubPage(
        androidx.compose.ui.res.stringResource(R.string.widget_heatmap_name),
        onBack,
        Modifier.background(AppColors.page),
        close = true,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = LocalTopClearance.current)
                .navigationBarsPadding()
                .padding(bottom = Space.xl),
        ) {
            SegmentedGroup(
                stringResource(Res.string.widget_heatmap_show),
                null,
                HeatSource.all.map { source ->
                    { shapes ->
                        val icon = source.icon
                        val title = source.title()
                        val supporting = source.note()
                        val selected = source == chosen
                        SegmentedListItem(
                            onClick = { onChoose(source) },
                            shapes = shapes,
                            colors = segmentColors(),
                            leadingContent = { Icon(icon, contentDescription = null) },
                            supportingContent = { AppText(supporting) },
                            trailingContent = if (selected) ({ Icon(AppIcons.Check, contentDescription = null, tint = tokens.accent) }) else null,
                            modifier = Modifier.semantics {
                                role = Role.RadioButton
                                this.selected = selected
                            }.testTag("heatmap_${source.key}"),
                        ) { AppText(title) }
                    }
                },
            )
        }
    }
}
