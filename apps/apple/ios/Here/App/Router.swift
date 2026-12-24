import Foundation
import HereKit
import Observation

enum AppTab: Hashable { case timeline, map, me }

enum Route: Hashable {
    case moment(String)
    case place(String)
    case trip(String)
    case day(String)
}

/// Where the app is: its tab, each tab's own stack, and what the map is asked to show.
@Observable
final class Router {
    var tab = AppTab.timeline
    var timeline: [Route] = []
    var map: [Route] = []
    var me: [Route] = []
    /// The place or trip the map opens on next.
    var mapFocus: MapChoice?

    func push(_ route: Route) {
        switch tab {
        case .timeline: timeline.append(route)
        case .map: map.append(route)
        case .me: me.append(route)
        }
    }

    func showOnMap(_ choice: MapChoice) {
        mapFocus = choice
        map = []
        tab = .map
    }

    /// Opens a page by its `moments://` link, named as Android's.
    func open(_ url: URL) {
        guard url.scheme == "moments" else { return }
        let id = url.pathComponents.dropFirst().first ?? ""
        switch url.host() {
        case "moment" where !id.isEmpty: tab = .timeline; timeline = [.moment(id)]
        case "trip" where !id.isEmpty: tab = .timeline; timeline = [.trip(id)]
        case "place" where !id.isEmpty: tab = .map; map = [.place(id)]
        case "day" where Times.day(id) != nil: tab = .timeline; timeline = [.day(id)]
        case "timeline": tab = .timeline; timeline = []
        case "map": tab = .map; map = []
        case "me", "sync", "items": tab = .me; me = []
        default: break
        }
    }
}

/// What is chosen on the map.
enum MapChoice: Hashable {
    case place(String)
    case trip(String)
}
