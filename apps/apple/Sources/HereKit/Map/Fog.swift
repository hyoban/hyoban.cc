import CoreLocation
import Foundation
import MapKit

// The map's fog of war, as the site's (packages/trip-map/src/fog-of-war.ts and
// map/fog-layer.ts) and Android's (ui/map/FogOfWar.kt): a light fog of the page's ink over
// everywhere not been to, thinning over each city been to by the log of how many Moments it
// holds, to `first` of it for one and none from about twenty. The cities are the site's
// `cities.json` (apps/web/src/data/boundaries), each a region with an id; a place on no city,
// on a coast the boundaries were simplified past, lights the nearest within reach.
//
// MapKit draws it as one polygon over the world with a hole for every city lit, and each city
// lit drawn again as thin as it is familiar. What MapKit can't do: the site draws the
// basemap's water over the fog so the sea stays clear, and sweeps the fog in from the edges;
// here the sea is fogged too and the fog fades in.

/// The fog's numbers, as fog-layer.ts's `FOG`.
public enum FogThickness {
    public static let opacity = 0.22
    static let first = 0.6
    static let clear = log(21.0)

    /// How thick the fog is over a city holding [count] Moments.
    public static func of(_ count: Double) -> Double {
        let x = log(1 + count)
        if x <= 0 { return opacity }
        if x <= log(2.0) { return opacity + (opacity * first - opacity) * (x / log(2.0)) }
        if x >= clear { return 0 }
        return opacity * first * (1 - (x - log(2.0)) / (clear - log(2.0)))
    }
}

/// One region of the cities' GeoJSON: its id, and its polygons, each an outer ring then its
/// holes, every ring flat as longitude, latitude, longitude, latitude…
public struct FogRegion: Sendable {
    public let id: String
    public let fogged: Bool
    public let polygons: [[[Double]]]
    /// West, south, east, north.
    public let bounds: [Double]
}

/// The cities lit, and the shapes MapKit draws the fog with.
@MainActor
public final class FogShape {
    /// The world, with a hole for every city lit.
    public let world: MKPolygon
    /// Each city lit, drawn again as thick as it is still unfamiliar.
    public let thinned: [(polygon: MKPolygon, opacity: Double)]
    /// The holes of the cities lit, other cities inside them, fogged as the rest.
    public let enclaves: [MKPolygon]
    public let cities: Int
    public let provinces: Int

    public init(regions: [FogRegion], lit: [String: Double]) {
        var holes: [MKPolygon] = []
        var thinned: [(MKPolygon, Double)] = []
        var enclaves: [MKPolygon] = []
        for region in regions where lit[region.id] != nil {
            let opacity = FogThickness.of(lit[region.id] ?? 1)
            // A city of the mainland, Hong Kong or Macau is drawn on the shifted basemap; Taiwan's are not.
            let shifted = region.id.first?.isNumber == true && !region.id.hasPrefix("71")
            for polygon in region.polygons {
                guard let outer = polygon.first else { continue }
                let shape = Self.polygon(outer, shifted: shifted)
                holes.append(shape)
                if opacity > 0.001 { thinned.append((shape, opacity)) }
                enclaves += polygon.dropFirst().map { Self.polygon($0, shifted: shifted) }
            }
        }
        // The world as map points, a little inside its edges so MapKit doesn't wrap it.
        let world = MKMapRect.world
        let inset = world.width * 0.0001
        let corners = [
            MKMapPoint(x: world.minX + inset, y: world.minY + inset),
            MKMapPoint(x: world.maxX - inset, y: world.minY + inset),
            MKMapPoint(x: world.maxX - inset, y: world.maxY - inset),
            MKMapPoint(x: world.minX + inset, y: world.maxY - inset),
        ]
        self.world = MKPolygon(points: corners, count: corners.count, interiorPolygons: holes)
        self.thinned = thinned
        self.enclaves = enclaves
        cities = lit.count
        provinces = Set(lit.keys.map { $0.prefix(2) }).count
    }

    private static func polygon(_ ring: [Double], shifted: Bool) -> MKPolygon {
        var coordinates: [CLLocationCoordinate2D] = []
        coordinates.reserveCapacity(ring.count / 2)
        var index = 0
        while index + 1 < ring.count {
            let point = CLLocationCoordinate2D(latitude: ring[index + 1], longitude: ring[index])
            coordinates.append(shifted ? ChinaShift.gcj(point) : point)
            index += 2
        }
        return MKPolygon(coordinates: coordinates, count: coordinates.count)
    }
}

