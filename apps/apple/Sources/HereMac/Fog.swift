import Foundation
import HereKit
import MapKit
import Observation
import SwiftUI

// The fog on the Mac's map: HereKit works it out (`Map/Fog.swift`), here it is loaded and drawn.

/// The fog's regions, read once, and the fog for the places been to.
@MainActor
@Observable
final class FogModel {
    static let shared = FogModel()

    private(set) var regions: [FogRegion]?
    private(set) var failed = false
    private var loading: Task<Void, Never>?

    /// The cities: the app's own copy of the site's file, else the one kept from the site.
    func load(folder: URL) {
        guard regions == nil, loading == nil else { return }
        let kept = folder.appendingPathComponent("cities.json")
        loading = Task {
            let regions = await Self.read(bundled: Bundle.main.url(forResource: "cities", withExtension: "json"), kept: kept)
            self.regions = regions
            failed = regions == nil
            loading = nil
        }
    }

    private nonisolated static func read(bundled: URL?, kept: URL) async -> [FogRegion]? {
        if let bundled, let data = try? Data(contentsOf: bundled), let regions = Fog.parse(data) { return regions }
        if let data = try? Data(contentsOf: kept), let regions = Fog.parse(data) { return regions }
        // The site serves the same file as /map/cities.json; keep it for the next time.
        guard let site = Site.url, let url = URL(string: "\(site)/map/cities.json"),
              let (data, response) = try? await URLSession.shared.data(from: url),
              (response as? HTTPURLResponse)?.statusCode == 200,
              let regions = Fog.parse(data) else { return nil }
        try? FileManager.default.createDirectory(at: kept.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? data.write(to: kept)
        return regions
    }
}

/// The places the fog lifts over: where Moments were written or check-ins made, each weighed
/// by how many were, as the site's `/map/fog.json`.
@MainActor
func fogPlaces(_ app: AppModel) -> [(Double, Double, Double)] {
    var counts: [String: Double] = [:]
    for entry in app.store.timeline where (entry.isMoment || !entry.part("checkin").isNull) {
        if let place = entry.place, app.store.places[place] != nil { counts[place, default: 0] += 1 }
    }
    return counts.compactMap { id, count in
        app.store.places[id].map { ($0.longitude, $0.latitude, count) }
    }
}

/// Works the fog out for a page: off the main thread, again when the records change.
struct FogLoader: ViewModifier {
    @Environment(AppModel.self) private var app
    let on: Bool
    @Binding var shape: FogShape?

    func body(content: Content) -> some View {
        let model = FogModel.shared
        content
            .task(id: FogKey(on: on, version: app.store.version, loaded: model.regions != nil)) {
                guard on else { return }
                model.load(folder: app.folder)
                guard let regions = model.regions else { return }
                let places = fogPlaces(app)
                let lit = await Task.detached(priority: .userInitiated) { Fog.lit(regions, places: places) }.value
                guard !Task.isCancelled else { return }
                shape = FogShape(regions: regions, lit: lit)
            }
    }

    private struct FogKey: Hashable {
        let on: Bool
        let version: Int
        let loaded: Bool
    }
}

/// The fog as map content: the page's ink, light over everywhere not been to.
struct FogContent: MapContent {
    let shape: FogShape
    let ink: Color

    var body: some MapContent {
        MapPolygon(shape.world)
            .foregroundStyle(ink.opacity(FogThickness.opacity))
            .stroke(.clear, lineWidth: 0)
        ForEach(Array(shape.thinned.enumerated()), id: \.offset) { _, city in
            MapPolygon(city.polygon)
                .foregroundStyle(ink.opacity(city.opacity))
                .stroke(.clear, lineWidth: 0)
        }
        ForEach(Array(shape.enclaves.enumerated()), id: \.offset) { _, enclave in
            MapPolygon(enclave)
                .foregroundStyle(ink.opacity(FogThickness.opacity))
                .stroke(.clear, lineWidth: 0)
        }
    }
}

extension ColorScheme {
    /// The page's ink, what the fog is made of: the text colour.
    var ink: Color { self == .dark ? .white : .black }
}
