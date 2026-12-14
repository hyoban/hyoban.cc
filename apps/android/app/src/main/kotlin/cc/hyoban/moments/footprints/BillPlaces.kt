package cc.hyoban.moments.footprints

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import cc.hyoban.moments.core.runSuspendCatching
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.local.PlaceSearch
import cc.hyoban.moments.data.local.distance
import cc.hyoban.moments.data.local.fix
import cc.hyoban.moments.data.local.nameAt
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.things.Checkins
import cc.hyoban.moments.ledger.Txn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Where a bill was paid, for one with no place of its own: the place of the
 * check-in whose time covers it, else the footprints' sample nearest its time, which is a known
 * place within [KNOWN_PLACE_M] or else named by Photon as a new Moment's place is. Only the point
 * goes out, nothing of the bill; Photon's name is kept beside the footprints so each spot is asked
 * about once, and a spot Photon couldn't be reached for is asked about again next time the app runs.
 */
class BillPlaces(
    private val footprints: FootprintStore,
    private val search: PlaceSearch,
    /** The phone's places and check-ins, as the repository has them. */
    val places: StateFlow<Map<String, Place>> = MutableStateFlow(emptyMap()),
    val checkins: StateFlow<Checkins> = MutableStateFlow(Checkins()),
    private val checkinsOn: () -> Boolean = { true },
    private val enabled: () -> Boolean = { true },
) {
    private val names = ConcurrentHashMap<String, String>()
    private val unreachable = ConcurrentHashMap.newKeySet<String>()
    private val asking = Mutex()
    private val spotCache = ConcurrentHashMap<Long, BillSpot>()
    private val emptySpots = ConcurrentHashMap.newKeySet<Long>()
    @Volatile private var cachePlacesRef: Map<String, Place>? = null
    @Volatile private var cacheCheckinsRef: Checkins? = null

    private fun ensureCacheFresh() {
        val p = places.value
        val c = checkins.value
        if (cachePlacesRef !== p || cacheCheckinsRef !== c) {
            spotCache.clear()
            emptySpots.clear()
            cachePlacesRef = p
            cacheCheckinsRef = c
        }
    }

    /** Fast synchronous cache lookup to avoid per-row coroutines & recompositions during fling. */
    fun cachedSpot(time: Long): Pair<Boolean, BillSpot?> {
        ensureCacheFresh()
        spotCache[time]?.let { return true to it }
        if (time in emptySpots) return true to null
        checkinPlace(time)?.let {
            spotCache[time] = it
            return true to it
        }
        return false to null
    }

    /** Where a bill at [time] was, by a check-in, a known place or the footprints; null where none of them says. */
    suspend fun spotAt(time: Long): BillSpot? {
        val (hit, cached) = cachedSpot(time)
        if (hit) return cached
        val point = pointAt(time) ?: run {
            emptySpots.add(time)
            return null
        }
        val resolved = knownPlace(point)?.let { (id, place) -> BillSpot(place.name, id, point, BillSpot.From.FOOTPRINTS) }
            ?: nameOf(point)?.let { BillSpot(it, null, point, BillSpot.From.FOOTPRINTS) }
        if (resolved != null) spotCache[time] = resolved else emptySpots.add(time)
        return resolved
    }

    /** The place of the check-in covering [time], while check-ins are on. */
    fun checkinPlace(time: Long): BillSpot? {
        if (!checkinsOn()) return null
        val checkin = checkins.value.covering(time) ?: return null
        val place = places.value[checkin.place] ?: return null
        return BillSpot(place.name, checkin.place, null, BillSpot.From.CHECKIN)
    }

    /** The known place nearest [point], when within [KNOWN_PLACE_M]: a bill's spot is that place, not a new name for it. */
    fun knownPlace(point: Fix): Pair<String, Place>? {
        var bestEntry: Map.Entry<String, Place>? = null
        var bestDist = KNOWN_PLACE_M
        val lat0 = point.latitude
        val lon0 = point.longitude
        for (entry in places.value.entries) {
            val p = entry.value
            if (abs(p.latitude - lat0) > 0.0012 || abs(p.longitude - lon0) > 0.0015) continue
            val d = distance(point, p.fix())
            if (d <= bestDist) {
                bestDist = d
                bestEntry = entry
            }
        }
        return bestEntry?.toPair()
    }

    /** Where the footprints were at [time], or null where they weren't kept. */
    suspend fun pointAt(time: Long): Fix? = withContext(Dispatchers.IO) {
        if (!enabled()) return@withContext null
        footprints.pointNear(time, WITHIN_MS, ACCURACY_M)?.let { Fix(it.latitude, it.longitude) }
    }

    /** The name of what is at [point], asked about and kept as a bill's spot is; null where nothing there has one. */
    suspend fun nameOf(point: Fix): String? = withContext(Dispatchers.IO) {
        val cell = String.format(Locale.ROOT, "%.4f,%.4f", point.latitude, point.longitude)
        val known = names[cell] ?: footprints.placeName(cell)?.also { names[cell] = it }
        if (known != null) return@withContext known.ifEmpty { null }
        if (cell in unreachable) return@withContext null
        // One question at a time, so a list of bills doesn't flood Photon.
        asking.withLock {
            names[cell]?.let { return@withLock it.ifEmpty { null } }
            val found = runSuspendCatching { search.nearby(point) }.getOrElse {
                unreachable += cell
                return@withLock null
            }
            // Nothing named there is kept too, as an empty name, so it isn't asked again.
            val name = nameAt(found).orEmpty()
            names[cell] = name
            footprints.savePlaceName(cell, name)
            name.ifEmpty { null }
        }
    }

    companion object {
        /** How far either side of a bill's time a sample may be: the recorder samples sparsely while still. */
        private const val WITHIN_MS = 15 * 60_000L
        private const val ACCURACY_M = 100.0
        /** How near a known place a bill's spot must be to be it: closer than a stay's, so two shops in one mall stay apart. */
        const val KNOWN_PLACE_M = 100.0
    }
}

/** The app's [BillPlaces], for the rows of any list of bills; none where the app doesn't give it. */
val LocalBillPlaces = staticCompositionLocalOf<BillPlaces?> { null }

/** Where [txn] was, for a bill with no place of its own; null until it is known. */
@Composable
fun billSpot(txn: Txn): BillSpot? {
    if (txn.place != null) return null
    val spots = LocalBillPlaces.current ?: return null
    val (hit, cached) = spots.cachedSpot(txn.shownTime)
    if (hit) return cached
    return produceState<BillSpot?>(null, spots, txn.shownTime) {
        value = spots.spotAt(txn.shownTime)
    }.value
}
