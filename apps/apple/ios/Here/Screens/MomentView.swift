import HereKit
import SwiftUI

/// A record's page: its photos, when it was, its words whole, and what it is tied to.
struct MomentView: View {
    let uid: String

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var viewed: Viewed?
    /// Which of the photos is in view.
    @State private var shown: Int? = 0

    /// The photo the viewer opens on.
    private struct Viewed: Identifiable {
        let id: Int
    }

    var body: some View {
        if let entry = app.store.entries[uid] {
            page(entry)
        } else {
            Gone(title: "moment.gone")
        }
    }

    private func page(_ entry: Entry) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.xl) {
                if !entry.media.isEmpty { photos(entry) }
                VStack(alignment: .leading, spacing: Space.m) {
                    Text(verbatim: Formats.line(Formats.day(entry.day), entry.wallTime, entry.planned ? String(localized: "record.planned") : nil))
                        .textStyle(TextStyles.body)
                        .foregroundStyle(Ink.tx2)
                        .accessibilityAddTraits(.isHeader)
                    if let text = entry.text, !text.isEmpty {
                        Text(verbatim: text).textStyle(TextStyles.bodyReading).foregroundStyle(Ink.tx).textSelection(.enabled)
                    }
                }
                .gutter()
                if entry.media.count > 1 { filmstrip(entry) }
                facts(entry).gutter()
            }
            .padding(.bottom, Space.xl)
        }
        // The photos run up under the bar's buttons; without any the page starts below them.
        .ignoresSafeArea(.container, edges: entry.media.isEmpty ? [] : .top)
        .background(Ink.bg)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let text = entry.text, !text.isEmpty {
                ShareLink(item: text) { AppIconView(.share, size: 22) }.accessibilityLabel(Text("action.share"))
            }
        }
        .fullScreenCover(item: $viewed) { MediaViewer(media: entry.media, index: $0.id) }
    }

    /// The photos edge to edge, swiped through, as tall as the tallest of them up to 3:4.
    private func photos(_ entry: Entry) -> some View {
        let shapes = entry.media.map { Double($0.width ?? 4) / Double(max(1, $0.height ?? 3)) }
        return ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
                ForEach(Array(entry.media.enumerated()), id: \.offset) { index, item in
                    Button { viewed = Viewed(id: index) } label: {
                        MediaImage(item: item, width: 440)
                            .overlay(alignment: .bottomLeading) { MediaMark(kind: item.kind) }
                    }
                    .buttonStyle(PressWash(shape: Rectangle()))
                    .containerRelativeFrame(.horizontal)
                    .accessibilityIdentifier("media_\(index)")
                }
            }
            .scrollTargetLayout()
        }
        .scrollTargetBehavior(.paging)
        .scrollPosition(id: $shown)
        .scrollIndicators(.hidden)
        .aspectRatio(min(max(shapes.min() ?? 1, 3 / 4), 4 / 3), contentMode: .fit)
    }

    /// The photos small in a row, the one shown rounder and bright; a tap turns to it.
    private func filmstrip(_ entry: Entry) -> some View {
        ScrollViewReader { reader in
            ScrollView(.horizontal) {
                HStack(spacing: Space.s) {
                    ForEach(Array(entry.media.enumerated()), id: \.offset) { index, item in
                        let on = index == (shown ?? 0)
                        Button { withAnimation(Springs.spatialDefault.animation) { shown = index } } label: {
                            MediaImage(item: item, width: 56)
                                .frame(width: 56, height: 56)
                                .overlay(Ink.scrim.opacity(on ? 0 : 1))
                                .clipShape(RoundedRectangle(cornerRadius: on ? Radius.large : Radius.medium, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(on ? .isSelected : [])
                        .accessibilityIdentifier("thumb_\(index)")
                    }
                }
                .animation(Springs.spatialFast.animation, value: shown)
                .gutter()
            }
            .scrollIndicators(.hidden)
            .onChange(of: shown) { withAnimation { reader.scrollTo(shown ?? 0) } }
        }
    }

    @ViewBuilder
    private func facts(_ entry: Entry) -> some View {
        VStack(spacing: 0) {
            if let place = entry.place.flatMap({ app.store.places[$0] }) {
                Button { router.push(.place(place.id)) } label: {
                    PlainRow(icon: place.icon, title: place.name, detail: Formats.line(place.kindName, place.area), leads: true)
                }
            }
            if let cost = entry.cost, app.isOn(cost.isMeal ? .food : .cost) {
                PlainRow(icon: cost.isMeal ? .food : .receipt, title: cost.items.isEmpty ? String(localized: cost.isMeal ? "record.meal" : "record.cost") : Formats.items(cost), detail: Formats.cost(cost))
            }
            ForEach(lines(entry)) { LineRow(line: $0, time: .none, onPage: true).frame(minHeight: Size.touch) }
            if let trip = app.store.trip(of: entry) {
                Button { router.push(.trip(trip.uid)) } label: {
                    PlainRow(icon: .route, title: trip.title, detail: Formats.span(trip), leads: true)
                }
            }
            // Only when the day has more than this one.
            let others = (app.store.livedByDay[entry.day] ?? []).filter { Conversation.isRecord($0, app.isOn) && $0.uid != entry.uid }.count
            if others > 0 {
                Button { router.push(.day(entry.day)) } label: {
                    PlainRow(icon: .calendar, title: String(localized: "day.whole"), detail: String(localized: "day.others \(others)"), leads: true)
                }
            }
            PlainRow(icon: entry.visibility == .private ? .eyeOff : .eye, title: word(entry.visibility == .private ? "visibility.private" : "visibility.public"))
        }
        .buttonStyle(PressWash(shape: Rectangle()))
    }

    /// The bills and charges its bubble carries.
    private func lines(_ entry: Entry) -> [ChatLine] {
        for case let .records(records) in app.conversation(entry.day, app.store.byDay[entry.day] ?? []) {
            if let record = records.first(where: { $0.id == entry.uid }) { return record.lines }
        }
        return []
    }
}

/// A page whose record is no longer in the copy.
struct Gone: View {
    let title: LocalizedStringKey

    var body: some View {
        Text(title).textStyle(TextStyles.body).foregroundStyle(Ink.tx2)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Ink.bg)
    }
}
