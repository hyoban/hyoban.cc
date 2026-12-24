import HereKit
import MapKit
import SwiftUI

// Every map in the app is this one, over MKMapView, which gathers close places and draws many
// lines at once where SwiftUI's Map can't. Its points are already shifted onto the basemap
// (HereKit's ChinaShift).

/// A place on the map: a photo taken there ringed in its year's colour, or a balloon.
struct MapPin: Hashable {
    let id: String
    let name: String
    let point: CLLocationCoordinate2D
    let color: Color
    let icon: AppIcon
    let photo: MediaItem?
    /// Only planned, not been to.
    let faded: Bool

    init(_ place: PlaceSummary, color: Color, photo: MediaItem?, faded: Bool = false) {
        id = place.id
        name = place.place.name
        point = place.place.coordinate
        icon = place.place.icon
        self.color = color
        self.photo = photo
        self.faded = faded
    }

    static func == (a: MapPin, b: MapPin) -> Bool {
        a.id == b.id && a.name == b.name && a.color == b.color && a.icon.name == b.icon.name && a.photo?.uid == b.photo?.uid && a.faded == b.faded
            && a.point.latitude == b.point.latitude && a.point.longitude == b.point.longitude
    }

    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

/// A trip's route, faded while another is chosen: a line keeps one width whatever is chosen.
struct MapRoute: Equatable {
    let id: String
    let segments: [RouteSegment]
    let color: Color
    var faded = false

    init(_ trip: TripSummary, color: Color, faded: Bool = false) {
        id = trip.id
        segments = trip.segments
        self.color = color
        self.faded = faded
    }
}

/// What to bring into view, once for each [id].
struct MapFrame: Equatable {
    let id: String
    let points: [CLLocationCoordinate2D]
    static func == (a: MapFrame, b: MapFrame) -> Bool { a.id == b.id }
}

struct HereMap: UIViewRepresentable {
    let pins: [MapPin]
    let lines: [MapRoute]
    let frame: MapFrame?
    var insets = UIEdgeInsets(top: 72, left: 48, bottom: 160, right: 48)
    var chosen: String?
    /// A pin tapped only leads elsewhere, and can be tapped again.
    var onlyLeads = false
    let onChoose: (MapChoice?) -> Void

    @Environment(AppModel.self) private var app

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MKMapView {
        let map = MKMapView()
        map.delegate = context.coordinator
        map.preferredConfiguration = {
            let standard = MKStandardMapConfiguration()
            standard.pointOfInterestFilter = .excludingAll
            return standard
        }()
        map.register(PhotoPinView.self, forAnnotationViewWithReuseIdentifier: "photo")
        map.register(BalloonView.self, forAnnotationViewWithReuseIdentifier: "balloon")
        map.register(PhotoPinView.self, forAnnotationViewWithReuseIdentifier: "photo stack")
        map.register(StackView.self, forAnnotationViewWithReuseIdentifier: "stack")
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self

        if coordinator.lines != lines {
            map.removeOverlays(map.overlays)
            for route in lines {
                for segment in route.segments {
                    let line = RouteLine(coordinates: segment.line, count: segment.line.count)
                    line.color = UIColor(route.color).withAlphaComponent(route.faded ? 0.22 : 0.9)
                    line.dashed = segment.straight
                    map.addOverlay(line, level: .aboveRoads)
                }
            }
            coordinator.lines = lines
        }

        if coordinator.pins != pins {
            let shown = map.annotations.compactMap { $0 as? PinAnnotation }
            let kept = Set(shown.map(\.pin)), wanted = Set(pins)
            map.removeAnnotations(shown.filter { !wanted.contains($0.pin) })
            map.addAnnotations(pins.filter { !kept.contains($0) }.map(PinAnnotation.init))
            coordinator.pins = pins
        }

        if let frame, coordinator.framed != frame.id, !frame.points.isEmpty {
            let first = coordinator.framed == nil
            // Before it is laid out a map can't fit anything.
            guard map.bounds.width > 0 else {
                DispatchQueue.main.async { map.setNeedsLayout(); self.fit(map, frame, coordinator, animated: false) }
                return
            }
            fit(map, frame, coordinator, animated: !first)
        }

        let selected = map.selectedAnnotations.compactMap { ($0 as? PinAnnotation)?.pin.id }.first
        if selected != chosen {
            coordinator.quiet = true
            map.selectedAnnotations.forEach { map.deselectAnnotation($0, animated: true) }
            if let chosen, let annotation = map.annotations.first(where: { ($0 as? PinAnnotation)?.pin.id == chosen }) {
                map.selectAnnotation(annotation, animated: true)
            }
            coordinator.quiet = false
        }
    }

