import Foundation

// A day as a conversation with oneself, as Android's timeline (ui/feed) and the site's trips
// (apps/web/src/moments/trip-chat.ts) lay it out: what the owner recorded in bubbles from the
// right, and the bills, charges and rides between them gathered in bubbles from the left. A bill
// goes with the one record whose time overlaps its own to the minute; overlapping several or
// none, it stays among the loose ones.

/// A line that isn't a record of its own page: a bill, a charge or a ride.
public struct ChatLine: Sendable, Hashable, Identifiable {
    public enum Kind: Sendable, Hashable { case bill, charge, ride, way }

    public let kind: Kind
    public let entry: Entry
    /// The charge a bill paid for at its exact time, on the same line.
    public var charge: Entry?
    /// How [entry] was reached, on a ride's or a way's line.
    public var way: Way?

    public var id: String { "\(kind)-\(entry.uid)" }

    public init(_ kind: Kind, _ entry: Entry, charge: Entry? = nil, way: Way? = nil) {
        self.kind = kind
        self.entry = entry
        self.charge = charge
        self.way = way
    }
}

/// A Moment, a meal, a cost or a check-in, with what was paid at its time.
public struct ChatRecord: Sendable, Hashable, Identifiable {
    public let entry: Entry
    public let lines: [ChatLine]
    public var id: String { entry.uid }

    public init(entry: Entry, lines: [ChatLine] = []) {
        self.entry = entry
        self.lines = lines
    }
}

/// Neighbours of one side, each run a group of bubbles or one bubble of lines.
public enum ChatRun: Sendable, Hashable, Identifiable {
    case records([ChatRecord])
    case lines([ChatLine])

    public var id: String {
        switch self {
        case let .records(records): "r-\(records.first?.id ?? "")"
        case let .lines(lines): "l-\(lines.first?.id ?? "")"
        }
    }
}

public extension Entry {
    /// A meal or a cost, in one shape: a `food` part is how a meal used to be kept.
    var cost: EntryCost? { EntryCost(self) }

    /// Whether it carries a ride: how it was reached is public transport, or says which one.
    var isRide: Bool { !part("transit").isNull || ["bus", "metro", "train", "plane", "ferry"].contains(reachedBy) }

    /// Whether [other]'s time overlaps this one's to the minute, both ends included; a day alone has none.
    func overlaps(_ other: Entry) -> Bool {
        guard let a = minutes, let b = other.minutes else { return false }
        return a.lowerBound <= b.upperBound && b.lowerBound <= a.upperBound
    }

    private var minutes: ClosedRange<Int>? {
        guard at.count > 10, date != .distantPast else { return nil }
        let start = Int((date.timeIntervalSince1970 / 60).rounded(.down))
        let last = end.flatMap(Times.date).map { Int(($0.timeIntervalSince1970 / 60).rounded(.down)) } ?? start
        return start ... max(start, last)
    }
}

/// What a meal or a cost went on, what it came to and how it was.
public struct EntryCost: Sendable, Hashable {
    public let isMeal: Bool
    public let items: [String]
    public let amount: Double?
    public let currency: String
    public let people: Int
    /// `good`, `ok` or `bad`.
    public let verdict: String?

    init?(_ entry: Entry) {
        let cost = entry.part("cost"), food = entry.part("food")
        let part = cost.isNull ? food : cost
        guard !part.isNull else { return nil }
        isMeal = cost.isNull || cost["kind"].string == "food"
        items = (part["items"].array ?? part["dishes"].array ?? []).compactMap(\.string)
        amount = part["amount"].double ?? part["cost"].double
        currency = part["currency"].string ?? "CNY"
        people = max(1, part["people"].int ?? 1)
        verdict = part["verdict"].string
    }
}

/// A public bill's numbers: what it cost is what was paid less what its refunds brought back.
public struct EntryBill: Sendable, Hashable {
    public let isIncome: Bool
    public let paid: Double
    public let refunded: Double
    public let currency: String
    public let category: String?
    public let note: String?
    /// Only when it says so itself, and never on a private entry (the spec's `getPartAudience`).
    public let isPublic: Bool

    public var net: Double { paid - refunded }

    public init?(_ entry: Entry) {
        let part = entry.part("bill")
        guard let amount = part["amount"].double, part["kind"].string != "transfer" else { return nil }
        isIncome = part["kind"].string == "income"
        paid = amount
        refunded = part["refunded"].double ?? 0
        currency = part["currency"].string ?? "CNY"
        // The last of `餐饮 › 晚餐` says the most.
        category = part["category"].string?.components(separatedBy: " › ").last
        note = part["note"].string
        isPublic = entry.visibility == .public && part["visibility"].string == "public"
    }
}

