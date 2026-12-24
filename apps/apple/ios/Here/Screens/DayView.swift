import HereKit
import SwiftUI

/// One day whole, from its morning; the toolbar goes to the days before and after that hold anything.
struct DayView: View {
    @State var key: String
    @Environment(AppModel.self) private var app

    var body: some View {
        let day = app.day(key)
        ScrollView {
            if day.runs.isEmpty {
                Text("day.empty").textStyle(TextStyles.body).foregroundStyle(Ink.tx2).padding(.top, 160)
            } else {
                ChatDayView(day: day, opensDay: false).padding(.bottom, Space.xl)
            }
        }
        .background(Ink.bg)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            step(to: app.days.first { $0.key < key }, icon: .chevronLeft, label: "day.earlier")
            step(to: app.days.last { $0.key > key }, icon: .chevronRight, label: "day.later")
        }
    }

    private func step(to day: ChatDay?, icon: AppIcon, label: LocalizedStringKey) -> some View {
        Button { if let day { key = day.key } } label: { AppIconView(icon, size: 22) }
            .disabled(day == nil)
            .accessibilityLabel(Text(label))
    }
}
