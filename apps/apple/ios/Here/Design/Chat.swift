import HereKit
import SwiftUI

// The timeline, a trip and a place as a conversation with oneself: what was recorded from the
// right in `fill` bubbles, the bills, charges and rides between from the left in outlined ones,
// each day opening with its date in a capsule.

/// How far a bubble's tail reaches out of its side; every bubble keeps the strip, tail or not.
private nonisolated let tail: CGFloat = 8

/// One day: its date, then its runs.
struct ChatDayView: View {
    let day: ChatDay
    /// In a trip, which of its days this is.
    var number: Int?
    /// At a place, its name isn't said again.
    var showsPlace = true
    /// On a page of more than this day, its date and its lines lead to the day's own.
    var opensDay = true

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    /// A day of plans alone has no page.
    private var opens: Bool { opensDay && app.store.livedByDay[day.key] != nil }

    var body: some View {
        VStack(spacing: Space.s) {
            if opens {
                Button { router.push(.day(day.key)) } label: { capsule }
                    .buttonStyle(.plain)
                    .accessibilityHint(Text("day.whole"))
                    .accessibilityIdentifier("day_\(day.key)")
            } else {
                capsule
            }
            ForEach(day.runs) { run in
                switch run {
                case let .records(records):
                    VStack(alignment: .trailing, spacing: Space.xs) {
                        ForEach(Array(records.enumerated()), id: \.element.id) { index, record in
                            RecordBubble(record: record, joinedAbove: index > 0, joinedBelow: index < records.count - 1, showsPlace: showsPlace)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .trailing)
                case let .lines(lines):
                    LinesBubble(lines: lines, open: opens ? { router.push(.day(day.key)) } : nil)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        // The tails stand in the gutter, the bubbles themselves on the page's edges.
        .padding(.horizontal, Space.gutter(width: 0) - tail)
    }

    private var capsule: some View {
        Text(verbatim: Formats.line(number.map { String(localized: "trip.dayNumber \($0)") }, Formats.day(day.key)))
            .textStyle(TextStyles.caption)
            .foregroundStyle(Ink.tx2)
            .padding(.horizontal, Space.m)
            .padding(.vertical, Space.xs)
            .background(Ink.fill, in: .capsule)
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(.rect)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A bubble: large corners, small ones where it meets another of its run, and on its side a strip
/// where the last of the run curls a tail out of its foot (Android's `BubbleShape`).
nonisolated struct BubbleShape: Shape {
    let sent: Bool
    var joinedAbove = false
    var joinedBelow = false
    var hasTail = true

    func path(in rect: CGRect) -> Path {
        let large = min(Radius.large, rect.height / 2), small = min(Radius.medium, rect.height / 2)
        let right = rect.width - tail, h = rect.height
        let top = joinedAbove ? small : large
        var path = Path()
        // Drawn as the right side's; the left's is its mirror.
        path.move(to: CGPoint(x: large, y: 0))
        path.addArc(tangent1End: CGPoint(x: right, y: 0), tangent2End: CGPoint(x: right, y: h), radius: top)
        if hasTail, !joinedBelow {
            let from = max(top, h - 16)
            path.addLine(to: CGPoint(x: right, y: from))
            path.addCurve(to: CGPoint(x: right + tail, y: h), control1: CGPoint(x: right, y: from + 9), control2: CGPoint(x: right + 2.5, y: h - 1.5))
        } else {
            path.addArc(tangent1End: CGPoint(x: right, y: h), tangent2End: CGPoint(x: 0, y: h), radius: joinedBelow ? small : large)
        }
        path.addArc(tangent1End: CGPoint(x: 0, y: h), tangent2End: CGPoint(x: 0, y: 0), radius: large)
        path.addArc(tangent1End: CGPoint(x: 0, y: 0), tangent2End: CGPoint(x: right, y: 0), radius: large)
        path.closeSubpath()
        return sent ? path : path.applying(CGAffineTransform(a: -1, b: 0, c: 0, d: 1, tx: rect.width, ty: 0))
    }
}

/// A bubble as wide as `share` of its column, up to 420, and its tail's strip: just that if
/// `fills`, else as wide as it needs up to that.
private struct BubbleWidth: Layout {
    let share: CGFloat
    let fills: Bool

    private func proposal(_ proposal: ProposedViewSize) -> ProposedViewSize {
        let column = proposal.replacingUnspecifiedDimensions(by: CGSize(width: 360, height: 0)).width
        return ProposedViewSize(width: min(column * share, 420) + tail, height: nil)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let widest = self.proposal(proposal)
        if fills { return CGSize(width: widest.width!, height: subviews[0].sizeThatFits(widest).height) }
        let whole = subviews[0].sizeThatFits(.unspecified)
        return whole.width <= widest.width! ? whole : subviews[0].sizeThatFits(widest)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews[0].place(at: bounds.origin, proposal: ProposedViewSize(bounds.size))
    }
}

/// A Moment, a meal, a cost or a check-in.
struct RecordBubble: View {
    let record: ChatRecord
    let joinedAbove: Bool
    let joinedBelow: Bool
    let showsPlace: Bool

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router

    private var entry: Entry { record.entry }

    var body: some View {
        let shape = BubbleShape(sent: true, joinedAbove: joinedAbove, joinedBelow: joinedBelow, hasTail: !entry.planned)
        let cost = entry.cost.flatMap { app.isOn($0.isMeal ? .food : .cost) ? $0 : nil }
        let hasFoot = cost != nil || !record.lines.isEmpty
        let fills = !entry.media.isEmpty || hasFoot
        BubbleWidth(share: 0.88, fills: fills) {
            Button { router.push(.moment(entry.uid)) } label: {
                VStack(alignment: .leading, spacing: 0) {
                    if !entry.media.isEmpty { BubblePhotos(media: entry.media) }
                    VStack(alignment: .trailing, spacing: Space.xs) {
                        words(fills: fills)
                        if hasFoot {
                            VStack(spacing: 0) {
                                Rectangle().fill(Ink.border).frame(height: 1).padding(.vertical, Space.xs)
                                if let cost { CostRow(cost: cost) }
                                ForEach(record.lines) { LineRow(line: $0, time: $0.entry.wallTime == entry.wallTime ? .none : .trailing) }
                            }
                        }
                    }
                    .padding(.horizontal, Space.m)
                    .padding(.vertical, Space.s)
                }
                // Its photos keep to the bubble's body, out of the tail's strip.
                .clipShape(UnevenRoundedRectangle(
                    topLeadingRadius: Radius.large, bottomLeadingRadius: 0, bottomTrailingRadius: 0,
                    topTrailingRadius: joinedAbove ? Radius.medium : Radius.large
                ))
                .padding(.trailing, tail)
                .background {
                    // What is only planned has no fill and no tail, a dashed line in their place,
                    // drawn whole once its owner settled it.
                    if entry.planned {
                        shape.stroke(Ink.borderStrong, style: StrokeStyle(lineWidth: 1, dash: entry.locked ? [] : [4, 8 / 3]))
                    } else {
                        shape.fill(Ink.fill)
                    }
                }
            }
            .buttonStyle(PressWash(shape: shape))
            .accessibilityValue(entry.planned ? Text("record.planned") : Text(verbatim: ""))
            .accessibilityIdentifier("record_\(entry.uid)")
        }
    }

    @ViewBuilder
    private func words(fills: Bool) -> some View {
        if let text = entry.text, !text.isEmpty {
            TrailingFoot(words: text, foot: meta, ink: entry.planned ? Ink.tx2 : Ink.tx, fills: fills)
        } else if !entry.part("checkin").isNull, !entry.isMoment, app.isOn(.checkin) {
            HStack(spacing: 6) {
                AppIconView(.pin, size: Size.iconSmall).foregroundStyle(Ink.tx2)
                TrailingFoot(words: entry.part("checkin")["venue"].string ?? place?.name ?? "", foot: meta, ink: entry.planned ? Ink.tx2 : Ink.tx, fills: fills)
            }
        } else {
            Text(verbatim: meta).textStyle(TextStyles.caption).foregroundStyle(Ink.tx3)
        }
    }

    private var place: Place? { entry.place.flatMap { app.store.places[$0] } }

    /// Where, whether it is private, and when. A bare check-in's words are its place already.
    private var meta: String {
        let bare = !entry.part("checkin").isNull && !entry.isMoment
        return Formats.line(
            showsPlace && !bare ? place?.name : nil,
            entry.visibility == .private ? String(localized: "visibility.private") : nil,
            entry.timeSpan
        )
    }
}

/// Words with where and when after the end of their last line when it fits there, on its
/// baseline, else on a line of its own at the right, as a message's time is set.
struct TrailingFoot: View {
    let words: String
    let foot: String
    let ink: Color
    /// As wide as it is given, the foot at that edge; else only as wide as both need.
    let fills: Bool
    @ScaledMetric private var scale: CGFloat = 1

    var body: some View {
        TrailingFootLayout(fills: fills) {
            Text(verbatim: words).textStyle(TextStyles.body).foregroundStyle(ink).lineLimit(8)
            Text(verbatim: foot).textStyle(TextStyles.caption).foregroundStyle(Ink.tx3)
            // Only measured: the words whole, and the words with the foot run on after them.
            Text(verbatim: words).textStyle(TextStyles.body).hidden()
            Text("\(Text(verbatim: words))\(Text(verbatim: "\u{2003}" + foot).font(.system(size: TextStyles.caption.size * scale).monospacedDigit()))")
                .textStyle(TextStyles.body).hidden()
        }
        .multilineTextAlignment(.leading)
    }
}

private struct TrailingFootLayout: Layout {
    let fills: Bool

    private struct Plan {
        let size: CGSize
        let words: CGSize
        let foot: CGPoint
    }

    private func plan(_ proposal: ProposedViewSize, _ views: Subviews) -> Plan {
        let free = ProposedViewSize(width: proposal.width, height: nil)
        let words = views[0].dimensions(in: free), foot = views[1].dimensions(in: free)
        let whole = views[2].sizeThatFits(free), joined = views[3].sizeThatFits(free)
        // It fits if running it on takes no further line, and no line of the words was cut off.
        let inline = whole.height <= words.height + 1 && joined.height <= whole.height + 1
        let y = inline ? words[.lastTextBaseline] - foot[.lastTextBaseline] : words.height + Space.xs
        let width = max(words.width, foot.width, inline ? joined.width : 0)
        return Plan(
            size: CGSize(width: fills ? proposal.width ?? width : min(width, proposal.width ?? .infinity), height: max(words.height, y + foot.height)),
            words: CGSize(width: words.width, height: words.height),
            foot: CGPoint(x: foot.width, y: y)
        )
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        plan(proposal, subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let plan = plan(ProposedViewSize(width: bounds.width, height: nil), subviews)
        subviews[0].place(at: bounds.origin, proposal: ProposedViewSize(plan.words))
        subviews[1].place(at: CGPoint(x: bounds.maxX - plan.foot.x, y: bounds.minY + plan.foot.y), proposal: .unspecified)
        subviews[2].place(at: bounds.origin, proposal: ProposedViewSize(bounds.size))
        subviews[3].place(at: bounds.origin, proposal: ProposedViewSize(bounds.size))
    }
}

/// What a meal or cost went on and came to, at its bubble's foot; how it was is on its page.
private struct CostRow: View {
    let cost: EntryCost

    var body: some View {
        HStack(spacing: Space.s) {
            AppIconView(cost.isMeal ? .food : .receipt, size: Size.iconSmall).foregroundStyle(Ink.tx3)
            Text(verbatim: cost.items.isEmpty ? word(cost.isMeal ? "record.meal" : "record.cost") : Formats.items(cost))
                .foregroundStyle(Ink.tx).lineLimit(1)
            Spacer(minLength: Space.s)
            if let amount = cost.amount { Text(verbatim: Formats.money(amount, cost.currency)).foregroundStyle(Ink.tx).layoutPriority(1) }
        }
        .textStyle(TextStyles.body)
        .frame(minHeight: 32)
        .accessibilityElement(children: .combine)
    }
}

/// A bubble's photos as one block: one, two side by side, or a large one and two beside it with
/// how many more there are.
struct BubblePhotos: View {
    let media: [MediaItem]

    var body: some View {
        HStack(spacing: 2) {
            cell(media[0])
            if media.count == 2 {
                cell(media[1])
            } else if media.count > 2 {
                VStack(spacing: 2) {
                    cell(media[1])
                    cell(media[2]).overlay {
                        if media.count > 3 {
                            Ink.scrim
                            Text(verbatim: "+\(media.count - 3)").textStyle(TextStyles.title).foregroundStyle(Ink.onMedia)
                        }
                    }
                }
            }
        }
        .aspectRatio(media.count == 1 ? 4 / 3 : 3 / 2, contentMode: .fit)
    }

    private func cell(_ item: MediaItem) -> some View {
        MediaImage(item: item, width: media.count == 1 ? 360 : 240)
            .overlay(alignment: .topLeading) { MediaMark(kind: item.kind) }
    }
}

/// What a still stands for: 实况 or 视频.
struct MediaMark: View {
    let kind: MediaItem.Kind

    var body: some View {
        if kind != .image {
            AppIconView(kind == .video ? .play : .live, size: 14)
                .foregroundStyle(Ink.onMedia)
                .padding(5)
                .background(Ink.scrim, in: .circle)
                .padding(Space.s)
                .accessibilityHidden(false)
                .accessibilityLabel(Text(kind == .video ? "media.video" : "media.live"))
        }
    }
}

/// The bills, charges, rides and ways between records, from the left.
struct LinesBubble: View {
    let lines: [ChatLine]
    let open: (() -> Void)?

    var body: some View {
        let shape = BubbleShape(sent: false)
        BubbleWidth(share: 0.86, fills: lines.count > 1) {
            if let open {
                Button(action: open) { content(shape) }.buttonStyle(PressWash(shape: shape))
            } else {
                content(shape)
            }
        }
    }

    private func content(_ shape: BubbleShape) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(lines) { LineRow(line: $0, time: timed ? .leading : .none) }
        }
        .padding(.horizontal, Space.m)
        .padding(.vertical, Space.xs)
        .padding(.leading, tail)
        .overlay(shape.stroke(Ink.border))
    }

    /// Without a time among them, no column is kept for one.
    private var timed: Bool { lines.contains { $0.time != nil } }
}

extension ChatLine {
    /// When a ride left, or a bill or charge was.
    var time: String? {
        switch kind {
        case .ride: entry.part("transit")["departs"].string.map { String($0.dropFirst(11).prefix(5)) }
        // When a way set out isn't known.
        case .way: nil
        case .bill, .charge: entry.wallTime
        }
    }
}

/// A bill, a charge, a ride or a way on a line.
struct LineRow: View {
    enum TimeColumn { case leading, trailing, none }

    let line: ChatLine
    let time: TimeColumn
    /// On a page, its icon and gap are those of the rows beside it.
    var onPage = false

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        HStack(spacing: onPage ? Space.m : Space.s) {
            if time == .leading { timeText }
            AppIconView(icon, size: onPage ? 22 : Size.iconSmall).foregroundStyle(onPage ? Ink.tx2 : Ink.tx3)
            if typeSize.isAccessibilitySize {
                // With the type this large the figure goes under the words.
                VStack(alignment: .leading, spacing: 0) {
                    words.lineLimit(2)
                    value.textStyle(TextStyles.body)
                }
                Spacer(minLength: 0)
            } else {
                words.lineLimit(1)
                Spacer(minLength: Space.s)
                value.textStyle(TextStyles.body).lineLimit(1).layoutPriority(1)
            }
            if time == .trailing { timeText }
        }
        .frame(minHeight: 32)
        .accessibilityElement(children: .combine)
    }

    private var words: some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
            Text(verbatim: title).textStyle(TextStyles.body).foregroundStyle(Ink.tx)
            if let detail { Text(verbatim: detail).textStyle(TextStyles.caption).foregroundStyle(Ink.tx3) }
        }
    }

    /// A column as wide as any time, so what is beside it lines up from line to line.
    private var timeText: some View {
        Text(verbatim: "00:00").hidden()
            .overlay(alignment: .trailing) { Text(verbatim: line.time ?? "").fixedSize() }
            .textStyle(TextStyles.caption)
            .foregroundStyle(Ink.tx3)
            .layoutPriority(1)
    }

    private var bill: EntryBill? { line.kind == .bill ? EntryBill(line.entry) : nil }
    private var transit: JSON { line.entry.part("transit") }

    private var icon: AppIcon {
        switch line.kind {
        case .ride, .way: line.wayIcon
        case .charge: .batteryCharging
        case .bill: line.charge == nil ? .bill : .batteryCharging
        }
    }

    private var title: String {
        switch line.kind {
        case .ride:
            transit["number"].string ?? word("ride.\(line.by)")
        case .way: word("ride.\(line.by)")
        case .charge: String(localized: "record.charge")
        case .bill: bill?.category ?? String(localized: bill?.isIncome == true ? "record.income" : "record.expense")
        }
    }

    private var detail: String? {
        switch line.kind {
        case .ride: transit["operator"].string
        case .charge, .way: nil
        case .bill: line.charge.flatMap(Formats.energy) ?? bill?.note
        }
    }

    private var value: Text {
        switch line.kind {
        case .ride:
            return Text(verbatim: transit["distanceKm"].double.map { Formats.distance($0 * 1000) } ?? "").foregroundStyle(Ink.tx)
        case .way:
            return Text(verbatim: line.way?.straight.map { String(localized: "way.straight \(Formats.distance($0))") } ?? "").foregroundStyle(Ink.tx)
        case .charge:
            return Text(verbatim: Formats.energy(line.entry) ?? "").foregroundStyle(Ink.tx)
        case .bill:
            guard let bill else { return Text(verbatim: "") }
            if bill.isIncome { return Text(verbatim: "+" + Formats.money(bill.paid, bill.currency)).foregroundStyle(Ink.income) }
            let net = Text(verbatim: Formats.money(bill.net, bill.currency)).foregroundStyle(Ink.tx)
            guard bill.refunded > 0 else { return net }
            let paid = Text(verbatim: Formats.money(bill.paid, bill.currency)).strikethrough().foregroundStyle(Ink.tx3)
            return Text("\(paid) \(net)")
        }
    }
}

/// Where a trip is in the timeline.
struct TripBanner: View {
    let trip: Trip
    @Environment(Router.self) private var router

    var body: some View {
        Button { router.push(.trip(trip.uid)) } label: {
            PlainRow(icon: .route, title: trip.title, detail: Formats.line(Formats.span(trip), String(localized: "trip.days \(trip.days)")), leads: true)
                .padding(.horizontal, Space.l)
                .padding(.vertical, Space.xs)
                .cardSurface()
        }
        .buttonStyle(PressWash(shape: .card))
        .gutter()
        .accessibilityIdentifier("trip_\(trip.uid)")
    }
}
