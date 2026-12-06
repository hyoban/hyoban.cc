package cc.hyoban.moments.footprints

import cc.hyoban.moments.steps.StepClue
import cc.hyoban.moments.steps.StepRates
import cc.hyoban.moments.steps.StepSpan
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

class TrackPartsTest {
    /** A straight eastward track, a fix every five seconds at [kmh], from [metres] along it. */
    private fun leg(start: Long, seconds: Int, kmh: Double, metres: Double = 0.0): List<TrackPoint> =
        (0..seconds / 5).map { i ->
            val along = metres + kmh / 3.6 * i * 5
            TrackPoint(start + i * 5_000L, 31.0, 121.0 + along / 95_000, 5.0, speed = kmh / 3.6, speedAccuracy = 0.5)
        }

    private fun still(start: Long, seconds: Int, metres: Double) = leg(start, seconds, 0.0, metres)

    @Test fun walkThenDriveThenStay() {
        val walk = leg(0, 240, 5.0)
        val drive = leg(245_000, 1_200, 60.0, walk.last().longitudeMetres())
        val stay = still(1_450_000, 600, drive.last().longitudeMetres())
        val parts = trackParts(walk + drive + stay)
        assertEquals(listOf(TravelMode.WALK, TravelMode.DRIVE), parts.filterIsInstance<TrackMove>().map { it.mode })
        val last = parts.last()
        assertTrue(last is TrackStay)
        assertTrue(last.end - last.start >= STAY_MIN_MS)
        val driving = parts.filterIsInstance<TrackMove>().last()
        assertEquals(60.0, driving.averageSpeed!! * 3.6, 1.0)
        assertEquals(60.0, driving.topSpeed!! * 3.6, 0.1)
    }

    @Test fun aRedLightDoesNotSplitTheDrive() {
        val first = leg(0, 600, 50.0)
        val light = still(605_000, 90, first.last().longitudeMetres())
        val second = leg(700_000, 600, 50.0, first.last().longitudeMetres())
        val moves = trackParts(first + light + second).filterIsInstance<TrackMove>()
        assertEquals(listOf(TravelMode.DRIVE), moves.map { it.mode })
    }

    @Test fun aSteadyRideIsCycling() {
        val moves = trackParts(leg(0, 900, 16.0)).filterIsInstance<TrackMove>()
        assertEquals(listOf(TravelMode.CYCLE), moves.map { it.mode })
    }

    @Test fun aGapInsideAStayKeepsOneStay() {
        val before = still(0, 400, 0.0)
        val after = still(3_600_000, 400, 30.0)
        val parts = trackParts(before + after)
        assertEquals(1, parts.size)
        assertEquals(3_600_000L + 400_000, parts.single().end)
    }

    @Test fun stayMarkersTakeTheirBreaksDots() {
        val drive = leg(0, 600, 50.0)
        val stay = still(605_000, 600, drive.last().longitudeMetres())
        val points = drive + stay
        val drawing = footprintDrawing(points, trackParts(points))
        assertEquals(1, drawing.stays.size)
        assertTrue(drawing.ends.none { end -> distanceMetres(end, drawing.stays.single()) <= 2 * STAY_RADIUS_M })
        assertEquals(listOf(TravelMode.DRIVE), drawing.lines.map { it.first }.distinct())
    }

    /** Refined points of one recording, the drive broken by a gap of [gapSeconds] covered at [kmh]. */
    private fun tunnel(gapSeconds: Int, kmh: Double, exitKmh: Double = 60.0): List<TrackPoint> {
        val before = leg(0, 300, 60.0).map { it.copy(segment = "r:refined:1") }
        val start = before.last().time + gapSeconds * 1000L
        val after = leg(start, 300, exitKmh, before.last().longitudeMetres() + kmh / 3.6 * gapSeconds).map { it.copy(segment = "r:refined:2") }
        return before + after
    }

    @Test fun aDriveThroughATunnelIsBridgedStraight() {
        val points = tunnel(120, 60.0)
        val drawing = footprintDrawing(points, trackParts(points))
        val bridge = drawing.bridges.single()
        assertEquals(listOf(points[60].time, points[61].time), bridge.map { it.time })
        assertTrue(drawing.ends.none { it.time == points[60].time || it.time == points[61].time })
    }

    @Test fun aFadingSkyBeforeTheTunnelStillBridges() {
        // The receiver guesses on into the tunnel, its speed error climbing past trust.
        val points = tunnel(120, 60.0).mapIndexed { i, p -> if (i in 54..60) p.copy(speedAccuracy = 3.0 + (i - 54) * 5) else p }
        assertEquals(1, footprintDrawing(points, emptyList()).bridges.size)
        // With no trusted speed in the last minute before it, the gap stays open.
        val untrusted = tunnel(120, 60.0).mapIndexed { i, p -> if (i in 47..60) p.copy(speedAccuracy = 10.0) else p }
        assertTrue(footprintDrawing(untrusted, emptyList()).bridges.isEmpty())
    }

    @Test fun onlyAGapTheSpeedsExplainIsBridged() {
        // Too long, a stop inside, walking out, or another recording: the line stays broken.
        assertTrue(footprintDrawing(tunnel(20 * 60, 60.0), emptyList()).bridges.isEmpty())
        assertTrue(footprintDrawing(tunnel(300, 10.0), emptyList()).bridges.isEmpty())
        assertTrue(footprintDrawing(tunnel(120, 5.0, exitKmh = 5.0), emptyList()).bridges.isEmpty())
        val paused = tunnel(120, 60.0).mapIndexed { i, p -> if (i > 60) p.copy(segment = "s:refined:2") else p }
        assertTrue(footprintDrawing(paused, emptyList()).bridges.isEmpty())
    }