public enum Conversation {
    /// [entries], oldest first, as runs. [isOn] says which modules are on: what belongs to one that
    /// is off isn't shown. [among] is everything the page shows around them, them included: a
    /// bill after midnight goes to the record of the evening before, on that record's day, and only
    /// what no record shown there takes stands loose on its own. [ways] are how records were
    /// reached from the ones before them, by uid (`Ways.between`).
    public static func runs(_ entries: [Entry], among: [Entry]? = nil, ways: [String: Way] = [:], isOn: (Module) -> Bool = { _ in true }) -> [ChatRun] {
        let around = among ?? entries
        let own = Set(entries.map(\.uid))
        let records = around.filter { isRecord($0, isOn) }
        let charges = isOn(.car) ? around.filter { !$0.part("charge").isNull } : []
        let bills = isOn(.ledger) ? around.filter { EntryBill($0) != nil } : []

        // What was paid at a charge's very time paid for it, unless several could be meant.
        var paid: [String: Entry] = [:]
        var merged: Set<String> = []
        for bill in bills where EntryBill(bill)?.isIncome == false {
            let same = charges.filter { $0.at.count > 10 && $0.date == bill.date }
            if same.count == 1, merged.insert(same[0].uid).inserted { paid[bill.uid] = same[0] }
        }

        var held: [String: [ChatLine]] = [:]
        var loose: [ChatLine] = []
        for line in charges.filter({ !merged.contains($0.uid) }).map({ ChatLine(.charge, $0) }) + bills.map({ ChatLine(.bill, $0, charge: paid[$0.uid]) }) {
            if let owner = owner(of: line, among: records) {
                if own.contains(owner.uid) { held[owner.uid, default: []].append(line) }
            } else if own.contains(line.entry.uid) {
                loose.append(line)
            }
        }

        // Each event at its place in the day; a ride comes just before what it reached.
        var events: [(entry: Entry, rank: Int, run: ChatRun)] = loose.map { ($0.entry, 2, .lines([$0])) }
        for entry in entries {
            let way = ways[entry.uid]
            if isOn(.transit), entry.isRide {
                events.append((entry, 0, .lines([ChatLine(.ride, entry, way: way)])))
            } else if let way {
                events.append((entry, 0, .lines([ChatLine(.way, entry, way: way)])))
            }
            if isRecord(entry, isOn) { events.append((entry, 1, .records([ChatRecord(entry: entry, lines: held[entry.uid] ?? [])]))) }
        }
        events.sort { a, b in
            if a.entry.uid == b.entry.uid { return a.rank < b.rank }
            return Entry.chronological(a.entry, b.entry)
        }
        return events.reduce(into: []) { runs, event in
            switch (runs.last, event.run) {
            case let (.records(last), .records(next)): runs[runs.count - 1] = .records(last + next)
            case let (.lines(last), .lines(next)): runs[runs.count - 1] = .lines(last + next)
            default: runs.append(event.run)
            }
        }
    }

    /// The one record a line goes with: a bill's is the one its time overlaps; a charge's, or a paid
    /// charge's whose bill overlaps several, the one begun at its very time. Only the days beside
    /// the line's are looked at, so that every day's page comes to the same answer.
    private static func owner(of line: ChatLine, among records: [Entry]) -> Entry? {
        let entry = line.entry
        let days = Times.adding(-1, to: entry.day) ... Times.adding(1, to: entry.day)
        let near = records.filter { days.contains($0.day) }
        if line.kind == .bill {
            let overlapping = near.filter { $0.overlaps(entry) }
            if overlapping.count == 1 { return overlapping[0] }
            if line.charge == nil { return nil }
        }
        let begun = near.filter { entry.at.count > 10 && $0.at.count > 10 && $0.date == entry.date }
        return begun.count == 1 ? begun[0] : nil
    }

    /// The same runs read from the latest, for a timeline with the newest at its top.
    public static func latestFirst(_ runs: [ChatRun]) -> [ChatRun] {
        runs.reversed().map { run in
            switch run {
            case let .records(records): .records(records.reversed())
            case let .lines(lines): .lines(lines.reversed())
            }
        }
    }

    /// Whether [entry] has a bubble of its own: words, photos, a cost or a check-in, its module on.
    public static func isRecord(_ entry: Entry, _ isOn: (Module) -> Bool = { _ in true }) -> Bool {
        if entry.isMoment { return true }
        if let cost = entry.cost { return isOn(cost.isMeal ? .food : .cost) }
        return isOn(.checkin) && !entry.part("checkin").isNull
    }

    /// [entries] as a trip has them: its bills are its public ones alone.
    public static func ofTrip(_ entries: [Entry]) -> [Entry] {
        entries.filter { EntryBill($0)?.isPublic ?? true }
    }

    /// Whether a trip's line runs through [entry]: a record, or a bare mark of having been there,
    /// but not a bill or a charge, nor anything of a module that is off.
    public static func isStop(_ entry: Entry, _ isOn: (Module) -> Bool = { _ in true }) -> Bool {
        isRecord(entry, isOn) || entry.plugins.allSatisfy { $0 == "transit" }
    }

    /// What the bills among [entries] spent, less refunds, by currency.
    public static func spent(_ entries: [Entry]) -> [String: Double] {
        entries.compactMap(EntryBill.init).filter { !$0.isIncome }.reduce(into: [:]) { $0[$1.currency, default: 0] += $1.net }
    }
}
