import HereKit
import SwiftUI

/// A trip: its route, how long and how far it was, and its days from the first.
struct TripView: View {
    let uid: String

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    var body: some View {
        // A link names it as Android's and the site's do, by its slug.
        if let summary = app.atlas.trips.first(where: { $0.id == uid || TripRoutes.key($0.trip) == uid }) {
            page(summary)
        } else {
            Gone(title: "trip.gone")
        }
    }

    private func page(_ summary: TripSummary) -> some View {
        let trip = summary.trip
        let entries = Conversation.ofTrip(app.store.entries(of: trip))
        let stops = Set(entries.filter { Conversation.isRecord($0, app.isOn) }.compactMap(\.place))
        return ScrollView {
            VStack(alignment: .leading, spacing: Space.xl) {
                HereMap(
                    pins: MapChoices().places(in: app.store, isOn: app.isOn).filter { stops.contains($0.id) }.map { MapPin($0, year: $0.firstYear, color: app.atlas.color($0.firstYear), photo: nil) },
                    lines: [MapRoute(summary, color: app.atlas.color(trip.year))],
                    frame: MapFrame(id: summary.id, points: summary.points),
                    insets: UIEdgeInsets(top: 32, left: 32, bottom: 32, right: 32),
                    onlyLeads: true,
                    onChoose: { if case let .place(id) = $0 { router.push(.place(id)) } }
                )
                .frame(height: 260)
                .clipShape(.card)
                .overlay(RoundedRectangle.card.strokeBorder(Ink.border))
                VStack(alignment: .leading, spacing: Space.xs) {
                    Text(verbatim: trip.title).textStyle(TextStyles.titlePage).foregroundStyle(Ink.tx)
                    HStack(spacing: Space.s) {
                        Text(verbatim: Formats.span(trip))
                        if trip.planned { Text("trip.planned") }
                        if trip.visibility == .private { Text("visibility.private") }
                    }
                    .textStyle(TextStyles.caption).foregroundStyle(Ink.tx2)
                    if let note = trip.note { Text(verbatim: note).textStyle(TextStyles.body).foregroundStyle(Ink.tx2) }
                }
                stats(summary, entries)
            }
            .gutter()
            .padding(.top, Space.s)
            LazyVStack(spacing: Space.xl) {
                ForEach(app.days(of: trip)) { day in
                    ChatDayView(day: day, number: number(day.key, in: trip))
                }
            }
            .padding(.vertical, Space.xl)
        }
        .background(Ink.bg)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            Button { router.showOnMap(.trip(summary.id)) } label: { AppIconView(.map, size: 22) }.accessibilityLabel(Text("action.onMap"))
        }
    }

    private func stats(_ summary: TripSummary, _ entries: [Entry]) -> some View {
        // The commonest currency's sum alone is shown whole; amounts in others follow it.
        let spent = app.isOn(.ledger) ? Conversation.spent(entries).sorted { $0.value > $1.value } : []
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: Space.xl) { figures(summary, entries, spent) }
            VStack(alignment: .leading, spacing: Space.m) { figures(summary, entries, spent) }
        }
    }

    @ViewBuilder
    private func figures(_ summary: TripSummary, _ entries: [Entry], _ spent: [(key: String, value: Double)]) -> some View {
        figure("\(summary.trip.days)", "trip.figure.days")
        if summary.routed { figure(Formats.distance(summary.distance), "trip.figure.distance") }
        figure("\(entries.filter { Conversation.isRecord($0, app.isOn) }.count)", "trip.figure.records")
        if !spent.isEmpty { figure(spent.map { Formats.money($0.value, $0.key) }.joined(separator: " + "), "trip.figure.spent") }
    }

    private func figure(_ value: String, _ name: LocalizedStringKey) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: value).textStyle(TextStyles.title).foregroundStyle(Ink.tx).lineLimit(1)
            Text(name).textStyle(TextStyles.caption).foregroundStyle(Ink.tx2)
        }
        .fixedSize(horizontal: true, vertical: false)
        .accessibilityElement(children: .combine)
    }

    /// Which of the trip's days [key] is; nil for a record taken in from outside them.
    private func number(_ key: String, in trip: Trip) -> Int? {
        guard key >= trip.startDay, key <= trip.endDay, let first = Times.day(trip.startDay), let day = Times.day(key) else { return nil }
        return Int(day.timeIntervalSince(first) / 86400) + 1
    }
}
