import AVKit
import HereKit
import SwiftUI

/// Photos and videos over everything, on black: swiped between, a photo pinched or double-tapped
/// to zoom, a live photo's clip played while it is held.
struct MediaViewer: View {
    let media: [MediaItem]
    @State var index: Int
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        TabView(selection: $index) {
            ForEach(Array(media.enumerated()), id: \.element.uid) { offset, item in
                Group {
                    if item.kind == .video { VideoPage(item: item, shown: offset == index) } else { PhotoPage(item: item) }
                }
                .tag(offset)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: media.count > 1 ? .always : .never))
        .ignoresSafeArea()
        .background(.black)
        .overlay(alignment: .topLeading) {
            Button { dismiss() } label: {
                AppIconView(.close, size: 22).frame(width: 44, height: 44).glassEffect(.regular.interactive(), in: .circle)
            }
            .buttonStyle(.plain)
            .padding(.leading, Space.l)
            .accessibilityLabel(Text("action.close"))
            .accessibilityIdentifier("close")
        }
        .preferredColorScheme(.dark)
        .statusBarHidden()
    }
}

private struct VideoPage: View {
    let item: MediaItem
    let shown: Bool
    @Environment(AppModel.self) private var app
    @State private var player: AVPlayer?

    var body: some View {
        VideoPlayer(player: player)
            .onAppear { if player == nil { player = app.media?.motion(item).map { AVPlayer(url: $0) } } }
            .onChange(of: shown, initial: true) { if shown { player?.play() } else { player?.pause() } }
            .onDisappear { player?.pause() }
    }
}

private struct PhotoPage: View {
    let item: MediaItem
    @Environment(AppModel.self) private var app
    @State private var clip: AVPlayer?

    var body: some View {
        GeometryReader { geometry in
            Zoomable {
                MediaImage(item: item, width: max(geometry.size.width, geometry.size.height), contentMode: .fit)
                    .environment(app)
                    .overlay { if let clip { VideoPlayer(player: clip).disabled(true) } }
            }
        }
        .onLongPressGesture(minimumDuration: 0.3) {
            guard item.kind == .livePhoto, let url = app.media?.motion(item) else { return }
            clip = AVPlayer(url: url)
            clip?.play()
        } onPressingChanged: { pressing in
            if !pressing { clip?.pause(); clip = nil }
        }
    }
}

/// The system's scroll view, for its own pinch, pan and bounce.
private struct Zoomable<Content: View>: UIViewRepresentable {
    @ViewBuilder let content: Content

    func makeCoordinator() -> Coordinator { Coordinator(UIHostingController(rootView: content)) }

    func makeUIView(context: Context) -> UIScrollView {
        let scroll = UIScrollView()
        scroll.delegate = context.coordinator
        scroll.maximumZoomScale = 5
        scroll.showsVerticalScrollIndicator = false
        scroll.showsHorizontalScrollIndicator = false
        scroll.contentInsetAdjustmentBehavior = .never
        let page = context.coordinator.host.view!
        page.backgroundColor = .clear
        page.translatesAutoresizingMaskIntoConstraints = false
        scroll.addSubview(page)
        NSLayoutConstraint.activate([
            page.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor),
            page.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor),
            page.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor),
            page.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor),
            page.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor),
            page.heightAnchor.constraint(equalTo: scroll.frameLayoutGuide.heightAnchor),
        ])
        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.zoom))
        tap.numberOfTapsRequired = 2
        scroll.addGestureRecognizer(tap)
        return scroll
    }

    func updateUIView(_ scroll: UIScrollView, context: Context) { context.coordinator.host.rootView = content }

    final class Coordinator: NSObject, UIScrollViewDelegate {
        let host: UIHostingController<Content>
        init(_ host: UIHostingController<Content>) { self.host = host }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? { host.view }

        @objc func zoom(_ tap: UITapGestureRecognizer) {
            guard let scroll = tap.view as? UIScrollView else { return }
            if scroll.zoomScale > 1 { scroll.setZoomScale(1, animated: true); return }
            let point = tap.location(in: host.view)
            let size = CGSize(width: scroll.bounds.width / 2.5, height: scroll.bounds.height / 2.5)
            scroll.zoom(to: CGRect(x: point.x - size.width / 2, y: point.y - size.height / 2, width: size.width, height: size.height), animated: true)
        }
    }
}