    private func fit(_ map: MKMapView, _ frame: MapFrame, _ coordinator: Coordinator, animated: Bool) {
        guard coordinator.framed != frame.id, let rect = Geo.rect(frame.points, margin: 0) else { return }
        coordinator.framed = frame.id
        map.setVisibleMapRect(rect, edgePadding: insets, animated: animated)
    }

    final class Coordinator: NSObject, MKMapViewDelegate {
        var parent: HereMap
        var pins: [MapPin] = []
        var lines: [MapRoute] = []
        var framed: String?
        /// While the page, not a tap, changes what is chosen.
        var quiet = false

        init(_ parent: HereMap) { self.parent = parent }

        func mapView(_ map: MKMapView, viewFor annotation: any MKAnnotation) -> MKAnnotationView? {
            if let stack = annotation as? MKClusterAnnotation {
                let pins = stack.memberAnnotations.compactMap { ($0 as? PinAnnotation)?.pin }
                let top = pins.first { $0.photo != nil }
                let view = map.dequeueReusableAnnotationView(withIdentifier: top == nil ? "stack" : "photo stack", for: stack)
                if let top { (view as? PhotoPinView)?.show(top, count: pins.count, from: parent.app.media) }
                return view
            }
            guard let annotation = annotation as? PinAnnotation else { return nil }
            let view = map.dequeueReusableAnnotationView(withIdentifier: annotation.pin.photo == nil ? "balloon" : "photo", for: annotation)
            (view as? PhotoPinView)?.show(annotation.pin, from: parent.app.media)
            return view
        }

        func mapView(_ map: MKMapView, didSelect annotation: any MKAnnotation) {
            if let stack = annotation as? MKClusterAnnotation {
                map.deselectAnnotation(stack, animated: false)
                let points = stack.memberAnnotations.map(\.coordinate)
                guard let rect = Geo.rect(points, margin: 0.1, least: 200) else { return }
                map.setVisibleMapRect(rect, edgePadding: parent.insets, animated: true)
            } else if let pin = (annotation as? PinAnnotation)?.pin, !quiet {
                if parent.onlyLeads { map.deselectAnnotation(annotation, animated: false) }
                parent.onChoose(.place(pin.id))
            }
        }

        func mapView(_ map: MKMapView, didDeselect annotation: any MKAnnotation) {
            guard !quiet, let pin = (annotation as? PinAnnotation)?.pin, parent.chosen == pin.id else { return }
            // Another place may be chosen in the same tap; only an empty map closes the card.
            DispatchQueue.main.async { if map.selectedAnnotations.isEmpty, self.parent.chosen == pin.id { self.parent.onChoose(nil) } }
        }

        func mapView(_ map: MKMapView, rendererFor overlay: any MKOverlay) -> MKOverlayRenderer {
            guard let line = overlay as? RouteLine else { return MKOverlayRenderer(overlay: overlay) }
            let renderer = MKPolylineRenderer(polyline: line)
            renderer.strokeColor = line.color
            renderer.lineWidth = 3
            renderer.lineCap = .round
            renderer.lineJoin = .round
            if line.dashed { renderer.lineDashPattern = [2, 7] }
            return renderer
        }
    }
}

private nonisolated final class RouteLine: MKPolyline {
    var color = UIColor.gray
    var dashed = false
}

final class PinAnnotation: NSObject, MKAnnotation {
    let pin: MapPin
    let coordinate: CLLocationCoordinate2D
    let title: String?

