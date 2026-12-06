package cc.hyoban.moments.steps

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.footprints.granted
import cc.hyoban.moments.steps.StepSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId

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
 * The phone's steps, read from Health Connect into [store]: each day's total as Health Connect
 * counts it across the apps writing there, and the records themselves, a span each. Health Connect only answers while the app is on
 * screen, so it is read as the app comes to the front, not in the background.
 */
class HealthSteps(private val context: Context, private val store: StepsStore) {
    private val _state = MutableStateFlow(HealthConnectClient.getSdkStatus(context).let { status ->
        StepsReading(available = status == HealthConnectClient.SDK_AVAILABLE, outdated = status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED, allowed = allowed(context))
    })
    val state = _state.asStateFlow()

    /** The days kept so far. */
    val days get() = store.days

    private val lock = Mutex()
    private var readAt = 0L

    private fun client(): HealthConnectClient? {
        val status = HealthConnectClient.getSdkStatus(context)
        _state.update { it.copy(available = status == HealthConnectClient.SDK_AVAILABLE, outdated = status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) }
        return if (status == HealthConnectClient.SDK_AVAILABLE) HealthConnectClient.getOrCreate(context) else null
    }

    /**
     * Reads the days since the last one kept, and the week before it again, as a watch may bring
     * its steps late; with [all], or nothing kept (no day, or none of the steps as written, as
     * right after those began to be kept), every day Health Connect still has. Unless [now], a
     * read within [RESTING_MS] of the last is left out.
     */
    suspend fun read(all: Boolean = false, now: Boolean = all) = lock.withLock {
        try {
            val client = client() ?: return@withLock
            val granted = client.permissionController.getGrantedPermissions()
            val allowed = READ in granted
            known = allowed
            _state.update { it.copy(allowed = allowed, history = HISTORY in granted) }
            if (!allowed) return@withLock
            if (!now && System.currentTimeMillis() - readAt < RESTING_MS) return@withLock
            _state.update { it.copy(reading = true, failed = false) }
            val today = LocalDate.now()
            val latest = store.days.value.keys.maxOrNull()?.let(LocalDate::parse)
            val from = (if (all || latest == null || withContext(Dispatchers.IO) { !store.hasSpans() }) earliest(client) else latest.minusDays(RECOUNTED_DAYS)) ?: today
            val read = HashMap<String, Long>()
            var start = from
            // A year at a time, well within what one answer may hold.
            while (!start.isAfter(today)) {
                val end = minOf(start.plusYears(1), today.plusDays(1))
                client.aggregateGroupByPeriod(
                    AggregateGroupByPeriodRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start.atStartOfDay(), end.atStartOfDay()), Period.ofDays(1)),
                ).forEach { day ->
                    day.result[StepsRecord.COUNT_TOTAL]?.takeIf { it > 0 }?.let { read[day.startTime.toLocalDate().toString()] = it }
                }
                start = end
            }
            // The same days as they were written, a span at a time, a page at a time.
            val spans = ArrayList<StepSpan>()
            var token: String? = null
            do {
                val page = client.readRecords(ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.between(from.atStartOfDay(), today.plusDays(1).atStartOfDay()), pageSize = 5000, pageToken = token))
                page.records.mapTo(spans) { StepSpan(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.count) }
                token = page.pageToken
            } while (!token.isNullOrEmpty())
            withContext(Dispatchers.IO) {
                store.save(read)
                store.saveSpans(spans)
            }
            readAt = System.currentTimeMillis()
        } catch (error: Exception) {
            error.rethrowIfCancellation()
            Log.w("Steps", "Could not read the steps", error)
            _state.update { it.copy(failed = true) }
        } finally {
            _state.update { it.copy(reading = false) }
        }
    }

    /** The day of the first steps Health Connect lets the app read, or null with none. */
    private suspend fun earliest(client: HealthConnectClient): LocalDate? =
        client.readRecords(ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.before(Instant.now()), ascendingOrder = true, pageSize = 1))
            .records.firstOrNull()?.let { it.startTime.atZone(it.startZoneOffset ?: ZoneId.systemDefault()).toLocalDate() }

    companion object {
        val READ = HealthPermission.getReadPermission(StepsRecord::class)
        const val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

        /** What is asked for: the steps, and those from before it was allowed. */
        val permissions = setOf(READ, HISTORY)

        /** A week counted again at each read. */
        private const val RECOUNTED_DAYS = 7L
        private const val RESTING_MS = 10 * 60_000L

        /** Whether the steps were allowed at the last read, for Android 13, whose Health Connect is an app that holds the permission itself. */
        @Volatile private var known = false

        fun allowed(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) context.granted(READ) else known

        /** Health Connect's own page of what the app may read. */
        fun open(context: Context) {
            runCatching { context.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
