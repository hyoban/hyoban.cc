package cc.hyoban.moments.data.occasions

import cc.hyoban.moments.data.spec.entryPart
import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.data.spec.Visibility
import cc.hyoban.moments.data.spec.entryUid
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// The occasions (packages/data-spec's `occasion` part), each on an entry of the day it started: a
// birthday on the day of birth, an anniversary on the day the thing happened, a deadline on its
// own day. One that repeats comes round each year on that day of the calendar it follows, a lunar
// one on the lunar day its first day fell on; the rest are the one day. Read as far as the 纪念日
// page needs, and written back over the entry as it came, so what this version doesn't know stays.

/** How the years since the first day are said: as an age (26 岁), in years (1 周年), or not at all. */
enum class Count(val value: String) {
    NONE(""),
    AGE("age"),
    YEARS("years");

    companion object {
        fun of(value: String?): Count = entries.firstOrNull { it.value == value } ?: NONE
    }
}

/** A day of the lunar calendar: its month, the day of it, and whether the month is the leap one. */
data class LunarDay(val month: Int, val day: Int, val leap: Boolean)

/** The lunar calendar, as the phone's ICU has it; the tests give a made-up one. */
fun interface Lunar {
    fun of(day: LocalDate): LunarDay
}

data class Occasion(
    val entry: JsonObject,
    val name: String,
    /** The day it started: of birth, of the thing, or the one day. */
    val first: LocalDate,
    val repeat: Boolean,
    val lunar: Boolean,
    val count: Count,
    /** What the first day is called, like 提车日; the name when not given. */
    val firstLabel: String?,
    val note: String?,
    val private: Boolean,
) {
    val uid: String get() = entry.entryUid

    /** The lunar day the first day fell on, for one that follows the lunar calendar. */
    fun lunarDay(lunar: Lunar): LunarDay = lunar.of(first)

    /**
     * The day it next comes round, [today] or after: its first day while that is still to come,
     * the next Gregorian or lunar return of it, or null for a day that doesn't repeat and has passed.
     */
    fun next(today: LocalDate, lunar: Lunar): LocalDate? {
        if (!today.isAfter(first)) return first
        if (!repeat) return null
        if (!this.lunar) {
            val thisYear = sameDay(today.year)
            return if (!thisYear.isBefore(today)) thisYear else sameDay(today.year + 1)
        }
        // A lunar day comes round within a lunar year and its leap month, so by then one is found.
        val wanted = lunar.of(first)
        var day = today
        repeat(400) {
            if (lunar.of(day) == wanted) return day
            day = day.plusDays(1)
        }
        return null
    }

    /** The years from the first day to [on], as the calendar counts them: by the year alone. */
    fun years(on: LocalDate): Int = on.year - first.year

    /** The first day's own day in [year], the 29th of February falling back to the 28th. */
    private fun sameDay(year: Int): LocalDate = LocalDate.of(year, first.month, minOf(first.dayOfMonth, LocalDate.of(year, first.month, 1).lengthOfMonth()))
}

object Occasions {
    /** The occasions among [entries], the ones coming soonest first, then those that have passed. */
    fun of(entries: Collection<JsonObject>, today: LocalDate, lunar: Lunar): List<Occasion> =
        entries.mapNotNull(::occasion).sortedWith(
            compareBy<Occasion> { it.next(today, lunar) ?: LocalDate.MAX }.thenByDescending { it.first }.thenBy { it.name },
        )

    fun occasion(entry: JsonObject): Occasion? {
        val part = entry.entryPart("occasion") ?: return null
        return Occasion(
            entry = entry,
            name = part.text("name") ?: return null,
            first = LocalDate.parse(entry.text("at")?.take(10) ?: return null),
            repeat = part.text("repeat") == "year",
            lunar = part.text("calendar") == "lunar",
            count = Count.of(part.text("count")),
            firstLabel = part.text("firstLabel"),
            note = part.text("note"),
            private = Entries.isPrivate(entry),
        )
    }

