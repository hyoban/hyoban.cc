import Foundation
import HereKit
import Observation

/// The app's state: the records (`store`), the API they come from and which modules are on.
@Observable
final class AppModel {
    let store: HereStore

    /// The API the copy is of; empty until set, as the app has no default one.
    private(set) var apiURL: String
    private(set) var token: String
    /// Where media are served from, as the API says.
    private(set) var assetsOrigin: String
    /// The modules turned off in 记录项.
    private var off: Set<String> { didSet { defaults.set(off.sorted(), forKey: "modules_off") } }

    /// What the map draws and of when, kept on this phone.
    var map: MapChoices { didSet { keepMap() } }

    private let defaults = UserDefaults.standard

    init() {
        let folder = URL.applicationSupportDirectory.appending(path: "Here", directoryHint: .isDirectory)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            // The copy can always be read again, and holds private records: keep it out of backups.
            var kept = folder
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try kept.setResourceValues(values)
            store = try HereStore(folder: folder)
        } catch {
            fatalError("Can't open the copy in \(folder.path): \(error)")
        }
        apiURL = defaults.string(forKey: "api_url") ?? ""
        assetsOrigin = defaults.string(forKey: "assets_origin") ?? ""
        off = Set(defaults.stringArray(forKey: "modules_off") ?? [])
        var kept = MapChoices()
        if let time = defaults.string(forKey: "map_time").flatMap(MapTime.init(encoded:)) { kept.time = time }
        for (layer, time) in defaults.dictionary(forKey: "map_times") as? [String: String] ?? [:] {
            if let layer = MapLayer(rawValue: layer), let time = MapTime(encoded: time) { kept.own[layer] = time }
        }
        if let off = defaults.stringArray(forKey: "map_off") { kept.off = Set(off.compactMap(MapLayer.init(rawValue:))) }
        kept.photos = defaults.object(forKey: "map_photos") as? Bool ?? true
        map = kept
        token = Keychain.read("api-token")
        #if DEBUG
        // A stand-in API's token from the command line, beside `-api_url` and `-assets_origin`.
        if let given = defaults.string(forKey: "debug_token") { token = given }
        #endif
        rebuild()
    }

    private func keepMap() {
        defaults.set(map.time.encoded, forKey: "map_time")
        defaults.set(Dictionary(uniqueKeysWithValues: map.own.map { ($0.key.rawValue, $0.value.encoded) }), forKey: "map_times")
        defaults.set(map.off.map(\.rawValue).sorted(), forKey: "map_off")
        defaults.set(map.photos, forKey: "map_photos")
    }

    // MARK: The API

    var api: HereAPI? {
        guard !token.isEmpty, let url = Self.address(apiURL) else { return nil }
        return HereAPI(baseURL: url, token: token)
    }

    var media: MediaURLs? { assetsOrigin.isEmpty ? nil : MediaURLs(origin: assetsOrigin) }

    /// [text] as an API's address: https, or http to this network alone, as the token goes with it.
    static func address(_ text: String) -> URL? {
        guard let url = URL(string: text.trimmingCharacters(in: .whitespacesAndNewlines)), let host = url.host(), !host.isEmpty else { return nil }
        let local = host == "localhost" || host == "127.0.0.1" || host.hasSuffix(".local")
        return url.scheme == "https" || (url.scheme == "http" && local) ? url : nil
    }

    /// The sync under way, one at a time.
    private var syncing: Task<Void, Never>?

    /// Reads from the API at [address] with [token] from now on; another API drops the copy.
    func connect(address: String, token: String) async {
        // What is still coming from the old API must not land in the new one's copy.
        while let running = syncing {
            running.cancel()
            await running.value
        }
        let address = address.trimmingCharacters(in: .whitespacesAndNewlines)
        if address != apiURL {
            try? store.copy.clear()
            store.forgetRoutes()
            store.reload()
            assetsOrigin = ""
            defaults.removeObject(forKey: "assets_origin")
            rebuild()
        }
        apiURL = address
        defaults.set(address, forKey: "api_url")
        self.token = token.trimmingCharacters(in: .whitespacesAndNewlines)
        Keychain.write("api-token", self.token)
        await sync()
    }

    /// Brings the copy up to date with the API. It goes on when the page that asked is left.
    func sync() async {
        if let syncing { return await syncing.value }
        guard let api else { return }
        let task = Task {
            if assetsOrigin.isEmpty, let assets = try? await api.site().assets {
                assetsOrigin = assets
                defaults.set(assets, forKey: "assets_origin")
            }
            let before = store.version
            await store.sync(with: api)
            if store.version != before { rebuild() }
            syncing = nil
        }
        syncing = task
        await task.value
    }

    // MARK: Modules

    func isOn(_ module: Module) -> Bool { !off.contains(module.rawValue) }

    func set(_ module: Module, on: Bool) {
        if on { off.remove(module.rawValue) } else { off.insert(module.rawValue) }
        rebuild()
    }

    // MARK: What the pages read

    /// The timeline's days, the latest first, each read from its latest.
    private(set) var days: [ChatDay] = []
    private(set) var atlas = Atlas()
    /// The years with records and the months of each, the latest first.
    private(set) var recordedMonths: [(year: Int, months: [Int])] = []
    /// Bumped whenever what the pages read is worked out again.
    private(set) var revision = 0
    /// How what was lived was reached, by uid.
    private var ways: [String: Way] = [:]

    private func rebuild() {
        let lived = store.livedByDay.values.joined().filter { Conversation.isRecord($0, isOn) }
        ways = Ways.between(Array(lived), places: store.places, trips: store.trips, nextDayOnly: true)
        let months = Set(store.timeline.filter { Conversation.isRecord($0, isOn) }.map { $0.day.prefix(7) })
        recordedMonths = Dictionary(grouping: months) { Int($0.prefix(4)) ?? 0 }.sorted { $0.key > $1.key }
            .map { ($0.key, $0.value.compactMap { Int($0.suffix(2)) }.sorted(by: >)) }
        revision += 1
        let banners = Dictionary(store.trips.filter { !$0.planned }.map { (bannerDay($0), $0) }, uniquingKeysWith: { first, _ in first })
        days = store.livedByDay.keys.sorted(by: >).compactMap { key in
            let runs = Conversation.latestFirst(conversation(key, store.livedByDay[key] ?? []))
            return runs.isEmpty ? nil : ChatDay(key: key, runs: runs, banner: banners[key])
        }
        atlas = Atlas.build(store, counts: { Conversation.isRecord($0, isOn) }, passes: { Conversation.isStop($0, isOn) })
    }

    /// A trip is announced above the last of its days that holds anything.
    private func bannerDay(_ trip: Trip) -> String {
        store.dayKeys(from: trip.startDay, to: trip.endDay).last { day in
            (store.livedByDay[day] ?? []).contains { trip.holds($0) && Conversation.isRecord($0, isOn) }
        } ?? trip.endDay
    }

    /// [entries], of what was lived on the day [key], as a conversation among the days beside it.
    private func conversation(_ key: String, _ entries: [Entry]) -> [ChatRun] {
        let around = (-2 ... 2).flatMap { store.livedByDay[Times.adding($0, to: key)] ?? [] }
        return Conversation.runs(entries, among: around, ways: ways, isOn: isOn)
    }

    /// The bills and charges the bubble of [entry] carries, wherever it is shown.
    func lines(of entry: Entry) -> [ChatLine] {
        let lived = (store.livedByDay[entry.day] ?? []).contains { $0.uid == entry.uid }
        let runs = if lived {
            conversation(entry.day, [entry])
        } else {
            Conversation.runs([entry], among: store.trip(of: entry).map { Conversation.ofTrip(store.entries(of: $0)) }, isOn: isOn)
        }
        for case let .records(records) in runs { return records.first?.lines ?? [] }
        return []
    }

    /// What happened on one day, from its morning.
    func day(_ key: String) -> ChatDay {
        ChatDay(key: key, runs: conversation(key, store.livedByDay[key] ?? []), banner: nil)
    }

    /// A trip's days from its first, those that hold anything.
    func days(of trip: Trip) -> [ChatDay] {
        let all = Conversation.ofTrip(store.entries(of: trip))
        let ways = Ways.between(all.filter { Conversation.isRecord($0, isOn) }, places: store.places, trips: [trip], nextDayOnly: false)
        return Dictionary(grouping: all, by: \.day).sorted { $0.key < $1.key }.compactMap { key, entries in
            let runs = Conversation.runs(entries, among: all, ways: ways, isOn: isOn)
            return runs.isEmpty ? nil : ChatDay(key: key, runs: runs, banner: nil)
        }
    }

    /// The records at a place, the latest day first.
    func days(at place: String) -> [ChatDay] {
        Dictionary(grouping: records(at: place), by: \.day).sorted { $0.key > $1.key }.map { key, entries in
            ChatDay(key: key, runs: [.records(entries.map { ChatRecord(entry: $0) })], banner: nil)
        }
    }

    /// What was recorded at a place, the latest first.
    func records(at place: String) -> [Entry] {
        store.entries(at: place).filter { Conversation.isRecord($0, isOn) }
    }
}

/// A day as the timeline and a trip show it.
struct ChatDay: Identifiable {
    let key: String
    let runs: [ChatRun]
    let banner: Trip?
    var id: String { key }
}
