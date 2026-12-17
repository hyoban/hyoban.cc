package cc.hyoban.moments.ui.map

import cc.hyoban.moments.core.Lzma
import cc.hyoban.moments.core.VarintReader
import java.io.ByteArrayOutputStream
import java.io.Reader
import kotlin.math.sqrt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The map's fog of war, as the site's (packages/trip-map/src/fog-of-war.ts): every city
// under it but those a Moment was written in. The cities are the site's file, shipped as
// an asset, each a region with an id, and one `fogged`, the rest of the world, never lit;
// the map draws the fog as the regions not lit, so only which ids are lit is worked out
// here. A place on no city, on the coast the boundaries were simplified past, lights the
// nearest within reach.

/** The cities, served to MapLibre from the app's packed topology resource. */
const val FOG_REGIONS_URI = "here://cities.json"
private const val FOG_REGIONS_RESOURCE = "/cities.bin"

/** How far, in degrees, a place on no city may be from the nearest one's edge: about 10 km. */
private const val REACH = 0.1

/** A ring of points, flat: longitude, latitude, longitude, latitude… */
private typealias Ring = DoubleArray

/**
 * A region to light: its id, the first two digits its province's, its city's [name], and its
 * polygons, each an outer ring then its holes. Its middle, [cx] and [cy], is where the fog's sweep
 * reaches it.
 */
class FogRegion(
    val id: String,
    val fogged: Boolean,
    val polygons: List<List<Ring>>,
    cx: Double? = null,
    cy: Double? = null,
    val name: String? = null,
) {
    /** West, south, east and north. */
    val bounds: DoubleArray = DoubleArray(4).apply {
        this[0] = Double.POSITIVE_INFINITY
        this[1] = Double.POSITIVE_INFINITY
        this[2] = Double.NEGATIVE_INFINITY
        this[3] = Double.NEGATIVE_INFINITY
        for (polygon in polygons) {
            val outer = polygon.firstOrNull() ?: continue
            for (index in outer.indices step 2) {
                this[0] = minOf(this[0], outer[index])
                this[1] = minOf(this[1], outer[index + 1])
                this[2] = maxOf(this[2], outer[index])
                this[3] = maxOf(this[3], outer[index + 1])
            }
        }
    }

    val cx: Double = cx ?: ((bounds[0] + bounds[2]) / 2)
    val cy: Double = cy ?: ((bounds[1] + bounds[3]) / 2)
}

/** The cities lit, by id, and how many cities and provinces they make. */
data class FogOfWar(
    val lit: List<String>,
    val cities: Int,
    val provinces: Int,
    /** How much each city lit holds: the places' weights in it, as how many Moments were written there. */
    val weights: Map<String, Int> = emptyMap(),
)

/** The regions of the site's GeoJSON collection. */
fun parseFogRegions(text: String): List<FogRegion> {
    val features = Json.parseToJsonElement(text).jsonObject["features"]?.jsonArray ?: return emptyList()
    return features.map { item ->
        val obj = item.jsonObject
        val props = obj["properties"]?.jsonObject
        val geom = obj.getValue("geometry").jsonObject
        val coords = geom.getValue("coordinates").jsonArray
        val multi = geom["type"]?.jsonPrimitive?.content == "MultiPolygon"
        val polys = if (multi) coords.map { it.jsonArray } else listOf(coords)
        FogRegion(
            id = props?.get("id")?.jsonPrimitive?.content.orEmpty(),
            fogged = props?.get("fogged")?.jsonPrimitive?.booleanOrNull == true,
            polygons = polys.map { poly ->
                poly.map { ringEl ->
                    val pts = ringEl.jsonArray
                    DoubleArray(pts.size * 2).also { flat ->
                        for (i in pts.indices) {
                            val pt = pts[i].jsonArray
                            flat[i * 2] = pt[0].jsonPrimitive.double
                            flat[i * 2 + 1] = pt[1].jsonPrimitive.double
                        }
                    }
                }
            },
            cx = props?.get("cx")?.jsonPrimitive?.doubleOrNull,
            cy = props?.get("cy")?.jsonPrimitive?.doubleOrNull,
            name = props?.get("name")?.jsonPrimitive?.content,
        )
    }
}

