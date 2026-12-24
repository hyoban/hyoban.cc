import HereKit
import SwiftUI

/// 地图: every place in the colour of the year it was first been to, every trip's route and the
/// fog, each switched and timed in its layers; the place or trip chosen has its card at the foot.
struct MapScreen: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    @Environment(\.colorScheme) private var scheme
    @State private var choice: MapChoice?
    @State private var frame: MapFrame?
    @State private var showsLayers = false
    @State private var places: [ShownPlace] = []
    @State private var fog: FogShape?
    /// The cities the fog drawn is lifted over.
    @State private var lit: [String: Double] = [:]

    var body: some View {
        HereMap(pins: pins, lines: lines, fog: app.map.isOn(.fog) ? fog : nil, dark: scheme == .dark, frame: frame, chosen: chosenPlace) { choose($0, moving: false) }
            .ignoresSafeArea()
            .overlay(alignment: .bottom) { card }
            .animation(Springs.spatialDefault.animation, value: choice)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { trips }
                ToolbarItem(placement: .topBarTrailing) { layers }
            }
            .sheet(isPresented: $showsLayers) { LayersSheet() }
            .onAppear(perform: open)
            .onChange(of: router.mapFocus) { open() }
            .onChange(of: app.store.version) { open() }
            .onChange(of: drawn, initial: true) { places = app.map.places(in: app.store, today: drawn.today, isOn: app.isOn) }
            .task(id: drawn) { await liftFog() }
    }

    // MARK: What is drawn

    /// What the places and the fog are worked out from.
    private struct Drawn: Hashable {
        let revision: Int
        let choices: MapChoices
        let today: String
    }

    private var drawn: Drawn { Drawn(revision: app.revision, choices: app.map, today: Times.today()) }

    private var chosenPlace: String? { if case let .place(id) = choice { id } else { nil } }
    private var chosenTrip: String? { if case let .trip(id) = choice { id } else { nil } }

    /// The places drawn, and the one chosen though its layer or time leaves it out.
    private var pins: [MapPin] {
        var shown = places
        if let id = chosenPlace, !shown.contains(where: { $0.id == id }) {
            var whole = MapChoices()
            whole.photos = app.map.photos
            shown += whole.places(in: app.store, isOn: app.isOn).filter { $0.id == id }
        }
        let own = Dictionary(uniqueKeysWithValues: app.atlas.places.map { ($0.id, $0.firstYear) })
        return shown.map { place in
            // Seen by a time alone, a place wears that time's first year; a year of return visits
            // alone has no colour of its own, and leaves it the place's.
            let year = app.atlas.years.contains(place.firstYear) ? place.firstYear : own[place.id] ?? place.firstYear
            return MapPin(place, year: year, color: app.atlas.color(year), photo: app.map.photos ? place.photo : nil)
        }
    }

    private var shownTrips: [TripSummary] { app.atlas.trips.filter { app.map.keeps($0.trip) } }

    private var lines: [MapRoute] {
        app.atlas.trips.filter { ($0.id == chosenTrip) || (app.map.isOn(.routes) && app.map.keeps($0.trip)) }.map { trip in
            MapRoute(trip, color: app.atlas.color(trip.trip.year), faded: chosenTrip != nil && chosenTrip != trip.id)
        }
    }

    /// Works the fog out off the main thread, when it is drawn.
    private func liftFog() async {
        guard app.map.isOn(.fog) else { return }
        let been = app.map.fogPlaces(in: app.store, today: drawn.today, isOn: app.isOn).map { ($0.place.longitude, $0.place.latitude, Double($0.records.count)) }
        guard let regions = await FogCities.shared.regions() else { return }
        let lit = await Task.detached(priority: .userInitiated) { Fog.lit(regions, places: been) }.value
        // The same fog is left as it is drawn.
        guard !Task.isCancelled, fog == nil || lit != self.lit else { return }
        self.lit = lit
        fog = FogShape(regions: regions, lit: lit)
    }

    // MARK: Choosing

    /// Opens on what another page asked for, or on everything the first time there is anything.
    private func open() {
        if let focus = router.mapFocus {
            router.mapFocus = nil
            choose(focus, moving: true)
        } else if frame == nil {
            let points = app.atlas.places.map(\.place.coordinate)
            if !points.isEmpty { frame = MapFrame(id: "all", points: points) }
        }
    }

    private func choose(_ new: MapChoice?, moving: Bool) {
        choice = new
        guard moving, let new else { return }
        switch new {
        case let .place(id):
            if let place = app.store.places[id] { frame = MapFrame(id: UUID().uuidString, points: [place.coordinate]) }
        case let .trip(id):
            if let trip = app.atlas.trips.first(where: { $0.id == id }) { frame = MapFrame(id: UUID().uuidString, points: trip.points) }
        }
    }

    // MARK: Over the map

    private var trips: some View {
        Menu {
            ForEach(shownTrips) { trip in
                Button { choose(.trip(trip.id), moving: true) } label: {
                    Text(verbatim: trip.trip.title)
                    Text(verbatim: Formats.span(trip.trip))
                }
            }
        } label: {
            AppIconView(.route, size: 22)
        }
        .disabled(shownTrips.isEmpty)
        .accessibilityLabel(Text("map.trips"))
    }

    /// Filled while a time leaves something out.
    @ViewBuilder
    private var layers: some View {
        if app.map.isNarrowed(isOn: app.isOn) {
            layersButton.buttonStyle(.glassProminent).tint(Ink.accent).foregroundStyle(Ink.onAccent)
        } else {
            layersButton
        }
    }

    private var layersButton: some View {
        Button { showsLayers = true } label: { AppIconView(.layers, size: 22) }
        .accessibilityLabel(Text("map.layers"))
        .accessibilityValue(app.map.isNarrowed(isOn: app.isOn) ? Text("map.narrowed") : Text(verbatim: ""))
        .accessibilityIdentifier("layers")
    }

    @ViewBuilder
    private var card: some View {
        Group {
            if let id = chosenPlace, let place = app.store.places[id] {
                // As many as are drawn there, or all where it is drawn only for being chosen.
                let count = places.first { $0.id == id }?.records.count ?? app.records(at: id).count
                MapCard(title: place.name, detail: Formats.line(place.kindName, place.area, String(localized: "place.records \(count)")), close: { choice = nil }) {
                    router.push(.place(id))
                }
            } else if let id = chosenTrip, let trip = app.atlas.trips.first(where: { $0.id == id }) {
                MapCard(title: trip.trip.title, detail: Formats.line(Formats.span(trip.trip), String(localized: "trip.days \(trip.trip.days)"), trip.routed ? Formats.distance(trip.distance) : nil), close: { choice = nil }) {
                    router.push(.trip(id))
                }
            }
        }
        .gutter()
        .padding(.bottom, Space.m)
        .transition(.move(edge: .bottom).combined(with: .opacity))
    }
}

