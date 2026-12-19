package cc.hyoban.moments.data.transit

import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.data.spec.MomentRecord
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** A station a ride called at on its way (the spec's `via`), as its timetable names it. */
data class ViaStation(val name: String, val latitude: Double, val longitude: Double)

/**
 * The ride a record was reached by from the record before it (the spec's `transit` part), beside
 * its `reachedBy`: its number, who runs it, when it was due to leave and arrive, how far, and the
 * stations it called at on the way, which a train's line runs through.
 */
data class Transit(
    val number: String? = null,
    val operator: String? = null,
    val departs: String? = null,
    val arrives: String? = null,
    val distanceKm: Int? = null,
    val via: List<ViaStation> = emptyList(),
) {
    val isEmpty: Boolean get() = this == Transit()

    /** When it left and arrived, in epoch milliseconds; null without a departure. */
    val window: Pair<Long, Long?>? get() = millisOf(departs)?.let { it to millisOf(arrives) }

    /** How many days after the day it left it arrived, each time on its own calendar; null without both. */
    val daysLater: Int? get() {
        val left = dateOf(departs) ?: return null
        val came = dateOf(arrives) ?: return null
        return ChronoUnit.DAYS.between(left, came).toInt()
    }

    /** As the spec keeps it, null when it says nothing. */
    fun part(): JsonObject? = if (isEmpty) null else buildJsonObject {
        put("v", 1)
        number?.let { put("number", it) }
        operator?.let { put("operator", it) }
        departs?.let { put("departs", it) }
        arrives?.let { put("arrives", it) }
        distanceKm?.let { put("distanceKm", it) }
        if (via.isNotEmpty()) {
            putJsonArray("via") {
                for (station in via) addJsonObject {
                    put("name", station.name)
                    put("latitude", station.latitude)
                    put("longitude", station.longitude)
                }
            }
        }
    }

    companion object {
        /**
         * Which of a run of records in order were recorded on board a ride, by index, as
         * `@hyoban/trip-map`'s `buildTrip` takes them: each with its time to the minute ([times],
         * null for a day alone) and the ride that reached it ([rides]). What lies strictly between a ride's
         * departure and its arrival (else the record it reached) going back from that record was on
         * board; a ride needs a record before them all, where it left.
         */
        fun onBoard(times: List<Long?>, rides: List<Pair<Long, Long?>?>): Set<Int> {
            val board = mutableSetOf<Int>()
            rides.forEachIndexed { to, ride ->
                val start = ride?.first ?: return@forEachIndexed
                val end = ride.second ?: times[to] ?: return@forEachIndexed
                if (end <= start) return@forEachIndexed
                var from = to - 1
                val inside = mutableListOf<Int>()
                while (from >= 0 && from !in board) {
                    val time = times[from]
                    // At the gate when it left or arrived is not on board.
                    if (time == null || time <= start || time >= end) break
                    inside += from
                    from--
                }
                if (from >= 0) board += inside
            }
            return board
        }

        /** A stamp's epoch milliseconds, or null for none or a day alone. */
        fun millisOf(stamp: String?): Long? = stamp?.takeIf { it.length > 10 }?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

        /** The part as this app reads it, or null for none. */
        fun of(part: JsonObject?): Transit? {
            if (part == null) return null
            val text = { key: String -> (part[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            return Transit(
                number = text("number"),
                operator = text("operator"),
                departs = text("departs"),
                arrives = text("arrives"),
                distanceKm = (part["distanceKm"] as? JsonPrimitive)?.doubleOrNull?.roundToInt(),
                via = (part["via"] as? JsonArray).orEmpty().mapNotNull { item ->
                    val station = item as? JsonObject ?: return@mapNotNull null
                    val name = (station["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val latitude = (station["latitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                    val longitude = (station["longitude"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                    ViaStation(name, latitude, longitude)
                },
            ).takeUnless { it.isEmpty }
        }

        /**
         * The times typed as `HH:mm` on the day of [at] (a record's time with its offset): arriving that
         * day, leaving [days] days before it, or a day earlier still when that would be after the
         * arrival. Null for one not typed or not a time.
         */
        fun times(at: OffsetDateTime, departs: String, arrives: String, days: Int = 0): Pair<String?, String?> {
            val leave = clock(departs)
            val come = clock(arrives)
            val arrival = come?.let { at.with(it).withSecond(0).withNano(0) }
            val departure = leave?.let { at.with(it).withSecond(0).withNano(0).minusDays(days.toLong()) }?.let { if (arrival != null && it.isAfter(arrival)) it.minusDays(1) else it }
            return departure?.format(STAMP) to arrival?.format(STAMP)
        }

        /** A stamp's time of day as typed, `HH:mm`, or empty. */
        fun clockOf(stamp: String?): String = stamp?.let { runCatching { OffsetDateTime.parse(it).toLocalTime().format(CLOCK) }.getOrNull() }.orEmpty()

        private fun dateOf(stamp: String?) = stamp?.takeIf { it.length > 10 }?.let { runCatching { OffsetDateTime.parse(it).toLocalDate() }.getOrNull() }

        private fun clock(typed: String): LocalTime? = runCatching { LocalTime.parse(typed.trim(), CLOCK) }.getOrNull()

        private val CLOCK = DateTimeFormatter.ofPattern("H:mm")
        private val STAMP = DateTimeFormatter.ISO_OFFSET_DATE_TIME
    }
}

/** The ride a Moment carries among its other parts. */
val MomentRecord.ride: Transit? get() = Transit.of((extra[Entries.OTHER_PARTS] as? JsonObject)?.get("transit") as? JsonObject)

/**
 * The Moment carrying [ride] among its other parts in place of the one it had, or none for null. A
 * ride given without stations keeps those of the one it replaces while its number stays the same:
 * they are that train's, and no editor shows them.
 */
fun MomentRecord.withRide(ride: Transit?): MomentRecord {
    val was = this.ride
    val whole = if (ride != null && ride.via.isEmpty() && was != null && was.number != null && was.number == ride.number) ride.copy(via = was.via) else ride
    val others = ((extra[Entries.OTHER_PARTS] as? JsonObject) ?: emptyMap()) - "transit"
    val part = whole?.part()
    val kept = if (part != null) others + ("transit" to part) else others
    val extra = if (kept.isEmpty()) extra - Entries.OTHER_PARTS else extra + (Entries.OTHER_PARTS to JsonObject(kept))
    return copy(extra = JsonObject(extra))
}