/// Reading the cities, and which of them the places been to light.
public enum Fog {
    /// The regions of the GeoJSON collection.
    public static func parse(_ data: Data) -> [FogRegion]? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let features = root["features"] as? [[String: Any]] else { return nil }
        return features.compactMap { feature in
            guard let properties = feature["properties"] as? [String: Any],
                  let geometry = feature["geometry"] as? [String: Any],
                  let coordinates = geometry["coordinates"] as? [Any] else { return nil }
            let id = (properties["id"] as? String) ?? (properties["id"] as? NSNumber)?.stringValue ?? ""
            let polygons: [[[Double]]]
            if geometry["type"] as? String == "MultiPolygon" {
                polygons = coordinates.compactMap { ($0 as? [Any])?.map(ring) }
            } else {
                polygons = [coordinates.map(ring)]
            }
            var bounds = [Double.infinity, .infinity, -Double.infinity, -Double.infinity]
            for polygon in polygons {
                guard let outer = polygon.first else { continue }
                var index = 0
                while index + 1 < outer.count {
                    bounds[0] = min(bounds[0], outer[index])
                    bounds[1] = min(bounds[1], outer[index + 1])
                    bounds[2] = max(bounds[2], outer[index])
                    bounds[3] = max(bounds[3], outer[index + 1])
                    index += 2
                }
            }
            return FogRegion(id: id, fogged: properties["fogged"] as? Bool ?? false, polygons: polygons, bounds: bounds)
        }
    }

    private static func ring(_ value: Any) -> [Double] {
        guard let points = value as? [[Any]] else { return [] }
        var flat: [Double] = []
        flat.reserveCapacity(points.count * 2)
        for point in points where point.count >= 2 {
            flat.append((point[0] as? NSNumber)?.doubleValue ?? 0)
            flat.append((point[1] as? NSNumber)?.doubleValue ?? 0)
        }
        return flat
    }

    /// The cities holding [places] (longitude, latitude, weight), and how much each holds.
    public static func lit(_ regions: [FogRegion], places: [(Double, Double, Double)]) -> [String: Double] {
        let candidates = regions.filter { !$0.fogged }
        var lit: [String: Double] = [:]
        for (x, y, weight) in places {
            let found = candidates.first { region in
                x >= region.bounds[0] && x <= region.bounds[2] && y >= region.bounds[1] && y <= region.bounds[3]
                    && region.polygons.contains { polygon in
                        guard let outer = polygon.first else { return false }
                        return contains(outer, x, y) && !polygon.dropFirst().contains { contains($0, x, y) }
                    }
            } ?? nearest(candidates, x, y)
            if let found { lit[found.id, default: 0] += weight }
        }
        return lit
    }

    /// About 10 km, in degrees: how far a place on no city may be from the nearest one's edge.
    private static let reach = 0.1

    private static func nearest(_ regions: [FogRegion], _ x: Double, _ y: Double) -> FogRegion? {
        var best = reach
        var nearest: FogRegion?
        for region in regions {
            let b = region.bounds
            if x < b[0] - best || x > b[2] + best || y < b[1] - best || y > b[3] + best { continue }
            for ring in region.polygons.joined() {
                var index = 2
                while index + 1 < ring.count {
                    let distance = segmentDistance(x, y, ring[index - 2], ring[index - 1], ring[index], ring[index + 1])
                    if distance < best {
                        best = distance
                        nearest = region
                    }
                    index += 2
                }
            }
        }
        return nearest
    }

    private static func segmentDistance(_ x: Double, _ y: Double, _ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double) -> Double {
        let length = (x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1)
        let t = length == 0 ? 0 : max(0, min(1, ((x - x1) * (x2 - x1) + (y - y1) * (y2 - y1)) / length))
        return hypot(x - (x1 + t * (x2 - x1)), y - (y1 + t * (y2 - y1)))
    }

    /// Even-odd: whether a ray east from the point crosses the ring an odd number of times.
    private static func contains(_ ring: [Double], _ x: Double, _ y: Double) -> Bool {
        var inside = false
        let count = ring.count / 2
        var previous = count - 1
        for index in 0 ..< count {
            let x1 = ring[index * 2], y1 = ring[index * 2 + 1]
            let x2 = ring[previous * 2], y2 = ring[previous * 2 + 1]
            if (y1 > y) != (y2 > y), x < (x2 - x1) * (y - y1) / (y2 - y1) + x1 { inside.toggle() }
            previous = index
        }
        return inside
    }
}
