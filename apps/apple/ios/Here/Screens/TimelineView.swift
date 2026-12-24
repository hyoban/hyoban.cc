import HereKit
import SwiftUI

/// Everything that happened, the newest at the top.
struct TimelineView: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    var body: some View {
        ScrollView {
            if app.days.isEmpty { empty }
            LazyVStack(spacing: Space.xl) {
                ForEach(app.days) { day in
                    VStack(spacing: Space.l) {
                        if let trip = day.banner { TripBanner(trip: trip) }
                        ChatDayView(day: day)
                    }
                }
            }
            .padding(.vertical, Space.l)
        }
        .background(Ink.bg)
        .navigationTitle("tab.timeline")
        .refreshable { await app.sync() }
        .overlay(alignment: .top) { SyncProblem() }
    }

    @ViewBuilder
    private var empty: some View {
        VStack(spacing: Space.l) {
            if app.store.phase == .syncing {
                ProgressView()
            } else {
                Text(app.api == nil ? "timeline.noAPI" : "timeline.empty")
                    .textStyle(TextStyles.body)
                    .foregroundStyle(Ink.tx2)
                    .multilineTextAlignment(.center)
                if app.api == nil {
                    Button("sync.title") { router.tab = .me }.buttonStyle(.glass)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .gutter()
        .padding(.top, 160)
    }
}

/// Says when the records couldn't be brought up to date, over the page that shows the old ones.
struct SyncProblem: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        if case .failed = app.store.phase, !app.days.isEmpty {
            Text("sync.failed")
                .textStyle(TextStyles.caption)
                .foregroundStyle(Ink.danger)
                .padding(.horizontal, Space.m)
                .padding(.vertical, Space.xs)
                .glassEffect(.regular, in: .capsule)
                .padding(.top, Space.xs)
        }
    }
}
