package cc.hyoban.moments.ui

import cc.hyoban.moments.plugins.AppLink
import cc.hyoban.moments.plugins.Plugins

/**
 * The page a link names, on the phone (`moments://<host>/<id>`) and on the Mac (`HERE_OPEN`'s
 * `<host>:<id>`): the app's own pages, then the plugins' (`Plugins.allowedRoute` keeps those of
 * a module turned off away); null for one there is no page for.
 */
fun routeOf(link: AppLink): Any? {
    val id = link.id
    return when (link.host) {
        "moments" -> Feed
        "map" -> Atlas
        "album" -> Album
        // The trips are listed in the map's sheet.
        "trips" -> Atlas
        "settings" -> Preferences
        "sync" -> SyncSettings
        "backup" -> BackupSettings
        "services" -> ServiceSettings
        "updates" -> UpdateSettings
        "import" -> Imports
        "items" -> Items
        "homes" -> Homes
        "align-times" -> AlignTimes
        "new" -> NewMoment()
        "edit" -> id?.let(::EditMoment)
        "changes" -> Changes
        "search" -> Search
        "moment" -> id?.let(::Moment)
        "trip" -> id?.let(::Trip)
        "play" -> id?.let(::TripPlay)
        "trip-edit" -> TripEdit(id)
        "day" -> id?.let(::Day)
        "place" -> id?.let(::PlaceMoments)
        else -> Plugins.routeOf(link)
    }
}
