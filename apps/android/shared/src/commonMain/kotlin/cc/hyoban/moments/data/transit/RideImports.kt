package cc.hyoban.moments.data.transit

import cc.hyoban.moments.data.ai.ReadRide
import cc.hyoban.moments.data.local.Found
import cc.hyoban.moments.data.spec.PlaceKind
import cc.hyoban.moments.data.trips.Way
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.trips.Ride
import java.time.OffsetDateTime
import java.time.ZoneId

// What 从截图识别 makes of a ride read off a screenshot before the owner checks it: its times on
// the device's clock, whether it is already recorded, and which known place each end is.

/**
 * When [ride] was due to leave and arrive, in [zone]: on its day, arriving its days later, or the
 * day after when it would otherwise arrive before it left. Null for either the screenshot didn't show.
 */
fun rideTimes(ride: ReadRide, zone: ZoneId): Pair<OffsetDateTime?, OffsetDateTime?> {
    val day = ride.date ?: return null to null
    val leaves = ride.departs?.let { day.atTime(it).atZone(zone).toOffsetDateTime() }
    val arrives = ride.arrives?.let { day.plusDays(ride.daysLater.toLong()).atTime(it).atZone(zone).toOffsetDateTime() }
        ?.let { if (leaves != null && !it.isAfter(leaves)) it.plusDays(1) else it }
    return leaves to arrives
}

/** A ride already recorded that a ride read is: its number as recorded, none when it has none. */
data class RecordedRide(val number: String?)

/**
 * The ride among [rides] that one read as [number], leaving at [leaves] and arriving at [arrives], is
 * already: one that left and arrived at those very minutes, whatever its number (a number typed
 * wrong is still the ride), else one of that number that left the same day. None for neither.
 */
fun recordedRide(number: String?, leaves: OffsetDateTime?, arrives: OffsetDateTime?, rides: List<Ride>): RecordedRide? {
    val left = leaves?.toInstant()?.toEpochMilli()
    val came = arrives?.toInstant()?.toEpochMilli()
    if (left != null && came != null) {
        rides.firstOrNull { ride ->
            val transit = ride.to.transit
            Transit.millisOf(transit?.departs ?: ride.from.at) == left && Transit.millisOf(transit?.arrives ?: ride.to.at) == came
        }?.let { return RecordedRide(it.to.transit?.number) }
    }
    val day = leaves?.toLocalDate()?.toString()
    if (number == null || day == null) return null
    return rides.firstOrNull { ride ->
        val transit = ride.to.transit
        transit?.number.equals(number, ignoreCase = true) && (transit?.departs ?: ride.from.at).take(10) == day
    }?.let { RecordedRide(it.to.transit?.number) }
}

/** An airport's terminal at the end of a place's name: T2, T2航站楼, 2号航站楼, 航站楼. */
private val TERMINAL = Regex("""\s*(?:(?:[Tt]\d+|\d+号)?航站楼|[Tt]\d+)$""")

/** What a station's or airport's name says of where it is, its terminal and a closing 站 left out. */
private fun placeKey(name: String): String = name.trim().replace(TERMINAL, "").trim().removeSuffix("站")

/**
 * The id of the known place called [name]: by that very name; else a station by its name with or
 * without 站 (a known 合肥南 for 合肥南站), or an airport by its name with or without a terminal (a
 * known 成都双流国际机场T2航站楼 for 成都双流国际机场), the one of [terminal] (like `T2`) where it has
 * several. None when no place, or more than one with nothing to choose between them, is called so.
 */
fun knownPlaceNamed(name: String, places: Map<String, Place>, terminal: String? = null): String? {
    val wanted = name.trim()
    places.entries.filter { it.value.name.trim() == wanted }.singleOrNull()?.let { return it.key }
    val key = placeKey(wanted)
    if (key.isEmpty()) return null
    val alike = places.entries.filter { placeKey(it.value.name) == key }
    alike.singleOrNull()?.let { return it.key }
    val number = terminal?.filter(Char::isDigit)?.takeIf { it.isNotEmpty() } ?: return null
    val atTerminal = Regex("""(?:[Tt]$number|(?<!\d)${number}号)(?:航站楼)?$""")
    return alike.filter { atTerminal.containsMatchIn(it.value.name.trim()) }.singleOrNull()?.key
}

/**
 * Whether [found] is where a ride by [way] leaves or arrives: an airport for a flight, a railway
 * station for a train. By the kind AMap or Tencent give it, else by OpenStreetMap's tags from
 * Photon, else, with neither, by its name; never a metro or bus station of the same name.
 */
fun servesRide(found: Found, way: Way): Boolean {
    val plane = way == Way.PLANE
    found.placeKind?.let { return it == if (plane) PlaceKind.AIRPORT else PlaceKind.STATION }
    if (found.kind != null) return if (plane) {
        found.kind == "aeroway" && found.type in setOf("aerodrome", "terminal")
    } else {
        found.kind == "railway" && found.type in setOf("station", "halt")
    }
    val name = found.name
    return if (plane) "机场" in name || "Airport" in name else name.endsWith("站") && listOf("地铁", "公交", "汽车", "客运").none { it in name }
}
