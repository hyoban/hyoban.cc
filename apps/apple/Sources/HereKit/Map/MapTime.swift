import Foundation

/// The time a map layer shows, as Android's `MapTime`: every time, one that moves with today, or
/// one fixed. Days are keys, `2025-03-01`, which sort as their days do.
public enum MapTime: Hashable, Sendable {
    case all, today, yesterday, week, recent, thisYear, lastYear
    case year(Int)
    case month(Int, Int)
    case days(String, String)

    /// The days it keeps, both ends kept, as of [today]; nil for every time.
    public func days(today: String = Times.today()) -> ClosedRange<String>? {
        let year = Int(today.prefix(4)) ?? 0
        func whole(_ year: Int) -> ClosedRange<String> { String(format: "%04d-01-01", year) ... String(format: "%04d-12-31", year) }
        switch self {
        case .all: return nil
        case .today: return today ... today
        case .yesterday:
            let day = Times.adding(-1, to: today)
            return day ... day
        case .week: return Times.adding(-6, to: today) ... today
        case .recent: return Times.adding(-29, to: today) ... today
        case .thisYear: return whole(year)
        case .lastYear: return whole(year - 1)
        case let .year(year): return whole(year)
        case let .month(year, month):
            let next = month == 12 ? String(format: "%04d-01-01", year + 1) : String(format: "%04d-%02d-01", year, month + 1)
            return String(format: "%04d-%02d-01", year, month) ... Times.adding(-1, to: next)
        case let .days(from, to): return min(from, to) ... max(from, to)
        }
    }

    /// As it is kept, the same as Android writes it.
    public var encoded: String {
        switch self {
        case .all: "all"
        case .today: "today"
        case .yesterday: "yesterday"
        case .week: "week"
        case .recent: "recent"
        case .thisYear: "this-year"
        case .lastYear: "last-year"
        case let .year(year): "y:\(year)"
        case let .month(year, month): "m:\(year)-\(month)"
        case let .days(from, to): "d:\(from)..\(to)"
        }
    }

    public init?(encoded: String) {
        let plain: [MapTime] = [.all, .today, .yesterday, .week, .recent, .thisYear, .lastYear]
        if let time = plain.first(where: { $0.encoded == encoded }) { self = time; return }
        let value = String(encoded.dropFirst(2))
        switch encoded.prefix(2) {
        case "y:":
            guard let year = Int(value) else { return nil }
            self = .year(year)
        case "m:":
            let parts = value.split(separator: "-").compactMap { Int($0) }
            guard parts.count == 2, (1 ... 12).contains(parts[1]) else { return nil }
            self = .month(parts[0], parts[1])
        case "d:":
            let ends = value.components(separatedBy: "..")
            guard ends.count == 2, ends.allSatisfy({ Times.day($0) != nil }) else { return nil }
            self = .days(ends[0], ends[1])
        default: return nil
        }
    }
}

/// The layers with a time of their own, each following every layer's until given one.
public enum MapLayer: String, CaseIterable, Sendable {
    case places, checkins, routes, fog
}

/// What the map is asked to draw: which layers are on and the time of each.
public struct MapChoices: Hashable, Sendable {
    /// Every layer's time but those with their own.
    public var time = MapTime.all
    public var own: [MapLayer: MapTime] = [:]
    public var off: Set<MapLayer> = [.fog]
    /// Whether places show their photos rather than a balloon each.
    public var photos = true

    public init() {}

    public func isOn(_ layer: MapLayer) -> Bool { !off.contains(layer) }
    public func time(of layer: MapLayer) -> MapTime { own[layer] ?? time }

    /// Whether any layer drawn leaves something out for its time.
    public func isNarrowed(isOn module: (Module) -> Bool = { _ in true }) -> Bool {
        MapLayer.allCases.contains { isOn($0) && time(of: $0) != .all && ($0 != .checkins || module(.checkin)) }
    }
}

/// A place as the layers drawn and their times see it: by the records they keep there alone.
public struct ShownPlace: Identifiable, Sendable {
    public let place: Place
    /// The records kept there, oldest first.
    public let records: [Entry]
    public var id: String { place.id }
    public var firstYear: Int { Int(records.first?.day.prefix(4) ?? "") ?? 0 }
    /// Only written into a plan, not been to.
    public var planned: Bool { records.allSatisfy(\.planned) }
    /// The newest photo taken there.
    public var photo: MediaItem? {
        for record in records.reversed() { if let photo = record.media.first(where: { !$0.utility }) { return photo } }
        return nil
    }
}

public extension MapChoices {
    /// The places drawn. 地点 keeps what the owner wrote, 签到 bare check-ins, each in its own time.
    @MainActor
    func places(in store: HereStore, today: String = Times.today(), isOn module: (Module) -> Bool) -> [ShownPlace] {
        kept(in: store, moments: isOn(.places) ? .some(time(of: .places).days(today: today)) : nil,
             checkins: isOn(.checkins) ? .some(time(of: .checkins).days(today: today)) : nil, isOn: module)
    }

    /// The places the fog lifts over, in its own time, whether 地点 is drawn or not.
    @MainActor
    func fogPlaces(in store: HereStore, today: String = Times.today(), isOn module: (Module) -> Bool) -> [ShownPlace] {
        let days = time(of: .fog).days(today: today)
        return kept(in: store, moments: .some(days), checkins: isOn(.checkins) ? .some(days) : nil, isOn: module).filter { !$0.planned }
    }

    /// Whether [trip] was under way in the routes' time.
    func keeps(_ trip: Trip, today: String = Times.today()) -> Bool {
        guard let days = time(of: .routes).days(today: today) else { return true }
        return trip.startDay <= days.upperBound && trip.endDay >= days.lowerBound
    }

    /// Each kind's days: nil for none of it, `.some(nil)` for all.
    @MainActor
    private func kept(in store: HereStore, moments: ClosedRange<String>??, checkins: ClosedRange<String>??, isOn module: (Module) -> Bool) -> [ShownPlace] {
        store.byPlace.compactMap { id, entries in
            guard let place = store.places[id] else { return nil }
            let records = entries.filter { entry in
                guard Conversation.isRecord(entry, module) else { return false }
                // A check-in the owner wrote nothing at is the check-ins' own.
                let bare = !entry.isMoment && entry.cost == nil
                guard let days = bare ? checkins : moments else { return false }
                return days?.contains(entry.day) ?? true
            }
            return records.isEmpty ? nil : ShownPlace(place: place, records: records)
        }.sorted { $0.id < $1.id }
    }
}