    /** Days from [today] to [day]: 0 today, negative once passed. */
    fun daysUntil(today: LocalDate, day: LocalDate): Long = ChronoUnit.DAYS.between(today, day)

    /** An occasion as an entry: [base]'s, with what the page edits written over it; a new one gets its uid from its first day and name. */
    fun occasionEntry(base: JsonObject?, edit: OccasionEdit, now: String): JsonObject {
        val part = buildJsonObject {
            (base?.entryPart("occasion") ?: JsonObject(emptyMap())).forEach { (key, value) -> put(key, value) }
            put("v", 1)
            put("name", edit.name)
            if (edit.repeat) put("repeat", "year")
            if (edit.repeat && edit.lunar) put("calendar", "lunar")
            if (edit.repeat && edit.count != Count.NONE) put("count", edit.count.value)
            edit.firstLabel?.takeIf { edit.repeat && it.isNotBlank() }?.let { put("firstLabel", it) }
            edit.note?.takeIf { it.isNotBlank() }?.let { put("note", it) }
        }.withoutAbsent(
            "repeat".takeIf { !edit.repeat },
            "calendar".takeIf { !(edit.repeat && edit.lunar) },
            "count".takeIf { !edit.repeat || edit.count == Count.NONE },
            "firstLabel".takeIf { !edit.repeat || edit.firstLabel.isNullOrBlank() },
            "note".takeIf { edit.note.isNullOrBlank() },
        )
        val at = edit.first.toString()
        val uid = base?.entryUid ?: Entries.stableUlid(at, "occasion:${edit.name}:${System.nanoTime()}")
        return buildJsonObject {
            base?.forEach { (key, value) -> put(key, value) }
            put("uid", uid)
            put("at", at)
            put("parts", buildJsonObject {
                (base?.get("parts") as? JsonObject)?.forEach { (key, value) -> put(key, value) }
                put("occasion", part)
            })
            if (edit.private) put("visibility", Visibility.PRIVATE.value)
            if (base == null) put("createdAt", now)
            put("updatedAt", now)
        }.withoutAbsent("visibility".takeIf { !edit.private })
    }