fun parseFogRegions(source: Reader): List<FogRegion> = parseFogRegions(source.readText())

private fun readFogBinaryBytes(): ByteArray =
    checkNotNull(Lzma.readResource(FogRegion::class.java, FOG_REGIONS_RESOURCE)) {
        "$FOG_REGIONS_RESOURCE is missing from the app's resources"
    }

/** Reads the bundled shared-arc binary topology directly into flat [FogRegion] rings. */
fun readBundledFogRegions(bytes: ByteArray = readFogBinaryBytes()): List<FogRegion> {
    val input = VarintReader(bytes)
    val arcCount = input.uvar()
    val arcsX = Array(arcCount) { IntArray(0) }
    val arcsY = Array(arcCount) { IntArray(0) }
    var px = 0
    var py = 0
    for (i in 0 until arcCount) {
        val len = input.uvar()
        val xs = IntArray(len)
        val ys = IntArray(len)
        for (j in 0 until len) {
            px += input.svar()
            py += input.svar()
            xs[j] = px
            ys[j] = py
        }
        arcsX[i] = xs
        arcsY[i] = ys
    }
    val featureCount = input.uvar()
    var prevArc = 0
    return List(featureCount) {
        val flags = input.uvar()
        val id = input.utf8()
        val hasName = (flags and 8) != 0
        val name = if (hasName) input.utf8() else null
        val cx = if ((flags and 4) != 0) input.svar() / 10_000.0 else null
        val cy = if ((flags and 4) != 0) input.svar() / 10_000.0 else null
        val polyCount = input.uvar()
        val polygons = List(polyCount) {
            val ringCount = input.uvar()
            List(ringCount) {
                val segCount = input.uvar()
                val arcRefs = IntArray(segCount)
                var vertexCount = 1
                for (s in 0 until segCount) {
                    prevArc += input.svar()
                    arcRefs[s] = prevArc
                    val idx = if (prevArc >= 0) prevArc else prevArc.inv()
                    vertexCount += arcsX[idx].size - 1
                }
                val ring = DoubleArray(vertexCount * 2)
                var out = 0
                for (s in 0 until segCount) {
                    val ref = arcRefs[s]
                    if (ref >= 0) {
                        val xs = arcsX[ref]
                        val ys = arcsY[ref]
                        val limit = if (s == segCount - 1) xs.size else xs.size - 1
                        for (k in 0 until limit) {
                            ring[out++] = xs[k] / 10_000.0
                            ring[out++] = ys[k] / 10_000.0
                        }
                    } else {
                        val idx = ref.inv()
                        val xs = arcsX[idx]
                        val ys = arcsY[idx]
                        val end = if (s == segCount - 1) 0 else 1
                        for (k in xs.size - 1 downTo end) {
                            ring[out++] = xs[k] / 10_000.0
                            ring[out++] = ys[k] / 10_000.0
                        }
                    }
                }
                ring
            }
        }
        FogRegion(id = id, fogged = (flags and 2) != 0, polygons = polygons, cx = cx, cy = cy, name = name)
    }
}