    private fun TrackPoint.longitudeMetres() = (longitude - 121.0) * 95_000

    @Test fun anActivityTellsADriveFromARideAtTheSameSpeed() {
        // 20 km/h reads as a ride by speed alone; in a car it is a slow drive.
        val slow = leg(0, 900, 20.0)
        assertEquals(listOf(TravelMode.CYCLE), trackParts(slow).filterIsInstance<TrackMove>().map { it.mode })
        val inCar = listOf(ActivityChange(-60_000, 0, entering = true))
        assertEquals(listOf(TravelMode.DRIVE), trackParts(slow, listOf(ActivityClue(inCar))).filterIsInstance<TrackMove>().map { it.mode })
    }

    /** [perMinute] steps counted in each minute of [minutes] from [start]. */
    private fun steps(start: Long, minutes: Int, perMinute: Long) = (0 until minutes).map { StepSpan(start + it * 60_000L, start + (it + 1) * 60_000L, perMinute) }

    @Test fun stepsTellAWalkFromAStaleDrive() {
        // Out of the car and walking, the device still saying a vehicle: the steps say on foot.
        val walk = leg(0, 900, 5.0)
        val inCar = listOf(ActivityChange(-60_000, 0, entering = true))
        assertEquals(listOf(TravelMode.DRIVE), trackParts(walk, listOf(ActivityClue(inCar))).filterIsInstance<TrackMove>().map { it.mode })
        assertEquals(listOf(TravelMode.WALK), trackParts(walk, listOf(StepClue(steps(0, 15, 100)), ActivityClue(inCar))).filterIsInstance<TrackMove>().map { it.mode })
        // The few a seated ride shakes out change nothing.
        assertEquals(listOf(TravelMode.DRIVE), trackParts(walk, listOf(StepClue(steps(0, 15, 8)), ActivityClue(inCar))).filterIsInstance<TrackMove>().map { it.mode })
    }

    @Test fun stepsTellARunFromARide() {
        val quick = leg(0, 900, 12.0)
        assertEquals(listOf(TravelMode.CYCLE), trackParts(quick).filterIsInstance<TrackMove>().map { it.mode })
        assertEquals(listOf(TravelMode.CYCLE), trackParts(quick, listOf(StepClue(steps(0, 15, 70)))).filterIsInstance<TrackMove>().map { it.mode })
        assertEquals(listOf(TravelMode.WALK), trackParts(quick, listOf(StepClue(steps(0, 15, 165)))).filterIsInstance<TrackMove>().map { it.mode })
    }

    @Test fun stepsNeverSlowADrive() {
        val fast = leg(0, 900, 70.0)
        assertEquals(listOf(TravelMode.DRIVE), trackParts(fast, listOf(StepClue(steps(0, 15, 170)))).filterIsInstance<TrackMove>().map { it.mode })
    }

    @Test fun stepsAreSharedOverTheTimeTheyWereCounted() {
        val rates = StepRates(listOf(StepSpan(0, 60_000, 120), StepSpan(120_000, 180_000, 60)))
        assertEquals(120.0, rates.perMinute(0, 30_000), 0.001)
        assertEquals(60.0, rates.perMinute(0, 180_000), 0.001)
        assertEquals(0.0, rates.perMinute(60_000, 120_000), 0.001)
        assertEquals(0.0, rates.perMinute(200_000, 300_000), 0.001)
    }

    @Test fun speedOverrulesAnImpossibleActivity() {
        val fast = leg(0, 900, 70.0)
        val onFoot = listOf(ActivityChange(-60_000, 7, entering = true))
        assertEquals(listOf(TravelMode.DRIVE), trackParts(fast, listOf(ActivityClue(onFoot))).filterIsInstance<TrackMove>().map { it.mode })
    }

    @Test fun theWalkInAndOutIsDrawnNotStayed() {
        val walkIn = leg(0, 600, 5.0)
        val stay = still(605_000, 600, walkIn.last().longitudeMetres())
        val walkOut = leg(1_210_000, 600, 5.0, walkIn.last().longitudeMetres())
        val points = walkIn + stay + walkOut
        val parts = trackParts(points)
        val stayed = parts.filterIsInstance<TrackStay>().single()
        assertEquals(stay.first().time, stayed.start)
        assertEquals(stay.last().time, stayed.end)
        val moves = parts.filterIsInstance<TrackMove>()
        assertEquals(listOf(walkIn.first().time to stay.first().time, stay.last().time to walkOut.last().time), moves.map { it.start to it.end })
        // Every walking fix is on a line.
        val drawn = footprintDrawing(points, parts).lines.flatMap { it.second }.map { it.time }.toSet()
        assertTrue((walkIn + walkOut).all { it.time in drawn })
    }

    @Test fun aMomentAtACrossingDoesNotStartTheStay() {
        val walkIn = leg(0, 600, 5.0)
        val crossing = still(605_000, 10, walkIn.last().longitudeMetres())
        val onward = leg(620_000, 60, 5.0, walkIn.last().longitudeMetres())
        val stay = still(685_000, 600, onward.last().longitudeMetres())
        val stayed = trackParts(walkIn + crossing + onward + stay).filterIsInstance<TrackStay>().single()
        assertEquals(stay.first().time, stayed.start)
    }

    @Test fun walkingRoundInOnePlaceIsNoStay() {
        // Back and forth along 80 metres for ten minutes, never still.
        val laps = (0..120).map { i ->
            val along = (i * 7.0) % 160.0
            TrackPoint(i * 5_000L, 31.0, 121.0 + (if (along > 80) 160 - along else along) / 95_000, 5.0, speed = 1.4, speedAccuracy = 0.5)
        }
        assertTrue(trackParts(laps).none { it is TrackStay })
    }
}