    private fun JsonObject.withoutAbsent(vararg keys: String?): JsonObject = JsonObject(this - keys.filterNotNull().toSet())


    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

data class OccasionEdit(
    val name: String,
    val first: LocalDate,
    val repeat: Boolean,
    val lunar: Boolean,
    val count: Count,
    val firstLabel: String?,
    val note: String?,
    val private: Boolean,
)

/**
 * The Chinese lunar calendar from China's published tables for 1900–2100: per year, bits 0..5 are
 * Spring Festival's day offset from 1 January, bits 6..9 the leap month (0 when none), and bits
 * 10..22 each month's length in chronological order (0 for 29 days, 1 for 30).
 */
object ChineseLunar : Lunar {
    private val YEARS = intArrayOf(
        0x5b4a1e, 0x1d4831, 0x3a9426, 0x59295c, 0x192c2e, 0x2a6c22, 0x555918, 0x15a82b,
        0x2d6420, 0x5d4895, 0x1d4828, 0x6c959d, 0x2c9430, 0x292c24, 0x52ad59, 0x0ab42c,
        0x15ac21, 0x2da496, 0x36a429, 0x7649df, 0x3a4832, 0x349426, 0x69355b, 0x29582e,
        0x0ad823, 0x56d517, 0x1b502b, 0x3aa420, 0x7a4896, 0x3a4828, 0x34999d, 0x14ac2f,
        0x295c24, 0x4ad959, 0x2d682c, 0x1b5022, 0x3b24d7, 0x1d2429, 0x5a4dde, 0x2a4c31,
        0x14ac26, 0x296d9a, 0x2ab42d, 0x15a823, 0x6d5518, 0x2e902b, 0x2d2420, 0x6a4c95,
        0x2a5428, 0x54b5dc, 0x14d82f, 0x2ab424, 0x56a95a, 0x16c82c, 0x369421, 0x7528d7,
        0x35282a, 0x2a561e, 0x2a5c30, 0x155826, 0x2ad59b, 0x2b542d, 0x1b4823, 0x3a9518,
        0x3a942b, 0x192820, 0x325cd4, 0x2a6c27, 0x5569dd, 0x15a82f, 0x2da424, 0x5d495a,
        0x2d482d, 0x2c9421, 0x592d16, 0x292c29, 0x52ae1e, 0x0ab430, 0x15b425, 0x2da59b,
        0x36a42e, 0x364823, 0x749518, 0x34942b, 0x6936a0, 0x295832, 0x0ad827, 0x16d59c,
        0x1b542f, 0x3aa424, 0x7a495a, 0x3a482d, 0x349822, 0x2958d6, 0x295c28, 0x535a1e,
        0x0d6831, 0x1b5425, 0x5b255b, 0x1d242e, 0x1a4c23, 0x54ad17, 0x14ac2a, 0x296c1f,
        0x556895, 0x15a827, 0x6d55dc, 0x2e9030, 0x2d2425, 0x6a4d59, 0x2a542c, 0x14b421,
        0x2ab516, 0x2ad428, 0x56aa5e, 0x174831, 0x369426, 0x75299b, 0x35282e, 0x325423,
        0x54b918, 0x15582a, 0x2ad41f, 0x56c895, 0x1b4828, 0x3a959c, 0x1c942f, 0x192c24,
        0x325d59, 0x32ac2b, 0x156821, 0x2b58d6, 0x2da429, 0x5d4ade, 0x2d4831, 0x2c9426,
        0x692d9b, 0x292c2d, 0x12ac22, 0x156d57, 0x16b42a, 0x2da81f, 0x6d4895, 0x364828,
        0x7495dd, 0x34942f, 0x295424, 0x52b559, 0x12d82c, 0x16d420, 0x36a8d6, 0x3b2429,
        0x7a4a1f, 0x3a4831, 0x349826, 0x29599b, 0x295c2d, 0x135822, 0x1b5517, 0x1d542a,
        0x1d2420, 0x3a4cd4, 0x1a4c27, 0x54addc, 0x14ac2f, 0x296c23, 0x556959, 0x15a82c,
        0x2d9421, 0x5d2916, 0x2d2829, 0x6a561e, 0x2a5431, 0x14b425, 0x2ab59a, 0x2ad42d,
        0x16a823, 0x2e9517, 0x36942a, 0x352820, 0x7254d5, 0x325827, 0x6539dc, 0x15582f,
        0x2ad424, 0x56c959, 0x1b482c, 0x3a9421, 0x392917, 0x1a2c28, 0x325e1d, 0x12ac30,
        0x156c25, 0x2b599a, 0x2da82d, 0x1d4823, 0x5c9518, 0x2d142a, 0x2a2c1f, 0x526c94,
        0x12ac27,
    )

    override fun of(day: LocalDate): LunarDay {
        var year = day.year.coerceIn(1900, 2100)
        val doy = day.dayOfYear - 1
        var entry = YEARS[year - 1900]
        val cny = entry and 0x3f
        var offset = if (doy >= cny || year == 1900) {
            (doy - cny).coerceAtLeast(0)
        } else {
            year -= 1
            entry = YEARS[year - 1900]
            (LocalDate.of(year, 1, 1).lengthOfYear() - (entry and 0x3f)) + doy
        }
        val leap = (entry ushr 6) and 0xf
        val mask = entry ushr 10
        val months = if (leap == 0) 12 else 13
        for (i in 0 until months) {
            val length = 29 + ((mask ushr i) and 1)
            if (offset < length || i == months - 1) {
                val isLeap = leap > 0 && i == leap
                val month = if (leap > 0 && i >= leap) i else i + 1
                return LunarDay(month = month, day = (offset + 1).coerceAtMost(length), leap = isLeap)
            }
            offset -= length
        }
        error("Unreachable")
    }
}
