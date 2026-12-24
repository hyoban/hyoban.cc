import HereKit
import MapKit
import SwiftUI

/// A place: where it is, and what was recorded there, the latest first.
struct PlaceView: View {
    let id: String

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    var body: some View {
        if let place = app.store.places[id] {
            let days = app.days(at: id)
            ScrollView {
                VStack(alignment: .leading, spacing: Space.xl) {
                    VStack(alignment: .leading, spacing: Space.xs) {
                        Text(verbatim: place.name).textStyle(TextStyles.titlePage)
                        Text(verbatim: Formats.line(place.kindName, place.area, String(localized: "place.records \(app.records(at: id).count)")))
                            .textStyle(TextStyles.caption).foregroundStyle(Ink.tx2)
                        if let note = place.note { Text(verbatim: note).textStyle(TextStyles.body).foregroundStyle(Ink.tx2) }
                    }
                    .foregroundStyle(Ink.tx)
                    .gutter()
                    LazyVStack(spacing: Space.xl) {
                        ForEach(days) { ChatDayView(day: $0, showsPlace: false) }
                    }
                }
                .padding(.vertical, Space.l)
            }
            .background(Ink.bg)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                Button { Directions.open(place) } label: { AppIconView(.directions, size: 22) }.accessibilityLabel(Text("place.directions"))
                Button { router.showOnMap(.place(id)) } label: { AppIconView(.map, size: 22) }.accessibilityLabel(Text("action.onMap"))
            }
        } else {
            Gone(title: "place.gone")
        }
    }
}

/// The way to a place, in the system's Maps, which takes the mainland's points as its map draws them.
enum Directions {
    static func open(_ place: Place) {
        let point = place.coordinate
        let item = MKMapItem(location: CLLocation(latitude: point.latitude, longitude: point.longitude), address: nil)
        item.name = place.name
        item.openInMaps(launchOptions: [MKLaunchOptionsDirectionsModeKey: MKLaunchOptionsDirectionsModeDefault])
    }
}
