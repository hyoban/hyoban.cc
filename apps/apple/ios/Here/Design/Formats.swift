import Foundation
import HereKit

// Days, times and money as the pages say them, in the phone's language. Several things on a
// line are set apart by an em space.

/// The app's word for a key put together as it runs, which a literal's interpolation can't name.
func word(_ key: String) -> String { Bundle.main.localizedString(forKey: key, value: nil, table: nil) }

enum Formats {
    static let gap = "\u{2003}"

    static func line(_ parts: String?...) -> String {
        parts.compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: gap)
    }

    private static func formatted(_ key: String, _ style: (Date.FormatStyle) -> Date.FormatStyle) -> String {
        guard let date = Times.day(key) else { return key }
        var base = Date.FormatStyle(date: .omitted, time: .omitted)
        // A day's key is its midnight in UTC.
        base.timeZone = .gmt
        return date.formatted(style(base))
    }

    /// `10月28日`, with its year when not this one.
    static func shortDay(_ key: String) -> String {
        let thisYear = key.prefix(4) == Times.today().prefix(4)
        return formatted(key) { thisYear ? $0.month(.abbreviated).day() : $0.year().month(.abbreviated).day() }
    }

    /// `今天 周三`, `10月28日 周二`.
    static func day(_ key: String) -> String {
        line(key == Times.today() ? String(localized: "day.today") : shortDay(key), formatted(key) { $0.weekday(.abbreviated) })
    }

    static func span(_ trip: Trip) -> String {
        trip.startDay == trip.endDay ? shortDay(trip.startDay) : "\(shortDay(trip.startDay)) – \(shortDay(trip.endDay))"
    }

    /// How a map's time is said: `全部`, `近一周`, `2024年5月`, `2025年3月1日 – 5月20日`.
    static func time(_ time: MapTime) -> String {
        switch time {
        case .all, .today, .yesterday, .week, .recent, .thisYear, .lastYear: word("time.\(time.encoded)")
        case let .year(year): formatted(String(format: "%04d-01-01", year)) { $0.year() }
        case let .month(year, month): formatted(String(format: "%04d-%02d-01", year, month)) { $0.year().month(.wide) }
        case let .days(from, to): from == to ? shortDay(from) : "\(shortDay(from)) – \(shortDay(to))"
        }
    }

    static func monthName(_ month: Int) -> String {
        formatted(String(format: "2024-%02d-01", month)) { $0.month(.abbreviated) }
    }

    /// `¥58.00`, always to the cent.
    static func money(_ amount: Double, _ currency: String) -> String {
        amount.formatted(.currency(code: currency).presentation(.narrow).precision(.fractionLength(2)))
    }

    static func distance(_ metres: Double) -> String {
        Measurement(value: metres, unit: UnitLength.meters).formatted(.measurement(width: .abbreviated, usage: .road))
    }

    static func energy(_ entry: Entry) -> String? {
        entry.part("charge")["energyWh"].double.map { ($0 / 1000).formatted(.number.precision(.fractionLength(1))) + " kWh" }
    }

    /// What a cost went on: `门票、打车`.
    static func items(_ cost: EntryCost) -> String { cost.items.joined(separator: word("list.separator")) }

    /// A meal's or a cost's line: how it was, what it came to and for how many.
    static func cost(_ cost: EntryCost) -> String {
        line(
            cost.verdict.map { word((cost.isMeal ? "meal." : "cost.") + $0) },
            cost.amount.map { money($0, cost.currency) },
            cost.people > 1 ? String(localized: "cost.people \(cost.people)") : nil,
            cost.people > 1 ? cost.amount.map { String(localized: "cost.each \(money($0 / Double(cost.people), cost.currency))") } : nil
        )
    }
}

extension Place {
    var kindName: String? {
        guard let kind else { return nil }
        let key = "kind.\(kind)"
        let name = word(key)
        return name == key ? nil : name
    }

    /// The icon that stands for its kind, as Android's `PlaceKind.icon`.
    var icon: AppIcon {
        switch kind {
        case "city": .city
        case "town": .town
        case "region": .map
        case "food": .food
        case "cafe": .cafe
        case "tea": .bubbleTea
        case "bar": .bottle
        case "dessert": .snack
        case "shopping": .bag
        case "supermarket": .cart
        case "market": .basket
        case "stay": .bed
        case "camp": .tent
        case "scenic": .flag
        case "park": .tree
        case "museum": .museum
        case "temple": .temple
        case "nature": .mountain
        case "leisure": .party
        case "show": .film
        case "sport": .dumbbell
        case "transport": .directions
        case "station": .train
        case "metro": .metro
        case "bus": .bus
        case "airport": .plane
        case "port": .boat
        case "parking": .parking
        case "charging": .ev
        case "fuel": .fuel
        case "life": .wrench
        case "hospital": .hospital
        case "school": .book
        case "work": .briefcase
        case "residential": .home
        default: .pin
        }
    }
}

extension ChatLine {
    /// How a ride's or a way's record was reached.
    var by: String { way?.by ?? entry.reachedBy ?? "other" }

    var wayIcon: AppIcon {
        switch by {
        case "drive": .car
        case "walk": .walk
        case "bike": .bike
        case "bus": .bus
        case "metro": .metro
        case "plane": .plane
        case "ferry": .boat
        case "train": .train
        default: .directions
        }
    }
}
