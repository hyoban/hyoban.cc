import HereKit
import SwiftUI

/// Three tabs, each its own stack, on the system's glass tab bar with the design's icons.
struct RootView: View {
    @Environment(Router.self) private var router

    var body: some View {
        @Bindable var router = router
        TabView(selection: $router.tab) {
            Tab(value: AppTab.timeline) {
                NavigationStack(path: $router.timeline) { TimelineView().routes() }
            } label: {
                label("tab.timeline", router.tab == .timeline ? .timelineFill : .timeline)
            }
            Tab(value: AppTab.map) {
                NavigationStack(path: $router.map) { MapScreen().routes() }
            } label: {
                label("tab.map", router.tab == .map ? .mapFill : .map)
            }
            Tab(value: AppTab.me) {
                NavigationStack(path: $router.me) { MeView().routes() }
            } label: {
                label("tab.me", router.tab == .me ? .meFill : .me)
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        // The bar's own ink, not the accent links wear.
        .tint(Ink.tx)
    }

    private func label(_ title: LocalizedStringKey, _ icon: AppIcon) -> some View {
        Label { Text(title) } icon: { Image(uiImage: icon.image()) }
    }
}

extension View {
    /// The pages every tab's stack can open.
    func routes() -> some View {
        navigationDestination(for: Route.self) { route in
            switch route {
            case let .moment(uid): MomentView(uid: uid)
            case let .place(id): PlaceView(id: id)
            case let .trip(uid): TripView(uid: uid)
            case let .day(key): DayView(key: key)
            }
        }
    }
}