    init(_ pin: MapPin) {
        self.pin = pin
        coordinate = pin.point
        title = pin.name
    }
}

/// A photo in a ring of its place's year; over a stack of places, with how many they are.
private final class PhotoPinView: MKAnnotationView {
    private let picture = UIImageView()
    private let badge = UILabel()
    private var loading: Task<Void, Never>?

    override init(annotation: (any MKAnnotation)?, reuseIdentifier: String?) {
        super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
        frame = CGRect(x: 0, y: 0, width: 44, height: 44)
        collisionMode = .rectangle
        picture.frame = bounds
        picture.contentMode = .scaleAspectFill
        picture.clipsToBounds = true
        picture.layer.cornerRadius = 12
        picture.layer.cornerCurve = .continuous
        picture.layer.borderWidth = 2.5
        picture.backgroundColor = UIColor(Ink.fill)
        addSubview(picture)
        badge.font = .monospacedDigitSystemFont(ofSize: 12, weight: .semibold)
        badge.textAlignment = .center
        badge.textColor = .white
        badge.clipsToBounds = true
        badge.layer.cornerRadius = 10
        addSubview(badge)
    }

    required init?(coder: NSCoder) { fatalError("Not from a nib") }

    func show(_ pin: MapPin, count: Int = 1, from media: MediaURLs?) {
        clusteringIdentifier = count > 1 ? nil : "place"
        displayPriority = .required
        badge.isHidden = count < 2
        badge.text = "\(count)"
        badge.backgroundColor = UIColor(pin.color)
        let width = max(20, badge.intrinsicContentSize.width + 10)
        badge.frame = CGRect(x: bounds.maxX - width + 8, y: -8, width: width, height: 20)
        picture.layer.borderColor = UIColor(pin.color).cgColor
        alpha = pin.faded ? 0.55 : 1
        accessibilityLabel = count > 1 ? String(localized: "map.stack \(count)") : pin.name
        picture.image = nil
        loading?.cancel()
        guard let photo = pin.photo, let url = media?.still(photo, width: 480) else { return }
        loading = Task { [weak self] in
            let image = await ImagePipeline.shared.image(url, pixels: 240)
            if !Task.isCancelled { self?.picture.image = image }
        }
    }

    override func setSelected(_ selected: Bool, animated: Bool) {
        super.setSelected(selected, animated: animated)
        zPriority = selected ? .max : .defaultUnselected
        UIView.animate(springDuration: animated ? 0.3 : 0) { self.transform = selected ? CGAffineTransform(scaleX: 1.3, y: 1.3) : .identity }
    }
}

/// A place without a photo: MapKit's balloon in the year's colour with its kind's icon.
private final class BalloonView: MKMarkerAnnotationView {
    override var annotation: (any MKAnnotation)? {
        didSet {
            guard let pin = (annotation as? PinAnnotation)?.pin else { return }
            clusteringIdentifier = "place"
            displayPriority = .required
            markerTintColor = UIColor(pin.color)
            glyphImage = pin.icon.image(size: 20)
            alpha = pin.faded ? 0.55 : 1
        }
    }
}

/// Places without photos too close to tell apart, and how many.
private final class StackView: MKMarkerAnnotationView {
    override var annotation: (any MKAnnotation)? {
        didSet {
            guard let stack = annotation as? MKClusterAnnotation else { return }
            markerTintColor = (stack.memberAnnotations.first as? PinAnnotation).map { UIColor($0.pin.color) }
            glyphText = "\(stack.memberAnnotations.count)"
            titleVisibility = .hidden
            subtitleVisibility = .hidden
            displayPriority = .required
            accessibilityLabel = String(localized: "map.stack \(stack.memberAnnotations.count)")
        }
    }
}