/** Reconstructs the exact UTF-8 GeoJSON FeatureCollection bytes from [FOG_REGIONS_RESOURCE] for MapLibre. */
fun bundledFogGeoJsonBytes(bytes: ByteArray = readFogBinaryBytes()): ByteArray {
    val input = VarintReader(bytes)
    val arcCount = input.uvar()
    val arcsX = Array(arcCount) { IntArray(0) }
    val arcsY = Array(arcCount) { IntArray(0) }
    var px = 0
    var py = 0
    for (i in 0 until arcCount) {
        val len = input.uvar()
        val xs = IntArray(len)
        val ys = IntArray(len)
        for (j in 0 until len) {
            px += input.svar()
            py += input.svar()
            xs[j] = px
            ys[j] = py
        }
        arcsX[i] = xs
        arcsY[i] = ys
    }
    val out = GeoJsonByteWriter(1_800_000)
    out.ascii("{\"type\":\"FeatureCollection\",\"features\":[")
    val featureCount = input.uvar()
    var prevArc = 0
    for (f in 0 until featureCount) {
        if (f > 0) out.byte(','.code)
        val flags = input.uvar()
        val isMulti = (flags and 1) != 0
        val fogged = (flags and 2) != 0
        val hasCenter = (flags and 4) != 0
        val hasName = (flags and 8) != 0
        val id = input.utf8()
        val name = if (hasName) input.utf8() else null
        val cx = if (hasCenter) input.svar() else 0
        val cy = if (hasCenter) input.svar() else 0
        out.ascii("{\"type\":\"Feature\",\"properties\":{\"id\":")
        out.jsonString(id)
        if (name != null) {
            out.ascii(",\"name\":")
            out.jsonString(name)
        }
        if (fogged) out.ascii(",\"fogged\":true")
        if (hasCenter) {
            out.ascii(",\"cx\":")
            out.scaled4(cx)
            out.ascii(",\"cy\":")
            out.scaled4(cy)
        }
        out.ascii(if (isMulti) "},\"geometry\":{\"type\":\"MultiPolygon\",\"coordinates\":[" else "},\"geometry\":{\"type\":\"Polygon\",\"coordinates\":")
        val polyCount = input.uvar()
        for (p in 0 until polyCount) {
            if (p > 0) out.byte(','.code)
            out.byte('['.code)
            val ringCount = input.uvar()
            for (r in 0 until ringCount) {
                if (r > 0) out.byte(','.code)
                out.byte('['.code)
                val segCount = input.uvar()
                var firstPt = true
                for (s in 0 until segCount) {
                    prevArc += input.svar()
                    val ref = prevArc
                    if (ref >= 0) {
                        val xs = arcsX[ref]
                        val ys = arcsY[ref]
                        val limit = if (s == segCount - 1) xs.size else xs.size - 1
                        for (k in 0 until limit) {
                            if (!firstPt) out.byte(','.code)
                            firstPt = false
                            out.point4(xs[k], ys[k])
                        }
                    } else {
                        val idx = ref.inv()
                        val xs = arcsX[idx]
                        val ys = arcsY[idx]
                        val end = if (s == segCount - 1) 0 else 1
                        for (k in xs.size - 1 downTo end) {
                            if (!firstPt) out.byte(','.code)
                            firstPt = false
                            out.point4(xs[k], ys[k])
                        }
                    }
                }
                out.byte(']'.code)
            }
            out.byte(']'.code)
        }
        if (isMulti) out.ascii("]}}") else out.ascii("}}")
    }
    out.ascii("]}")
    return out.toByteArray()
}

private class GeoJsonByteWriter(initialCapacity: Int) : ByteArrayOutputStream(initialCapacity) {
    private val numBuf = ByteArray(16)

    fun byte(b: Int) = write(b)

    fun ascii(s: String) {
        for (i in s.indices) write(s[i].code)
    }

    fun jsonString(s: String) {
        write('"'.code)
        val utf8 = s.encodeToByteArray()
        for (b in utf8) {
            when (val c = b.toInt() and 0xff) {
                '"'.code -> { write('\\'.code); write('"'.code) }
                '\\'.code -> { write('\\'.code); write('\\'.code) }
                else -> write(c)
            }
        }
        write('"'.code)
    }

    fun point4(x: Int, y: Int) {
        write('['.code)
        scaled4(x)
        write(','.code)
        scaled4(y)
        write(']'.code)
    }

    fun scaled4(value: Int) {
        var v = value
        if (v < 0) {
            write('-'.code)
            v = -v
        }
        val whole = v / 10_000
        var frac = v % 10_000
        writeInt(whole)
        if (frac != 0) {
            write('.'.code)
            var div = 1_000
            while (frac != 0) {
                val digit = frac / div
                write('0'.code + digit)
                frac %= div
                div /= 10
            }
        }
    }

