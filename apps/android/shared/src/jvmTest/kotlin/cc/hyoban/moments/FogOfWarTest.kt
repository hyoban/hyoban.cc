package cc.hyoban.moments

import cc.hyoban.moments.ui.map.FogOfWar
import cc.hyoban.moments.ui.map.buildFogOfWar
import cc.hyoban.moments.ui.map.bundledFogGeoJsonBytes
import cc.hyoban.moments.ui.map.parseAttributionHtml
import cc.hyoban.moments.ui.map.parseFogRegions
import cc.hyoban.moments.ui.map.readBundledFogRegions
import androidx.compose.ui.text.LinkAnnotation
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A city is lit by a place inside it, as on the site's map; the rest of the world never is. */
class FogOfWarTest {
    private fun square(west: Int, south: Int, east: Int, north: Int) =
        "[[$west,$south],[$east,$south],[$east,$north],[$west,$north],[$west,$south]]"

    private val regions = parseFogRegions(
        """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","properties":{"id":"320100","name":"南京市"},
           "geometry":{"type":"Polygon","coordinates":[${square(0, 0, 10, 10)},${square(4, 4, 6, 6)}]}},
          {"type":"Feature","properties":{"id":"320200","name":"无锡市"},
           "geometry":{"type":"MultiPolygon","coordinates":[[${square(10, 0, 20, 10)}],[${square(30, 0, 31, 1)}]]}},
          {"type":"Feature","properties":{"id":"340100","name":"合肥市"},
           "geometry":{"type":"Polygon","coordinates":[${square(0, 10, 10, 20)}]}},
          {"type":"Feature","properties":{"fogged":true,"id":"outside","name":""},
           "geometry":{"type":"Polygon","coordinates":[${square(-180, -85, 180, 85)}]}}
        ]}
        """,
    )

    @Test
    fun `a place lights the city it is in, once however many are there`() {
        assertEquals(
            FogOfWar(listOf("320100", "320200"), cities = 2, provinces = 1, weights = mapOf("320100" to 2, "320200" to 1)),
            buildFogOfWar(regions, listOf(2.0 to 2.0, 3.0 to 3.0, 30.5 to 0.5)),
        )
    }

    @Test
    fun `a city holds the weight of every place in it`() {
        assertEquals(
            mapOf("320100" to 7, "320200" to 1),
            buildFogOfWar(regions, listOf(2.0 to 2.0, 8.0 to 8.0, 12.0 to 2.0), listOf(3, 4, 1)).weights,
        )
    }

    @Test
    fun `a place just off a city lights it, one far off or in a hole nothing`() {
        assertEquals(listOf("320100"), buildFogOfWar(regions, listOf(-0.05 to 3.0)).lit)
        assertEquals(emptyList(), buildFogOfWar(regions, listOf(5.0 to 5.0, 50.0 to 50.0)).lit)
    }

    @Test
    fun `cities in two provinces count two`() {
        assertEquals(2, buildFogOfWar(regions, listOf(1.0 to 1.0, 1.0 to 11.0)).provinces)
    }

    @Test
    fun `the site's cities light Nanjing`() {
        val file = File("../../web/src/data/boundaries/cities.json")
        assertTrue(file.isFile, "the site's boundaries are at ${file.absolutePath}")
        val fog = buildFogOfWar(parseFogRegions(file.readText()), listOf(118.7969 to 32.0603))
        assertEquals(listOf("320100"), fog.lit)
        assertTrue(parseFogRegions(file.readText()).any { it.fogged })

        val packed = readBundledFogRegions()
        val original = parseFogRegions(file.readText())
        assertEquals(original.map { it.id }, packed.map { it.id })
        assertEquals(listOf("320100"), buildFogOfWar(packed, listOf(118.7969 to 32.0603)).lit)
        val reconstructed = parseFogRegions(bundledFogGeoJsonBytes().decodeToString())
        assertEquals(original.size, reconstructed.size)
        assertEquals(listOf("320100"), buildFogOfWar(reconstructed, listOf(118.7969 to 32.0603)).lit)
    }

    @Test
    fun `attribution links keep labels entities and urls`() {
        val parsed = parseAttributionHtml(
            """<a href="https://openfreemap.org" target="_blank">OpenFreeMap</a> <a href="https://www.openmaptiles.org/">&copy; OpenMapTiles</a> Data from <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>""",
        )
        assertEquals("OpenFreeMap © OpenMapTiles Data from OpenStreetMap", parsed.text)
        val urls = parsed.getLinkAnnotations(0, parsed.length).map { (it.item as LinkAnnotation.Url).url }
        assertEquals(
            listOf(
                "https://openfreemap.org",
                "https://www.openmaptiles.org/",
                "https://www.openstreetmap.org/copyright",
            ),
            urls,
        )
    }
}
