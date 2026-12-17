package cc.hyoban.moments.data.local

import cc.hyoban.moments.core.Lzma
import cc.hyoban.moments.core.VarintReader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Maps in China, Amap's and Tencent's among them, give their points in GCJ-02, WGS 84
// shifted by a few hundred metres in a way the law keeps and everyone has since written
// down. The records and the map are in WGS 84, so a point from them is shifted back before
// it is kept. They shift only the mainland, Hong Kong and Macau; Taiwan and the rest of the
// world they give in WGS 84.

/**
 * Whether a point is where GCJ-02 shifts it: in the mainland, Hong Kong or Macau, or within
 * [AREA_MARGIN_METRES] of their coasts and borders, a pier or a boat off the shore. The
 * area is the city outlines' (scripts/generate-city-boundaries.mjs), a resource of its own.
 */
fun inChina(fix: Fix): Boolean = GcjArea.holds(fix)

/** A WGS 84 point as a map in China would give it. */
fun wgsToGcj(fix: Fix): Fix = if (inChina(fix)) shifted(fix) else fix

/** A GCJ-02 point back in WGS 84, to well within a metre: the shift undone by iterating on it. */
fun gcjToWgs(fix: Fix): Fix {
    if (!inChina(fix)) return fix
    var guess = fix
    repeat(10) {
        val there = shifted(guess)
        val dLat = there.latitude - fix.latitude
        val dLon = there.longitude - fix.longitude
        guess = Fix(guess.latitude - dLat, guess.longitude - dLon)
        if (abs(dLat) < 1e-9 && abs(dLon) < 1e-9) return guess
    }
    return guess
}

private fun shifted(fix: Fix): Fix {
    val (dLat, dLon) = shift(fix.latitude, fix.longitude)
    return Fix(fix.latitude + dLat, fix.longitude + dLon)
}

/** How far GCJ-02 moves a point, in degrees of latitude and of longitude. */
private fun shift(latitude: Double, longitude: Double): Pair<Double, Double> {
    val x = longitude - 105.0
    val y = latitude - 35.0
    var dLat = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x)) +
        (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0 +
        (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0 +
        (160.0 * sin(y / 12.0 * PI) + 320 * sin(y * PI / 30.0)) * 2.0 / 3.0
    var dLon = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x)) +
        (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0 +
        (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0 +
        (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
    val radians = latitude / 180.0 * PI
    val magic = 1 - ECCENTRICITY * sin(radians) * sin(radians)
    val root = sqrt(magic)
    dLat = (dLat * 180.0) / ((SEMI_MAJOR * (1 - ECCENTRICITY)) / (magic * root) * PI)
    dLon = (dLon * 180.0) / (SEMI_MAJOR / root * cos(radians) * PI)
    return dLat to dLon
}

/** Krasovsky 1940, the ellipsoid GCJ-02 is worked on. */
private const val SEMI_MAJOR = 6378245.0
private const val ECCENTRICITY = 0.00669342162296594323

/** How far off the area's edge a point is still in it, in metres: its outline is a kilometre coarse, and a coast has piers. */
private const val AREA_MARGIN_METRES = 5_000.0

/** Metres in a degree of latitude, near enough for a margin. */
private const val METRES_PER_DEGREE = 111_320.0

/**
 * The mainland, Hong Kong and Macau as one coarse outline, in WGS 84: its polygons, each
 * rings of longitude, latitude pairs, outer ring first, with the box round each.
 */
private object GcjArea {
    private class Polygon(val rings: List<DoubleArray>, val west: Double, val south: Double, val east: Double, val north: Double)

    private val polygons: List<Polygon> by lazy {
        val bytes = Lzma.readResource(GcjArea::class.java, "/gcj-area.bin")
            ?: error("gcj-area.bin is missing from the app's resources")
        val input = VarintReader(bytes)
        var px = 0
        var py = 0
        List(input.uvar()) {
            val rings = List(input.uvar()) {
                val count = input.uvar()
                DoubleArray(count * 2).also { flat ->
                    for (i in 0 until count) {
                        px += input.svar()
                        py += input.svar()
                        flat[i * 2] = px / 10_000.0
                        flat[i * 2 + 1] = py / 10_000.0
                    }
                }
            }
            val outer = rings.first()
            var west = Double.POSITIVE_INFINITY
            var south = Double.POSITIVE_INFINITY
            var east = Double.NEGATIVE_INFINITY
            var north = Double.NEGATIVE_INFINITY
            for (i in outer.indices step 2) {
                val x = outer[i]
                val y = outer[i + 1]
                if (x < west) west = x
                if (x > east) east = x
                if (y < south) south = y
                if (y > north) north = y
            }
            Polygon(rings, west, south, east, north)
        }
    }

    fun holds(fix: Fix): Boolean {
        val x = fix.longitude
        val y = fix.latitude
        val marginY = AREA_MARGIN_METRES / METRES_PER_DEGREE
        val marginX = marginY / cos(y / 180.0 * PI).coerceAtLeast(0.01)
        val near = polygons.filter { x in it.west - marginX..it.east + marginX && y in it.south - marginY..it.north + marginY }
        if (near.any { polygon -> polygon.rings.first().contains(x, y) && polygon.rings.drop(1).none { it.contains(x, y) } }) return true
        return near.any { polygon -> polygon.rings.any { it.within(x, y, marginX, marginY) } }
    }

    /** Inside the ring, by a ray cast east. */
    private fun DoubleArray.contains(x: Double, y: Double): Boolean {
        var inside = false
        var j = size - 2
        for (i in indices step 2) {
            val xi = this[i]
            val yi = this[i + 1]
            val xj = this[j]
            val yj = this[j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Within the margin of one of the ring's edges, measured in the margin's units each way. */
    private fun DoubleArray.within(x: Double, y: Double, marginX: Double, marginY: Double): Boolean {
        val px = x / marginX
        val py = y / marginY
        for (i in 0 until size - 2 step 2) {
            val x1 = this[i] / marginX
            val y1 = this[i + 1] / marginY
            val x2 = this[i + 2] / marginX
            val y2 = this[i + 3] / marginY
            val dx = x2 - x1
            val dy = y2 - y1
            val length = dx * dx + dy * dy
            val t = if (length == 0.0) 0.0 else (((px - x1) * dx + (py - y1) * dy) / length).coerceIn(0.0, 1.0)
            val ex = px - (x1 + t * dx)
            val ey = py - (y1 + t * dy)
            if (ex * ex + ey * ey <= 1.0) return true
        }
        return false
    }
}
