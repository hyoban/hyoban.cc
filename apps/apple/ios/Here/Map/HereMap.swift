import HereKit
import MapKit
import SwiftUI

// Every map in the app is this one, over MKMapView, which gathers close places and draws many
// lines at once where SwiftUI's Map can't. Its points are already shifted onto the basemap
// (HereKit's ChinaShift).

/// A place on the map: a photo taken there with its year's dot, or a balloon.
struct MapPin: Hashable {
    let id: String
    let name: String
    let point: CLLocationCoordinate2D
    let year: Int
    let color: Color
    let icon: AppIcon
    let photo: MediaItem?
    /// How many records are drawn there.
    let count: Int
    /// Only planned, not been to.
    let faded: Bool

    init(_ shown: ShownPlace, year: Int, color: Color, photo: MediaItem?) {
        id = shown.id
        name = shown.place.name
        point = shown.place.coordinate
        icon = shown.place.icon
        count = shown.records.count
        faded = shown.planned
        self.year = year
        self.color = color
        self.photo = photo
    }

    static func == (a: MapPin, b: MapPin) -> Bool {
        a.id == b.id && a.name == b.name && a.color == b.color && a.icon.name == b.icon.name && a.photo?.uid == b.photo?.uid && a.count == b.count
            && a.faded == b.faded && a.point.latitude == b.point.latitude && a.point.longitude == b.point.longitude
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
    var fog: FogShape?
    var dark = false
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
        map.register(PileView.self, forAnnotationViewWithReuseIdentifier: "pile")
        map.register(StackView.self, forAnnotationViewWithReuseIdentifier: "stack")
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self

        if coordinator.fog !== fog || coordinator.dark != dark {
            map.removeOverlays(map.overlays.filter { $0 is FogPolygon })
            // Under the routes, in the page's ink of the theme it is drawn in.
            let ink = UIColor(Ink.tx).resolvedColor(with: UITraitCollection(userInterfaceStyle: dark ? .dark : .light))
            for piece in fog.map({ FogPolygon.pieces($0, ink: ink) }) ?? [] { map.insertOverlay(piece, at: 0, level: .aboveRoads) }
            coordinator.fog = fog
            coordinator.dark = dark
        }

        if coordinator.lines != lines {
            map.removeOverlays(map.overlays.filter { $0 is RouteLine })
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
        var fog: FogShape?
        var dark = false
        var framed: String?
        /// While the page, not a tap, changes what is chosen.
        var quiet = false

        init(_ parent: HereMap) { self.parent = parent }

        func mapView(_ map: MKMapView, viewFor annotation: any MKAnnotation) -> MKAnnotationView? {
            if let stack = annotation as? MKClusterAnnotation {
                // The busiest first, on top of the pile.
                let pins = stack.memberAnnotations.compactMap { ($0 as? PinAnnotation)?.pin }
                    .sorted { ($0.count, $1.name.count, $1.id) > ($1.count, $0.name.count, $0.id) }
                let piles = pins.contains { $0.photo != nil }
                let view = map.dequeueReusableAnnotationView(withIdentifier: piles ? "pile" : "stack", for: stack)
                (view as? PileView)?.show(pins, from: parent.app.media)
                (view as? StackView)?.show(pins)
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
            if let fog = overlay as? FogPolygon {
                let renderer = MKPolygonRenderer(polygon: fog)
                renderer.fillColor = fog.color
                return renderer
            }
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

/// A piece of the fog: the world but the cities lit, a city lit still thinly covered, or one
/// fogged inside another.
private nonisolated final class FogPolygon: MKPolygon {
    var color = UIColor.clear

    @MainActor
    static func pieces(_ shape: FogShape, ink: UIColor) -> [FogPolygon] {
        func piece(_ polygon: MKPolygon, _ opacity: Double) -> FogPolygon {
            let piece = FogPolygon(points: polygon.points(), count: polygon.pointCount, interiorPolygons: polygon.interiorPolygons)
            piece.color = ink.withAlphaComponent(opacity)
            return piece
        }
        return [piece(shape.world, FogThickness.opacity)] + shape.thinned.map { piece($0.polygon, $0.opacity) } + shape.enclaves.map { piece($0, FogThickness.opacity) }
    }
}

/// A photo framed in white, as a print, its place's year behind it until it is read.
private final class PrintView: UIView {
    private let picture = UIImageView()
    private var loading: Task<Void, Never>?

    init(side: CGFloat) {
        super.init(frame: CGRect(x: 0, y: 0, width: side, height: side))
        backgroundColor = .white
        layer.cornerRadius = 10
        layer.cornerCurve = .continuous
        layer.shadowColor = UIColor.black.cgColor
        layer.shadowOpacity = 0.3
        layer.shadowRadius = 3
        layer.shadowOffset = CGSize(width: 0, height: 1)
        layer.shadowPath = UIBezierPath(roundedRect: bounds, cornerRadius: 10).cgPath
        picture.frame = bounds.insetBy(dx: 2, dy: 2)
        picture.contentMode = .scaleAspectFill
        picture.clipsToBounds = true
        picture.layer.cornerRadius = 8
        picture.layer.cornerCurve = .continuous
        addSubview(picture)
    }

    required init?(coder: NSCoder) { fatalError("Not from a nib") }

    func show(_ photo: MediaItem?, color: Color, from media: MediaURLs?) {
        loading?.cancel()
        picture.image = nil
        picture.backgroundColor = UIColor(color)
        guard let photo, let url = media?.still(photo, width: 480) else { return }
        loading = Task { [weak self] in
            let image = await ImagePipeline.shared.image(url, pixels: 240)
            if !Task.isCancelled { self?.picture.image = image }
        }
    }
}

/// Places meet and gather by a frame smaller than what is drawn, so that only a thick crowd
/// does; a finger still finds the whole of it.
private class CrowdedView: MKAnnotationView {
    static let reach: CGFloat = 24

    override init(annotation: (any MKAnnotation)?, reuseIdentifier: String?) {
        super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
        frame = CGRect(x: 0, y: 0, width: Self.reach, height: Self.reach)
        collisionMode = .circle
        displayPriority = .required
        isAccessibilityElement = true
    }

    required init?(coder: NSCoder) { fatalError("Not from a nib") }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool { bounds.insetBy(dx: -10, dy: -10).contains(point) }

    override func setSelected(_ selected: Bool, animated: Bool) {
        super.setSelected(selected, animated: animated)
        zPriority = selected ? .max : .defaultUnselected
        UIView.animate(springDuration: animated ? 0.3 : 0) { self.transform = selected ? CGAffineTransform(scaleX: 1.5, y: 1.5) : .identity }
    }
}

/// A place by the newest photo taken there, its year's dot at the corner.
private final class PhotoPinView: CrowdedView {
    private let print = PrintView(side: 34)
    private let dot = UIView(frame: CGRect(x: 0, y: 0, width: 10, height: 10))

    override init(annotation: (any MKAnnotation)?, reuseIdentifier: String?) {
        super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
        print.center = CGPoint(x: bounds.midX, y: bounds.midY)
        addSubview(print)
        dot.center = CGPoint(x: print.frame.maxX - 2, y: print.frame.maxY - 2)
        dot.layer.cornerRadius = 5
        dot.layer.borderWidth = 1.5
        dot.layer.borderColor = UIColor.white.cgColor
        addSubview(dot)
    }

    required init?(coder: NSCoder) { fatalError("Not from a nib") }

    func show(_ pin: MapPin, from media: MediaURLs?) {
        clusteringIdentifier = "place"
        print.show(pin.photo, color: pin.color, from: media)
        dot.backgroundColor = UIColor(pin.color)
        alpha = pin.faded ? 0.55 : 1
        accessibilityLabel = pin.name
    }
}

/// Places too close to tell apart: the busiest three's prints piled up, and how many records
/// they hold together. Tapped, the map goes in until they part.
private final class PileView: CrowdedView {
    private let prints = (0 ..< 3).map { _ in PrintView(side: 40) }
    private let badge = UILabel()

    override init(annotation: (any MKAnnotation)?, reuseIdentifier: String?) {
        super.init(annotation: annotation, reuseIdentifier: reuseIdentifier)
        // The busiest on top, the next two tilted out behind it.
        let placings: [(x: CGFloat, y: CGFloat, turn: CGFloat, scale: CGFloat)] = [(0, 0, 0, 1), (-8, -2, -9, 0.9), (9, -3, 10, 0.86)]
        for (print, place) in zip(prints, placings).reversed() {
            print.center = CGPoint(x: bounds.midX + place.x, y: bounds.midY + place.y)
            print.transform = CGAffineTransform(rotationAngle: place.turn * .pi / 180).scaledBy(x: place.scale, y: place.scale)
            addSubview(print)
        }
        badge.font = .monospacedDigitSystemFont(ofSize: 11, weight: .semibold)
        badge.textAlignment = .center
        badge.textColor = .white
        badge.clipsToBounds = true
        badge.layer.cornerRadius = 9
        badge.layer.borderWidth = 1.5
        badge.layer.borderColor = UIColor.white.cgColor
        addSubview(badge)
    }

    required init?(coder: NSCoder) { fatalError("Not from a nib") }

    func show(_ pins: [MapPin], from media: MediaURLs?) {
        // Its year is the first any of them was been to.
        let color = pins.min { $0.year < $1.year }?.color ?? Ink.tx3
        let photos = pins.compactMap(\.photo)
        for (index, print) in prints.enumerated() { print.show(index < photos.count ? photos[index] : nil, color: color, from: media) }
        let count = pins.reduce(0) { $0 + $1.count }
        badge.text = "\(count)"
        badge.backgroundColor = UIColor(color)
        let width = max(18, badge.intrinsicContentSize.width + 10)
        badge.frame = CGRect(x: bounds.midX + 34 - width, y: bounds.midY - 32, width: width, height: 18)
        accessibilityLabel = Formats.pile(pins)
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

/// Places without photos too close to tell apart, and how many records they hold together.
private final class StackView: MKMarkerAnnotationView {
    func show(_ pins: [MapPin]) {
        markerTintColor = (pins.min { $0.year < $1.year }?.color).map { UIColor($0) }
        glyphText = "\(pins.reduce(0) { $0 + $1.count })"
        titleVisibility = .hidden
        subtitleVisibility = .hidden
        displayPriority = .required
        accessibilityLabel = Formats.pile(pins)
    }
}

private extension Formats {
    /// `西湖、断桥 5 条记录`, a pile read out.
    static func pile(_ pins: [MapPin]) -> String {
        line(pins.prefix(3).map(\.name).joined(separator: word("list.separator")), String(localized: "place.records \(pins.reduce(0) { $0 + $1.count })"))
    }
}
