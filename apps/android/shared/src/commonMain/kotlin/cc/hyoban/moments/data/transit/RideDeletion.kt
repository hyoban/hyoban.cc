package cc.hyoban.moments.data.transit

import cc.hyoban.moments.data.trips.Ride

/**
 * What deleting the ride from [from] to [to] does: the records to delete, and whether the one it
 * reached keeps standing with the ride taken off it. Each end goes when it is [bare] (a check-in
 * holding nothing else) and no other ride among [rides] leaves from or reaches it; else the
 * arrival keeps standing without the ride, and the departure as it is.
 */
data class RideDeletion(val delete: List<String>, val strip: String?) {
    companion object {
        fun of(from: String?, to: String, rides: List<Ride>, bare: (String) -> Boolean): RideDeletion {
            val used = { uid: String ->
                rides.any { ride -> (ride.from.uid == uid || ride.to.uid == uid) && !(ride.from.uid == from && ride.to.uid == to) }
            }
            val gone = { uid: String -> bare(uid) && !used(uid) }
            val arrivalGoes = gone(to)
            return RideDeletion(
                delete = listOfNotNull(from?.takeIf(gone), to.takeIf { arrivalGoes }),
                strip = to.takeUnless { arrivalGoes },
            )
        }
    }
}
