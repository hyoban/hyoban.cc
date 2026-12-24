import HereKit
import ImageIO
import SwiftUI
import UIKit

/// Photos through the shared URL cache, decoded once at the size they are shown.
actor ImagePipeline {
    static let shared = ImagePipeline()

    private let cache = NSCache<NSString, UIImage>()
    private var running: [String: Task<UIImage?, Never>] = [:]
    private let session: URLSession

    private init() {
        cache.totalCostLimit = 96 << 20
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(memoryCapacity: 16 << 20, diskCapacity: 512 << 20)
        session = URLSession(configuration: configuration)
    }

    func image(_ url: URL, pixels: Int) async -> UIImage? {
        let key = "\(url.absoluteString)#\(pixels)"
        if let image = cache.object(forKey: key as NSString) { return image }
        if let task = running[key] { return await task.value }
        let task = Task<UIImage?, Never> { [session] in
            guard let (data, response) = try? await session.data(from: url), (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
            return Self.decode(data, pixels: pixels)
        }
        running[key] = task
        let image = await task.value
        running[key] = nil
        if let image { cache.setObject(image, forKey: key as NSString, cost: Int(image.size.width * image.size.height) * 4) }
        return image
    }

    private nonisolated static func decode(_ data: Data, pixels: Int) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: pixels,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map { UIImage(cgImage: $0) }
    }
}

/// A photo, a live photo's still or a video's frame. Filling, it takes the frame it is given.
struct MediaImage: View {
    let item: MediaItem
    /// About how wide it is shown, in points.
    let width: CGFloat
    var contentMode = ContentMode.fill

    @Environment(AppModel.self) private var app
    @Environment(\.displayScale) private var scale
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        // The picture is laid over a frame of its own, so a filling one never widens what holds it.
        Color.clear
            .overlay {
                if let image {
                    Image(uiImage: image).resizable().aspectRatio(contentMode: contentMode)
                } else if failed {
                    AppIconView(.photoOff).foregroundStyle(Ink.tx3)
                }
            }
            .background(contentMode == .fill ? Ink.fill : .clear)
            .clipped()
            .contentShape(.rect)
            .accessibilityElement()
            .accessibilityAddTraits(.isImage)
            .accessibilityLabel(item.alt.isEmpty ? Text("media.photo") : Text(verbatim: item.alt))
            .task(id: "\(item.uid) \(app.assetsOrigin)") {
                let pixels = Int(width * scale)
                guard let url = app.media?.still(item, width: pixels) else { failed = true; return }
                // The longer side, for a photo that fills a frame of another shape.
                let long = max(1, Double(max(item.width ?? 1, item.height ?? 1)) / Double(max(1, min(item.width ?? 1, item.height ?? 1))))
                image = await ImagePipeline.shared.image(url, pixels: Int(Double(pixels) * min(long, 3)))
                failed = image == nil && !Task.isCancelled
            }
    }
}
