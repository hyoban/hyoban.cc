import HereKit
import SwiftUI

/// What the map draws, and the time of each layer: every layer's at the top, a layer's own under
/// its switch. The map changes behind it.
struct LayersSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var app = app
        NavigationStack {
            Form {
                Section {
                    NavigationLink {
                        TimePage(title: "map.time", follows: false, time: Binding { app.map.time } set: { app.map.time = $0 ?? .all })
                    } label: {
                        LabeledContent { Text(verbatim: Formats.time(app.map.time)) } label: { row("map.time", .calendar) }
                    }
                    .accessibilityIdentifier("time_all")
                }
                Section {
                    layer(.places, "layer.places", .map)
                    Toggle(isOn: $app.map.photos) { row("layer.photos", .image) }
                        .disabled(!app.map.isOn(.places) && !app.map.isOn(.checkins))
                    if app.isOn(.checkin) { layer(.checkins, "layer.checkins", .pin) }
                    layer(.routes, "layer.routes", .route)
                    layer(.fog, "layer.fog", .fog)
                }
            }
            .tint(Ink.accent)
            .navigationTitle("map.layers")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button { dismiss() } label: { AppIconView(.check, size: 22) }.accessibilityLabel(Text("action.done"))
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationBackgroundInteraction(.enabled(upThrough: .medium))
    }

    @ViewBuilder
    private func layer(_ layer: MapLayer, _ title: LocalizedStringKey, _ icon: AppIcon) -> some View {
        Toggle(isOn: Binding { app.map.isOn(layer) } set: { on in
            if on { app.map.off.remove(layer) } else { app.map.off.insert(layer) }
        }) { row(title, icon) }
            .accessibilityIdentifier("layer_\(layer.rawValue)")
        if app.map.isOn(layer) {
            NavigationLink {
                TimePage(title: title, follows: true, time: Binding { app.map.own[layer] } set: { app.map.own[layer] = $0 })
            } label: {
                LabeledContent {
                    Text(verbatim: app.map.own[layer].map(Formats.time) ?? String(localized: "time.follow"))
                } label: {
                    Text("map.time").foregroundStyle(Ink.tx2).padding(.leading, 39)
                }
            }
            .accessibilityIdentifier("time_\(layer.rawValue)")
        }
    }

    private func row(_ title: LocalizedStringKey, _ icon: AppIcon) -> some View {
        Label { Text(title) } icon: { AppIconView(icon, size: 22).foregroundStyle(Ink.tx2) }
    }
}

/// The times to choose, each taking effect at once: ones that move with today, a year and its
/// months where there are records, a day or a span of them.
private struct TimePage: View {
    let title: LocalizedStringKey
    /// Whether it is one layer's, which can follow every layer's.
    let follows: Bool
    @Binding var time: MapTime?

    @Environment(AppModel.self) private var app

    var body: some View {
        Form {
            Section {
                if follows { choice(nil, String(localized: "time.follow")) }
                ForEach([MapTime.all, .today, .yesterday, .week, .recent, .thisYear, .lastYear], id: \.self) { choice($0, Formats.time($0)) }
            }
            Section {
                ForEach(app.recordedMonths, id: \.year) { year in
                    choice(.year(year.year), Formats.time(.year(year.year)))
                    if pickedYear == year.year, year.months.count > 1 {
                        ScrollView(.horizontal) {
                            HStack(spacing: Space.s) {
                                ForEach(year.months, id: \.self) { month in
                                    let on = time == .month(year.year, month)
                                    Button { time = on ? .year(year.year) : .month(year.year, month) } label: {
                                        Text(verbatim: Formats.monthName(month)).textStyle(TextStyles.label)
                                    }
                                    .buttonStyle(.bordered)
                                    .tint(on ? Ink.accent : Ink.tx2)
                                    .accessibilityAddTraits(on ? .isSelected : [])
                                }
                            }
                        }
                        .scrollIndicators(.hidden)
                    }
                }
            }
            Section("time.custom") {
                DatePicker("time.from", selection: end(first: true), displayedComponents: .date)
                DatePicker("time.to", selection: end(first: false), displayedComponents: .date)
            }
        }
        // The days are kept as their midnights in UTC.
        .environment(\.timeZone, .gmt)
        .tint(Ink.accent)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func choice(_ value: MapTime?, _ words: String) -> some View {
        Button { time = value } label: {
            HStack {
                Text(verbatim: words).foregroundStyle(Ink.tx)
                Spacer()
                if time == value || isMonth(of: value) { AppIconView(.check, size: Size.iconSmall).foregroundStyle(Ink.accent) }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(time == value ? .isSelected : [])
        .accessibilityIdentifier("choice_\(value?.encoded ?? "follow")")
    }

    private var pickedYear: Int? {
        switch time {
        case let .year(year), let .month(year, _): year
        default: nil
        }
    }

    /// A year whose month is chosen is chosen too.
    private func isMonth(of value: MapTime?) -> Bool {
        if case let .month(year, _) = time { value == .year(year) } else { false }
    }

    /// One end of the span; moved past the other, it takes that along.
    private func end(first: Bool) -> Binding<Date> {
        Binding {
            let today = Times.today()
            let days = time?.days(today: today) ?? today ... today
            return Times.day(first ? days.lowerBound : days.upperBound) ?? Date()
        } set: { date in
            let key = Times.key(date)
            // From the days shown, whichever time they are of.
            guard let kept = time?.days() else { time = .days(key, key); return }
            time = first ? .days(key, max(key, kept.upperBound)) : .days(min(kept.lowerBound, key), key)
        }
    }
}