    private fun writeInt(n: Int) {
        if (n == 0) {
            write('0'.code)
            return
        }
        var v = n
        var len = 0
        while (v > 0) {
            numBuf[len++] = ('0'.code + (v % 10)).toByte()
            v /= 10
        }
        for (i in len - 1 downTo 0) write(numBuf[i].toInt())
    }
}

/**
 * The regions holding any of [places], as `(longitude, latitude)`, and how much each holds: the
 * [weights] of its places, in their order, 1 each without them.
 */
fun buildFogOfWar(
    regions: List<FogRegion>,
    places: Iterable<Pair<Double, Double>>,
    weights: Iterable<Int>? = null,
): FogOfWar {
    val candidates = regions.filterNot { it.fogged }
    val lit = sortedMapOf<String, Int>()
    val weighed = places.zip(weights ?: places.map { 1 })
    for ((place, weight) in weighed) {
        val (x, y) = place
        regionAt(candidates, x, y)?.let { lit[it.id] = (lit[it.id] ?: 0) + weight }
    }
    return FogOfWar(lit.keys.toList(), lit.size, lit.keys.map { it.take(2) }.toSet().size, lit.toMap())
}

/** The city of [regions] at a longitude [x] and latitude [y], or the nearest within reach, never the rest of the world. */
fun regionAt(regions: List<FogRegion>, x: Double, y: Double): FogRegion? =
    regions.firstOrNull { region ->
        val b = region.bounds
        !region.fogged && x >= b[0] && x <= b[2] && y >= b[1] && y <= b[3] && region.contains(x, y)
    } ?: nearest(regions, x, y)

/** Inside one of the region's polygons: inside its outer ring and none of its holes. */
private fun FogRegion.contains(x: Double, y: Double) = polygons.any { polygon ->
    val outer = polygon.firstOrNull() ?: return@any false
    outer.contains(x, y) && polygon.drop(1).none { it.contains(x, y) }
}

/** Even-odd: whether a ray east from the point crosses the ring an odd number of times. */
private fun Ring.contains(x: Double, y: Double): Boolean {
    var inside = false
    var previous = size - 2
    for (index in indices step 2) {
        val x1 = this[index]
        val y1 = this[index + 1]
        val x2 = this[previous]
        val y2 = this[previous + 1]
        if ((y1 > y) != (y2 > y) && x < (x2 - x1) * (y - y1) / (y2 - y1) + x1) inside = !inside
        previous = index
    }
    return inside
}

/** The region with an edge nearest the point, within [REACH] of it. */
private fun nearest(regions: List<FogRegion>, x: Double, y: Double): FogRegion? {
    var nearest: FogRegion? = null
    var best = REACH
    var bestSq = best * best
    for (region in regions) {
        if (region.fogged) continue
        val b = region.bounds
        if (x < b[0] - best || x > b[2] + best || y < b[1] - best || y > b[3] + best) continue
        for (polygon in region.polygons) {
            for (ring in polygon) {
                for (index in 2 until ring.size step 2) {
                    val distSq = segmentDistanceSq(x, y, ring[index - 2], ring[index - 1], ring[index], ring[index + 1])
                    if (distSq < bestSq) {
                        bestSq = distSq
                        best = sqrt(distSq)
                        nearest = region
                    }
                }
            }
        }
    }
    return nearest
}

private fun segmentDistanceSq(x: Double, y: Double, x1: Double, y1: Double, x2: Double, y2: Double): Double {
    val dx = x2 - x1
    val dy = y2 - y1
    val length = dx * dx + dy * dy
    val t = if (length == 0.0) 0.0 else (((x - x1) * dx + (y - y1) * dy) / length).coerceIn(0.0, 1.0)
    val px = x - (x1 + t * dx)
    val py = y - (y1 + t * dy)
    return px * px + py * py
}
