package cc.hyoban.moments.steps

import android.content.Context
import android.content.Intent
import android.health.connect.AggregateRecordsGroupedByPeriodResponse
import android.health.connect.AggregateRecordsRequest
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.LocalTimeRangeFilter
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.StepsRecord
import android.os.Build
import android.os.OutcomeReceiver
import android.util.Log
import androidx.annotation.RequiresApi
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.footprints.granted
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How reading the steps stands: whether Health Connect is there, what it allows, and the last read. */
data class StepsReading(
    val available: Boolean = false,
    /** Health Connect is there but too old to read from. */
    val outdated: Boolean = false,
    val allowed: Boolean = false,
    /** Whether days from more than 30 days before it was allowed can be read. */
    val history: Boolean = false,
    val reading: Boolean = false,
    val failed: Boolean = false,
)

/**
 * The phone's steps, read from the system's Health Connect service into [store]: each day's total
 * as Health Connect counts it across the apps writing there, and the records themselves, a span
 * each. Health Connect only answers while the app is on screen, so it is read as the app comes to
 * the front, not in the background.
 */
class HealthSteps(private val context: Context, private val store: StepsStore) {
    private val _state = MutableStateFlow(
        StepsReading(
            available = isSupported(context),
            allowed = allowed(context),
            history = historyAllowed(context),
        ),
    )
    val state = _state.asStateFlow()

    /** The days kept so far. */
    val days get() = store.days

    private val lock = Mutex()
    private var readAt = 0L

    /**
     * Reads the days since the last one kept, and the week before it again, as a watch may bring
     * its steps late; with [all], or nothing kept (no day, or none of the steps as written, as
     * right after those began to be kept), every day Health Connect still has. Unless [now], a
     * read within [RESTING_MS] of the last is left out.
     */
    suspend fun read(all: Boolean = false, now: Boolean = all) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                _state.update { it.copy(available = false) }
                return@withLock
            }
            val manager = context.getSystemService(HealthConnectManager::class.java)
            if (manager == null) {
                _state.update { it.copy(available = false) }
                return@withLock
            }
            try {
                val allowed = allowed(context)
                val history = historyAllowed(context)
                _state.update { it.copy(available = true, allowed = allowed, history = history) }
                if (!allowed) return@withLock
                if (!now && System.currentTimeMillis() - readAt < RESTING_MS) return@withLock
                _state.update { it.copy(reading = true, failed = false) }
                readApi34(manager, all)
                readAt = System.currentTimeMillis()
            } catch (error: Exception) {
                error.rethrowIfCancellation()
                Log.w("Steps", "Could not read the steps", error)
                _state.update { it.copy(failed = true) }
            } finally {
                _state.update { it.copy(reading = false) }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun readApi34(manager: HealthConnectManager, all: Boolean) {
        val today = LocalDate.now()
        val latest = store.days.value.keys.maxOrNull()?.let(LocalDate::parse)
        val from = (if (all || latest == null || !store.hasSpans()) earliest(manager) else latest.minusDays(RECOUNTED_DAYS)) ?: today
        val read = HashMap<String, Long>()
        var start = from
        val executor = Dispatchers.IO.asExecutor()
        // A year at a time, well within what one answer may hold.
        while (!start.isAfter(today)) {
            val end = minOf(start.plusYears(1), today.plusDays(1))
            val range = LocalTimeRangeFilter.Builder()
                .setStartTime(start.atStartOfDay())
                .setEndTime(end.atStartOfDay())
                .build()
            val request = AggregateRecordsRequest.Builder<Long>(range)
                .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL)
                .build()
            val days: List<AggregateRecordsGroupedByPeriodResponse<Long>> = suspendCancellableCoroutine { cont ->
                manager.aggregateGroupByPeriod(request, Period.ofDays(1), executor, cont.asOutcomeReceiver())
            }
            for (day in days) {
                day.get(StepsRecord.STEPS_COUNT_TOTAL)?.takeIf { it > 0 }?.let { total ->
                    read[day.startTime.toLocalDate().toString()] = total
                }
            }
            start = end
        }
        // The same days as they were written, a span at a time, a page at a time.
        val zone = ZoneId.systemDefault()
        val instantRange = TimeInstantRangeFilter.Builder()
            .setStartTime(from.atStartOfDay(zone).toInstant())
            .setEndTime(today.plusDays(1).atStartOfDay(zone).toInstant())
            .build()
        val spans = ArrayList<StepSpan>()
        var pageToken = -1L
        do {
            val builder = ReadRecordsRequestUsingFilters.Builder(StepsRecord::class.java)
                .setTimeRangeFilter(instantRange)
                .setPageSize(5000)
            if (pageToken != -1L) builder.setPageToken(pageToken)
            val page: ReadRecordsResponse<StepsRecord> = suspendCancellableCoroutine { cont ->
                manager.readRecords(builder.build(), executor, cont.asOutcomeReceiver())
            }
            page.records.mapTo(spans) { StepSpan(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.count) }
            pageToken = page.nextPageToken
        } while (pageToken != -1L)
        store.save(read)
        store.saveSpans(spans)
    }

    /** The day of the first steps Health Connect lets the app read, or null with none. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun earliest(manager: HealthConnectManager): LocalDate? {
        val request = ReadRecordsRequestUsingFilters.Builder(StepsRecord::class.java)
            .setTimeRangeFilter(
                TimeInstantRangeFilter.Builder()
                    .setStartTime(Instant.EPOCH)
                    .setEndTime(Instant.now())
                    .build(),
            )
            .setAscending(true)
            .setPageSize(1)
            .build()
        val page: ReadRecordsResponse<StepsRecord> = suspendCancellableCoroutine { cont ->
            manager.readRecords(request, Dispatchers.IO.asExecutor(), cont.asOutcomeReceiver())
        }
        return page.records.firstOrNull()?.let { it.startTime.atZone(it.startZoneOffset).toLocalDate() }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun <T> kotlinx.coroutines.CancellableContinuation<T>.asOutcomeReceiver(): OutcomeReceiver<T, HealthConnectException> =
        object : OutcomeReceiver<T, HealthConnectException> {
            override fun onResult(result: T) {
                if (isActive) resume(result)
            }

            override fun onError(error: HealthConnectException) {
                if (isActive) resumeWithException(error)
            }
        }

    companion object {
        @android.annotation.SuppressLint("InlinedApi")
        const val READ = HealthPermissions.READ_STEPS
        const val HISTORY = "android.permission.health.READ_HEALTH_DATA_HISTORY"

        /** What is asked for: the steps, and those from before it was allowed. */
        val permissions = arrayOf(READ, HISTORY)

        /** A week counted again at each read. */
        private const val RECOUNTED_DAYS = 7L
        private const val RESTING_MS = 10 * 60_000L

        private fun isSupported(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                context.getSystemService(HealthConnectManager::class.java) != null

        fun allowed(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && context.granted(READ)

        private fun historyAllowed(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM || context.granted(HISTORY)

        /** Health Connect's own page of what the app may read. */
        fun open(context: Context) {
            val manage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else null
            if (manage != null && runCatching { context.startActivity(manage) }.isSuccess) return
            runCatching {
                context.startActivity(
                    Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}
