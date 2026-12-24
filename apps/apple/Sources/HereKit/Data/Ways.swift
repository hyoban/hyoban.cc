import CoreLocation
import Foundation

/// How a record was reached from the one before it: `drive`, `walk`, `bike`, `bus`, `metro`,
/// `train`, `plane` or `ferry`.
public struct Way: Sendable, Hashable {
    public let by: String
    /// Metres as the crow flies, for a way still to come that follows no road.
    public let straight: Double?

    public init(_ by: String, straight: Double? = nil) {
        self.by = by
        self.straight = straight
    }
}

/// The ways between a timeline's stops, as Android's `tripLegs` and `LegRow` tell them, without
/// what only a phone's footprints or a router could add: how a way was gone is what its record
/// says, else its trip's note of the leg, else by road. Nothing is asked of anyone.
public enum Ways {
    /// Entry times and places are those of [stops], records with a known place. On a timeline
    /// ([nextDayOnly]) a way leads only from a stop of the same day or the day before.
    public static func between(_ stops: [Entry], places: [String: Place], trips: [Trip], nextDayOnly: Bool, now: Date = Date()) -> [String: Way] {
        let ordered = stops.filter { $0.place.map { places[$0] != nil } ?? false }.sorted(by: Entry.chronological)
        let board = onBoard(ordered)
        var ways: [String: Way] = [:]
        var before: (entry: Entry, place: Place)?
        for (index, stop) in ordered.enumerated() where !board.contains(index) {
            guard let place = stop.place.flatMap({ places[$0] }) else { continue }
            defer { before = (stop, place) }
            guard let last = before, last.place.latitude != place.latitude || last.place.longitude != place.longitude else { continue }
            if nextDayOnly, Times.adding(1, to: last.entry.day) < stop.day { continue }
            let trip = trips.first { $0.spans(last.entry) && $0.spans(stop) }
            let noted = trip?.legs.first { ($0.from == last.place.id && $0.to == place.id) || ($0.from == place.id && $0.to == last.place.id) }?.by
            let by = stop.reachedBy ?? noted ?? "drive"
            let ahead = stop.planned || trip?.planned == true || stop.date > now
            let straight = ahead && (by == "plane" || by == "ferry") ? metres(last.place, place) : nil
            ways[stop.uid] = Way(by, straight: straight)
        }
        return ways
    }

    /// Which of [records], in order, were recorded on board a ride, by index: those strictly between
    /// its leaving and its arrival, going back from the one it reached to one where it left.
    static func onBoard(_ records: [Entry]) -> Set<Int> {
        func time(_ entry: Entry) -> Date? { entry.at.count > 10 ? entry.date : nil }
        var board: Set<Int> = []
        for (to, record) in records.enumerated() {
            let ride = record.part("transit")
            guard let start = ride["departs"].string.flatMap(Times.date),
                  let end = ride["arrives"].string.flatMap(Times.date) ?? time(record), end > start else { continue }
            var from = to - 1
            var inside: [Int] = []
            while from >= 0, !board.contains(from), let at = time(records[from]), at > start, at < end {
                inside.append(from)
                from -= 1
            }
            if from >= 0 { board.formUnion(inside) }
        }
        return board
    }

    private static func metres(_ a: Place, _ b: Place) -> Double {
        Geo.metres(.init(latitude: a.latitude, longitude: a.longitude), .init(latitude: b.latitude, longitude: b.longitude))
    }
}
