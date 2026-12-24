import Foundation
import Testing

@testable import HereKit

// What the map's layers keep and how ways are told, with made-up records.

private let words = #""parts":{"text":{"text":"made up"}}"#
private let checkin = #""parts":{"checkin":{"venue":"V","source":{"app":"phone"}}}"#

private func entry(_ uid: String, _ at: String, _ rest: String) throws -> Entry {
    Entry(json: try JSON(parsing: #"{"uid":"\#(uid)","at":"\#(at)",\#(rest)}"#))
}

@Test func timesKeepTheirDays() {
    let today = "2026-03-02"
    #expect(MapTime.all.days(today: today) == nil)
    #expect(MapTime.yesterday.days(today: today) == "2026-03-01" ... "2026-03-01")
    #expect(MapTime.week.days(today: today) == "2026-02-24" ... "2026-03-02")
    #expect(MapTime.recent.days(today: today) == "2026-02-01" ... "2026-03-02")
    #expect(MapTime.lastYear.days(today: today) == "2025-01-01" ... "2025-12-31")
    #expect(MapTime.month(2024, 2).days(today: today) == "2024-02-01" ... "2024-02-29")
    #expect(MapTime.month(2025, 12).days(today: today) == "2025-12-01" ... "2025-12-31")
}

@Test func timesAreKeptAsAndroidWritesThem() {
    let times: [MapTime] = [.all, .today, .yesterday, .week, .recent, .thisYear, .lastYear, .year(2024), .month(2024, 5), .days("2024-05-01", "2024-05-03")]
    #expect(times.map(\.encoded) == ["all", "today", "yesterday", "week", "recent", "this-year", "last-year", "y:2024", "m:2024-5", "d:2024-05-01..2024-05-03"])
    #expect(times.map { MapTime(encoded: $0.encoded) } == times)
    #expect(["", "y:", "m:2024-13", "d:2024-05-01", "t:trip"].allSatisfy { MapTime(encoded: $0) == nil })
}

@MainActor
private func store() throws -> HereStore {
    let store = try HereStore(folder: FileManager.default.temporaryDirectory.appendingPathComponent("here-tests-\(UUID().uuidString)"))
    func row(_ table: String, _ key: String, _ record: String) -> CopyRow { CopyRow(table: table, key: key, rev: 1, deletedAt: nil, record: record) }
    try store.copy.apply([
        row("places", "p", #"{"name":"P","latitude":1,"longitude":2}"#),
        row("places", "q", #"{"name":"Q","latitude":3,"longitude":4}"#),
        row("entries", "a", #"{"uid":"a","at":"2024-05-01T09:00:00+08:00","place":"p",\#(words)}"#),
        row("entries", "b", #"{"uid":"b","at":"2025-05-01T09:00:00+08:00","place":"p",\#(checkin)}"#),
        row("entries", "c", #"{"uid":"c","at":"2026-05-01T09:00:00+08:00","place":"q",\#(checkin)}"#),
        row("entries", "d", #"{"uid":"d","at":"2027-05-01T09:00:00+08:00","place":"q","planned":true,\#(words)}"#),
    ], revision: 1)
    store.reload()
    return store
}

@MainActor
@Test func eachLayerKeepsItsOwnTime() throws {
    let store = try store()
    func kept(_ choices: MapChoices, _ isOn: (Module) -> Bool = { _ in true }) -> [String: [String]] {
        Dictionary(uniqueKeysWithValues: choices.places(in: store, isOn: isOn).map { ($0.id, $0.records.map(\.uid)) })
    }
    var choices = MapChoices()
    #expect(kept(choices) == ["p": ["a", "b"], "q": ["c", "d"]])
    #expect(!choices.isNarrowed())
    // One time for every layer, and a place seen by that time alone.
    choices.time = .year(2025)
    #expect(kept(choices) == ["p": ["b"]])
    #expect(choices.places(in: store, isOn: { _ in true })[0].firstYear == 2025)
    #expect(choices.isNarrowed())
    // The check-ins' own beside it.
    choices.time = .year(2024)
    choices.own[.checkins] = .year(2026)
    #expect(kept(choices) == ["p": ["a"], "q": ["c"]])
    choices.time = .all
    #expect(choices.isNarrowed())
    // Its module off, nothing of a layer's time is seen.
    #expect(!choices.isNarrowed { $0 != .checkin })
    choices.time = .year(2024)
    choices.off.insert(.checkins)
    #expect(kept(choices) == ["p": ["a"]])
    // A layer off draws nothing, and so does a module.
    choices = MapChoices()
    choices.off.insert(.places)
    #expect(kept(choices) == ["p": ["b"], "q": ["c"]])
    #expect(kept(MapChoices()) { $0 != .checkin } == ["p": ["a"], "q": ["d"]])
}

@MainActor
@Test func theFogLiftsWhereOneHasBeen() throws {
    let store = try store()
    var choices = MapChoices()
    #expect(choices.fogPlaces(in: store, isOn: { _ in true }).map(\.id) == ["p", "q"])
    // Plans light nothing.
    choices.own[.fog] = .year(2027)
    #expect(choices.fogPlaces(in: store, isOn: { _ in true }).isEmpty)
}

@Test func fogThinsOverACityBeenTo() throws {
    let square = #"[[[0,0],[10,0],[10,10],[0,10],[0,0]]]"#
    let file = #"{"features":[{"properties":{"id":"320100"},"geometry":{"type":"Polygon","coordinates":\#(square)}}]}"#
    let regions = try #require(Fog.parse(Data(file.utf8)))
    #expect(Fog.lit(regions, places: [(5, 5, 2), (50, 50, 1)]) == ["320100": 2])
    #expect(FogThickness.of(0) > FogThickness.of(1))
    #expect(FogThickness.of(1) > FogThickness.of(5))
    #expect(FogThickness.of(20) == 0)
}

private let places: [String: Place] = Dictionary(uniqueKeysWithValues: ["p": 1.0, "q": 2.0, "r": 3.0].map { id, x in
    (id, Place(id: id, json: ["name": .string(id), "latitude": .number(x), "longitude": .number(x)]))
})

private func trip(_ more: String = "") throws -> Trip {
    Trip(json: try JSON(parsing: #"{"uid":"t","title":"T","span":{"start":"2026-01-01","end":"2026-01-09"}\#(more)}"#))
}

@Test func aWayIsWhatItsRecordSaysElseItsTripElseByRoad() throws {
    let stops = [
        try entry("a", "2026-01-02T09:00:00+08:00", #""place":"p","# + words),
        try entry("b", "2026-01-02T10:00:00+08:00", #""place":"q","# + words),
        try entry("c", "2026-01-02T11:00:00+08:00", #""place":"r","reachedBy":"walk","# + words),
        try entry("d", "2026-01-02T12:00:00+08:00", #""place":"r","# + words),
        try entry("e", "2026-01-02T13:00:00+08:00", #""place":"p","# + words),
    ]
    let noted = try trip(#","route":{"straightLegs":[{"from":"q","to":"p","by":"train"}]}"#)
    let ways = Ways.between(stops, places: places, trips: [noted], nextDayOnly: false)
    // The first has none before it, and one at the same place none to go.
    #expect(ways.mapValues(\.by) == ["b": "train", "c": "walk", "e": "drive"])
    let runs = Conversation.runs(stops, ways: ways)
    #expect(runs.map(\.id) == ["r-a", "l-way-b", "r-b", "l-way-c", "r-c", "l-way-e", "r-e"])
}

@Test func aTimelineJoinsOnlyDaysBesideEachOther() throws {
    let stops = [
        try entry("a", "2026-01-02T09:00:00+08:00", #""place":"p","# + words),
        try entry("b", "2026-01-03T10:00:00+08:00", #""place":"q","# + words),
        try entry("c", "2026-01-06T11:00:00+08:00", #""place":"r","# + words),
    ]
    #expect(Ways.between(stops, places: places, trips: [], nextDayOnly: true).keys.sorted() == ["b"])
    #expect(Ways.between(stops, places: places, trips: [], nextDayOnly: false).keys.sorted() == ["b", "c"])
}

@Test func whatWasRecordedOnBoardHasNoWay() throws {
    let stops = [
        try entry("a", "2026-01-02T09:00:00+08:00", #""place":"p","# + words),
        try entry("b", "2026-01-02T10:00:00+08:00", #""place":"q","# + words),
        try entry("c", "2026-01-02T12:00:00+08:00", #""place":"r","reachedBy":"train","parts":{"text":{"text":"x"},"transit":{"departs":"2026-01-02T09:30:00+08:00","arrives":"2026-01-02T11:30:00+08:00"}}"#),
    ]
    let ways = Ways.between(stops, places: places, trips: [], nextDayOnly: true)
    #expect(ways.mapValues(\.by) == ["c": "train"])
    // With 出行 on it is the ride's own line; off, a plain way.
    #expect(Conversation.runs(stops, ways: ways).map(\.id) == ["r-a", "l-ride-c", "r-c"])
    #expect(Conversation.runs(stops, ways: ways, isOn: { $0 != .transit }).map(\.id) == ["r-a", "l-way-c", "r-c"])
}

@Test func aFlightToComeSaysHowFarItGoes() throws {
    let stops = [
        try entry("a", "2026-01-02T09:00:00+08:00", #""place":"p","planned":true,"# + words),
        try entry("b", "2026-01-02T10:00:00+08:00", #""place":"q","planned":true,"reachedBy":"plane","# + words),
    ]
    let way = Ways.between(stops, places: places, trips: [], nextDayOnly: false)["b"]
    #expect(way?.by == "plane")
    #expect((way?.straight ?? 0) > 150_000)
}
