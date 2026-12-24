import HereKit
import SwiftUI
import UIKit

// How the iPhone wears the design system: its colours, text styles, icons and card surface, from
// HereKit's generated tokens, over the system's bars, sheets and Liquid Glass.

/// The design's colours by its names, each following light and dark. Off the main actor, as
/// SwiftUI resolves them on its rendering thread.
nonisolated enum Ink {
    static let bg = color(\.bg)
    static let surface = color(\.surface)
    static let fill = color(\.fill)
    static let border = color(\.border)
    static let borderStrong = color(\.borderStrong)
    static let tx = color(\.tx)
    static let tx2 = color(\.tx2)
    static let tx3 = color(\.tx3)
    static let accent = color(\.accent)
    static let onAccent = color(\.onAccent)
    static let danger = color(\.danger)
    static let income = color(\.income)
    static let scrim = color(\.scrim)
    static let onMedia = color(\.onMedia)

    private static func color(_ token: KeyPath<Tokens, Color>) -> Color {
        let light = UIColor(Tokens.light[keyPath: token]), dark = UIColor(Tokens.dark[keyPath: token])
        return Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? dark : light })
    }
}

private struct Styled: ViewModifier {
    let style: TextToken
    let strong: Bool
    @ScaledMetric private var scale: CGFloat = 1

    func body(content: Content) -> some View {
        let size = style.size * scale
        content
            .font(.system(size: size, weight: strong ? .semibold : style.weight).monospacedDigit())
            .lineSpacing(max(0, style.lineHeight * scale - UIFont.systemFont(ofSize: size).lineHeight))
    }
}

extension View {
    /// One of the design's six text styles at the reader's size; [strong] is a heading's 600.
    func textStyle(_ style: TextToken, strong: Bool = false) -> some View {
        modifier(Styled(style: style, strong: strong))
    }

    /// The one look of every card and grouped list.
    func cardSurface() -> some View {
        background(Ink.surface, in: .card).overlay(RoundedRectangle.card.strokeBorder(Ink.border))
    }

    /// The design's side margin.
    func gutter() -> some View { padding(.horizontal, Space.gutter(width: 0)) }
}

extension Shape where Self == RoundedRectangle {
    static var card: RoundedRectangle { RoundedRectangle(cornerRadius: Radius.large, style: .continuous) }
    static var medium: RoundedRectangle { RoundedRectangle(cornerRadius: Radius.medium, style: .continuous) }
}

extension AppIcon {
    /// The icon as a template image, for the system's bars and the map's balloons.
    func image(size: CGFloat = 24) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { renderer in
            let context = renderer.cgContext
            context.scaleBy(x: size / 24, y: size / 24)
            context.setLineWidth(AppIcon.stroke)
            context.setLineCap(.round)
            context.setLineJoin(.round)
            context.addPath(strokes.cgPath)
            context.strokePath()
            context.addPath(fills.cgPath)
            context.fillPath()
            context.addPath(holed.cgPath)
            context.fillPath(using: .evenOdd)
        }.withRenderingMode(.alwaysTemplate)
    }
}

/// A press darkens what is pressed, in its own shape.
struct PressWash<S: Shape>: ButtonStyle {
    let shape: S

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .contentShape(shape)
            .overlay(shape.fill(Ink.tx.opacity(configuration.isPressed ? Opacity.press : 0)).allowsHitTesting(false))
            .animation(Springs.effectsFast.animation, value: configuration.isPressed)
    }
}

/// A plain row: an icon, a title and what else is known of it, and where it leads.
struct PlainRow: View {
    let icon: AppIcon
    let title: String
    var detail = ""
    var value = ""
    var leads = false

    var body: some View {
        HStack(spacing: Space.m) {
            AppIconView(icon, size: 22).foregroundStyle(Ink.tx2)
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: title).textStyle(TextStyles.body).foregroundStyle(Ink.tx)
                if !detail.isEmpty { Text(verbatim: detail).textStyle(TextStyles.caption).foregroundStyle(Ink.tx2) }
            }
            Spacer(minLength: Space.m)
            if !value.isEmpty { Text(verbatim: value).textStyle(TextStyles.body).foregroundStyle(Ink.tx) }
            if leads { AppIconView(.chevronRight, size: Size.iconSmall).foregroundStyle(Ink.tx3) }
        }
        .frame(minHeight: Size.touch)
        .padding(.vertical, Space.xs)
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}
