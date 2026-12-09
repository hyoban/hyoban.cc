package cc.hyoban.moments

import cc.hyoban.moments.data.trips.MetroLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A metro ride's way along its tracks, as the site's `routeMetro` finds it (metro.test.mjs). */
class MetroLinesTest {
    // The site's made-up network: line 1 west to east, line 2 crossing it at Cross and
    // branching at North, and another city's station of the same name.
    private val lines = MetroLines.parse(
        """{"lines":[
            {"city":"Town","ref":"1","stops":[["West",0],["Cross",2],["East",4]],"line":[120,31,120.1,31,120.2,31,120.3,31.02,120.4,31]},
            {"city":"Town","ref":"2","stops":[["South",0],["Cross",1],["North",2]],"line":[120.2,30.9,120.2,31.001,120.2,31.1]},
            {"city":"Town","ref":"2","stops":[["North",0],["Branch",1]],"line":[120.2,31.1,120.3,31.1]},
            {"city":"Elsewhere","ref":"9","stops":[["Cross",0],["Far",1]],"line":[120.2,31,121,31]}
        ]}""",
    )

    @Test
    fun `a ride on one line follows its track between the two stations, either way`() {
        assertEquals(
            listOf(120.0 to 31.0, 120.1 to 31.0, 120.2 to 31.0, 120.3 to 31.02, 120.4 to 31.0),
            MetroLines.route(120.001 to 31.001, 120.4 to 31.002, lines),
        )
        assertEquals(listOf(120.4 to 31.0, 120.3 to 31.02, 120.2 to 31.0), MetroLines.route(120.4 to 31.0, 120.2 to 31.0, lines))
    }

    @Test
    fun `a ride changes lines at a station they share, and between runnings of one line`() {
        assertEquals(
            listOf(120.0 to 31.0, 120.1 to 31.0, 120.2 to 31.0, 120.2 to 31.001, 120.2 to 31.1, 120.3 to 31.1),
            MetroLines.route(120.0 to 31.0, 120.3 to 31.1, lines),
        )
    }

    @Test
    fun `a place far from every station, both at one, or in another city has no ride`() {
        assertNull(MetroLines.route(120.0 to 31.5, 120.4 to 31.0, lines))
        assertNull(MetroLines.route(120.0 to 31.0, 120.001 to 31.0, lines))
        assertNull(MetroLines.route(120.0 to 31.0, 121.0 to 31.0, lines))
    }

    @Test
    fun `the networks the app carries are read from its resources`() {
        // Suzhou's line 1, end to end.
        val line = assertNotNull(MetroLines.route(120.514 to 31.277, 120.7517 to 31.3286))
        assertTrue(line.size > 20)
    }
}
