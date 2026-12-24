import Foundation
import Testing

@testable import HereKit

// How a day reads as a conversation, with made-up records.

private func entry(_ uid: String, _ at: String, _ rest: String) throws -> Entry {
    Entry(json: try JSON(parsing: #"{"uid":"\#(uid)","at":"\#(at)",\#(rest)}"#))
}

private let words = #""parts":{"text":{"text":"made up"}}"#
private func bill(_ amount: Double, _ more: String = "") -> String {
    #""parts":{"bill":{"kind":"expense","amount":\#(amount),"currency":"CNY","category":"A › B"\#(more)}}"#
}

@Test func aBillGoesWithTheOneRecordItOverlaps() throws {
    let day = [
        try entry("m1", "2026-01-02T12:00:00+08:00", #""end":"2026-01-02T13:00:00+08:00","# + words),
        try entry("b1", "2026-01-02T13:00:40+08:00", bill(10)),
        try entry("b2", "2026-01-02T15:00:00+08:00", bill(20)),
    ]
    let runs = Conversation.runs(day)
    guard case let .records(records) = runs[0], case let .lines(loose) = runs[1] else { Issue.record("\(runs)"); return }
    #expect(runs.count == 2)
    #expect(records[0].lines.map(\.entry.uid) == ["b1"])
    #expect(loose.map(\.entry.uid) == ["b2"])
}

@Test func aBillOverlappingSeveralGoesWithNone() throws {
    let day = [
        try entry("m1", "2026-01-02T12:00:00+08:00", words),
        try entry("m2", "2026-01-02T12:00:30+08:00", words),
        try entry("b1", "2026-01-02T12:00:10+08:00", bill(10)),
    ]
    let loose = Conversation.runs(day).flatMap { run -> [ChatLine] in if case let .lines(lines) = run { lines } else { [] } }
    #expect(loose.map(\.entry.uid) == ["b1"])
}

@Test func aChargeAndItsBillShareALine() throws {
    let day = [
        try entry("c1", "2026-01-02T12:00:00+08:00", #""parts":{"charge":{"energyWh":30000}}"#),
        try entry("b1", "2026-01-02T12:00:00+08:00", bill(42)),
    ]
    #expect(Conversation.runs(day) == [.lines([ChatLine(.bill, day[1], charge: day[0])])])
    // With the ledger off, the charge is a line of its own.
    #expect(Conversation.runs(day, isOn: { $0 != .ledger }) == [.lines([ChatLine(.charge, day[0])])])
}

@Test func aRideComesBeforeWhatItReached() throws {
    let day = [
        try entry("m1", "2026-01-02T09:00:00+08:00", words),
        try entry("m2", "2026-01-02T12:00:00+08:00", #""reachedBy":"train","# + words),
    ]
    let ids = Conversation.runs(day).map(\.id)
    #expect(ids == ["r-m1", "l-ride-m2", "r-m2"])
    #expect(Conversation.latestFirst(Conversation.runs(day)).map(\.id) == ["r-m2", "l-ride-m2", "r-m1"])
    #expect(Conversation.runs(day, isOn: { $0 != .transit }).map(\.id) == ["r-m1"])
}

@Test func spendingCountsRefunds() throws {
    let day = [
        try entry("b1", "2026-01-02T12:00:00+08:00", bill(42.8, #","refunded":2.8"#)),
        try entry("b2", "2026-01-02T13:00:00+08:00", bill(10)),
        try entry("b3", "2026-01-02T13:00:00+08:00", #""parts":{"bill":{"kind":"income","amount":99,"currency":"CNY"}}"#),
    ]
    #expect(Conversation.spent(day) == ["CNY": 50])
}

@Test func aTripHasItsPublicBillsAlone() throws {
    let entries = [
        try entry("m1", "2026-01-02T09:00:00+08:00", words),
        try entry("b1", "2026-01-02T12:00:00+08:00", bill(10)),
        try entry("b2", "2026-01-02T13:00:00+08:00", bill(20, #","visibility":"public""#)),
        try entry("b3", "2026-01-02T14:00:00+08:00", #""visibility":"public","# + bill(30)),
        try entry("b4", "2026-01-02T15:00:00+08:00", #""visibility":"private","# + bill(40, #","visibility":"public""#)),
    ]
    #expect(Conversation.ofTrip(entries).map(\.uid) == ["m1", "b2"])
}

@Test func aTripTakesWhatIsInItsTime() throws {
    let trip = Trip(json: try JSON(parsing: #"{"uid":"t","title":"T","span":{"start":"2026-01-02T10:00:00+08:00","end":"2026-01-03"}}"#))
    #expect(!trip.spans(try entry("a", "2026-01-02T09:59:00+08:00", words)))
    #expect(trip.spans(try entry("b", "2026-01-02T10:00:00+08:00", words)))
    #expect(trip.spans(try entry("c", "2026-01-02", words)))
    #expect(trip.spans(try entry("d", "2026-01-03T23:00:00+08:00", words)))
}

@MainActor
@Test func plansStayOutOfWhatWasLived() throws {
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent("here-tests-\(UUID().uuidString)", isDirectory: true)
    let store = try HereStore(folder: folder)
    func row(_ table: String, _ key: String, _ record: String) -> CopyRow { CopyRow(table: table, key: key, rev: 1, deletedAt: nil, record: record) }
    try store.copy.apply([
        row("entries", "a", #"{"uid":"a","at":"2026-01-01T09:00:00+08:00",\#(words)}"#),
        row("entries", "b", #"{"uid":"b","at":"2026-01-01T10:00:00+08:00","planned":true,\#(words)}"#),
        row("entries", "c", #"{"uid":"c","at":"2026-01-05T10:00:00+08:00",\#(words)}"#),
        row("collections", "t", #"{"uid":"t","kind":"trip","title":"T","planned":true,"span":{"start":"2026-01-05","end":"2026-01-06"}}"#),
    ], revision: 1)
    store.reload()
    #expect(store.livedByDay.mapValues { $0.map(\.uid) } == ["2026-01-01": ["a"]])
    #expect(store.trip(of: try #require(store.entries["c"]))?.uid == "t")
}

private func lines(_ runs: [ChatRun]) -> (held: [String], loose: [String]) {
    var held: [String] = [], loose: [String] = []
    for run in runs {
        switch run {
        case let .records(records): held += records.flatMap(\.lines).map(\.entry.uid)
        case let .lines(lines): loose += lines.map(\.entry.uid)
        }
    }
    return (held, loose)
}

@Test func aBillAfterMidnightGoesToTheEveningBefore() throws {
    let stay = try entry("m1", "2026-01-02T23:30:00+08:00", #""end":"2026-01-03T00:30:00+08:00","# + words)
    let late = try entry("b1", "2026-01-03T00:10:00+08:00", bill(10))
    let first = lines(Conversation.runs([stay], among: [stay, late]))
    #expect(first.held == ["b1"])
    // Shown once, on the day of its record.
    #expect(Conversation.runs([late], among: [stay, late]).isEmpty)
}

@Test func aBillWhoseRecordIsNotShownStandsLoose() throws {
    // As for a planned record in the timeline, or one a trip leaves out.
    let paid = try entry("b1", "2026-01-02T12:00:00+08:00", bill(10))
    #expect(lines(Conversation.runs([paid], among: [paid])).loose == ["b1"])
}

@Test func onlyAnExpensePaysForACharge() throws {
    let charge = try entry("c1", "2026-01-02T12:00:00+08:00", #""parts":{"charge":{"energyWh":1}}"#)
    let income = try entry("b1", "2026-01-02T12:00:00+08:00", #""parts":{"bill":{"kind":"income","amount":9,"currency":"CNY"}}"#)
    #expect(lines(Conversation.runs([charge, income])).loose.sorted() == ["b1", "c1"])
}

@Test func aPaidChargeOverlappingSeveralGoesWithTheOneBegunThen() throws {
    let day = [
        try entry("m1", "2026-01-02T14:00:00+08:00", #""end":"2026-01-02T16:00:00+08:00","# + words),
        try entry("m2", "2026-01-02T15:00:00+08:00", words),
        try entry("c1", "2026-01-02T15:00:00+08:00", #""parts":{"charge":{"energyWh":1}}"#),
        try entry("b1", "2026-01-02T15:00:00+08:00", bill(42)),
    ]
    guard case let .records(records) = Conversation.runs(day)[0] else { Issue.record("no records"); return }
    #expect(records.map { $0.lines.map(\.entry.uid) } == [[], ["b1"]])
}

@Test func aDayAloneComesBeforeItsTimes() throws {
    let day = try entry("a", "2026-01-02", words), early = try entry("b", "2026-01-02T07:00:00+08:00", words)
    #expect([early, day].sorted(by: Entry.chronological).map(\.uid) == ["a", "b"])
}

@Test func aTripOverNewYearIsInBothYears() throws {
    let trip = Trip(json: try JSON(parsing: #"{"uid":"t","title":"T","span":{"start":"2025-12-30","end":"2026-01-03"}}"#))
    #expect([2024, 2025, 2026, 2027].map(trip.isIn) == [false, true, true, false])
}

@MainActor
@Test func theMapCountsWhatItIsTold() throws {
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent("here-tests-\(UUID().uuidString)", isDirectory: true)
    let store = try HereStore(folder: folder)
    func row(_ table: String, _ key: String, _ record: String) -> CopyRow { CopyRow(table: table, key: key, rev: 1, deletedAt: nil, record: record) }
    try store.copy.apply([
        row("places", "p", #"{"name":"P","latitude":1,"longitude":2}"#),
        row("places", "q", #"{"name":"Q","latitude":3,"longitude":4}"#),
        row("entries", "b", #"{"uid":"b","at":"2023-01-01T09:00:00+08:00","place":"p",\#(bill(5))}"#),
        row("entries", "m", #"{"uid":"m","at":"2025-01-01T09:00:00+08:00","place":"p",\#(words)}"#),
        row("entries", "n", #"{"uid":"n","at":"2024-01-01T09:00:00+08:00","place":"q",\#(bill(5))}"#),
    ], revision: 1)
    store.reload()
    #expect(Atlas.build(store).places.map(\.id) == ["p", "q"])
    let atlas = Atlas.build(store, counts: { Conversation.isRecord($0) })
    #expect(atlas.places.map(\.id) == ["p"])
    #expect(atlas.recordedYears == [2025])
}
