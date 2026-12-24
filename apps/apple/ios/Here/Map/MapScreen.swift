import HereKit
import SwiftUI

/// 地图: every place in the colour of the year it was first been to and every trip's route, all
/// of it or one year's; the place or trip chosen has its card at the foot.
struct MapScreen: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    @AppStorage("map_routes") private var showsRoutes = true
    @AppStorage("map_photos") private var showsPhotos = true
    @State private var year: Int?
    @State private var choice: MapChoice?
    @State private var frame: MapFrame?

    var body: some View {
        HereMap(pins: pins, lines: lines, frame: frame, chosen: chosenPlace) { choose($0, moving: false) }
            .ignoresSafeArea()
            .overlay(alignment: .bottom) { card }
            .animation(Springs.spatialDefault.animation, value: choice)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { trips }
                ToolbarItem(placement: .topBarTrailing) { layers }
            }
            .onAppear(perform: open)
            .onChange(of: router.mapFocus) { open() }
            .onChange(of: app.store.version) { open() }
    }

    // MARK: What is drawn

    private var chosenPlace: String? { if case let .place(id) = choice { id } else { nil } }
    private var chosenTrip: String? { if case let .trip(id) = choice { id } else { nil } }

    /// Narrowed to a year, a place shows only that year: its colour and its photo, too.
    private var pins: [MapPin] {
        app.atlas.places.compactMap { place in
            guard year == nil || place.years.contains(year!) else { return nil }
            let entries = (app.store.byPlace[place.id] ?? []).filter { Conversation.isRecord($0, app.isOn) }
            let shown = year.map { year in entries.filter { $0.day.hasPrefix(String(year)) } } ?? entries
            let photo = showsPhotos ? shown.last { $0.media.contains { !$0.utility } }?.media.first { !$0.utility } : nil
            // A year of return visits alone has no colour of its own: the place keeps its own.
            let tint = year.flatMap { app.atlas.years.contains($0) ? $0 : nil } ?? place.firstYear
            return MapPin(place, color: app.atlas.color(tint), photo: photo, faded: shown.allSatisfy(\.planned))
        }
    }

    private var shownTrips: [TripSummary] { app.atlas.trips.filter { year == nil || $0.trip.isIn(year!) } }

    private var lines: [MapRoute] {
        shownTrips.filter { showsRoutes || $0.id == chosenTrip }.map { trip in
            MapRoute(trip, color: app.atlas.color(trip.trip.year), faded: chosenTrip != nil && chosenTrip != trip.id)
        }
    }

    // MARK: Choosing

    /// Opens on what another page asked for, or on everything the first time there is anything.
    private func open() {
        if let focus = router.mapFocus {
            router.mapFocus = nil
            year = nil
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

    private var layers: some View {
        Menu {
            Toggle("map.routes", isOn: $showsRoutes)
            Toggle("map.photos", isOn: $showsPhotos)
            // Picking a year lets go of what was chosen; being sent here with a choice doesn't.
            Picker("map.year", selection: Binding { year } set: { year = $0; choice = nil }) {
                Text("map.allYears").tag(Int?.none)
                ForEach(app.atlas.recordedYears.reversed(), id: \.self) { Text(verbatim: String($0)).tag(Int?.some($0)) }
            }
        } label: {
            AppIconView(.layers, size: 22)
        }
        .accessibilityLabel(Text("map.layers"))
    }

    @ViewBuilder
    private var card: some View {
        Group {
            if let id = chosenPlace, let place = app.store.places[id] {
                let count = app.records(at: id).filter { year == nil || $0.day.hasPrefix(String(year!)) }.count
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