/// What is chosen on the map; tapped, its page.
private struct MapCard: View {
    let title: String
    let detail: String
    let close: () -> Void
    let open: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            Button(action: open) {
                HStack(spacing: Space.s) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: title).textStyle(TextStyles.title).foregroundStyle(Ink.tx).lineLimit(2)
                        Text(verbatim: detail).textStyle(TextStyles.caption).foregroundStyle(Ink.tx2)
                    }
                    .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                    AppIconView(.chevronRight, size: Size.iconSmall).foregroundStyle(Ink.tx3)
                }
                .contentShape(.rect)
            }
            .accessibilityIdentifier("map_card")
            Button(action: close) {
                AppIconView(.close, size: Size.iconSmall).foregroundStyle(Ink.tx2).frame(width: Size.touch, height: Size.touch).contentShape(.rect)
            }
            .accessibilityLabel(Text("action.close"))
        }
        .buttonStyle(.plain)
        .padding(.leading, Space.l)
        .padding(.trailing, Space.xs)
        .padding(.vertical, Space.m)
        .glassEffect(.regular, in: .rect(cornerRadius: Space.xl))
    }
}

/// The fog's cities, read once from the app's copy of the site's.
private actor FogCities {
    static let shared = FogCities()
    private var read: [FogRegion]?

    func regions() -> [FogRegion]? {
        if read == nil, let url = Bundle.main.url(forResource: "cities", withExtension: "json"), let data = try? Data(contentsOf: url) { read = Fog.parse(data) }
        return read
    }
}
