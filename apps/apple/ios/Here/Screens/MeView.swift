import HereKit
import SwiftUI

/// 我: where the records come from, what is on the phone, and which kinds of it are shown.
struct MeView: View {
    @Environment(AppModel.self) private var app
    @State private var address = ""
    @State private var token = ""

    var body: some View {
        Form {
            Section("sync.title") {
                TextField("sync.address", text: $address, prompt: Text(verbatim: "https://"))
                    .textContentType(.URL)
                    .keyboardType(.URL)
                    .accessibilityIdentifier("api_address")
                SecureField("sync.token", text: $token)
                    .accessibilityIdentifier("api_token")
                if changed {
                    Button("sync.connect") { Task { await app.connect(address: address, token: token) } }
                        .disabled(AppModel.address(address) == nil || token.isEmpty)
                } else if app.api != nil {
                    Button { Task { await app.sync() } } label: {
                        HStack {
                            Text("sync.now")
                            Spacer()
                            if app.store.phase == .syncing { ProgressView() }
                        }
                    }
                    .disabled(app.store.phase == .syncing)
                }
                if case let .failed(message) = app.store.phase {
                    Text(verbatim: message).foregroundStyle(Ink.danger)
                } else if let at = app.store.syncedAt {
                    LabeledContent("sync.last") { Text(at, format: .dateTime.hour().minute()) }
                }
            }
            .autocorrectionDisabled()
            .textInputAutocapitalization(.never)
            Section("me.onPhone") {
                LabeledContent("me.records", value: app.store.timeline.filter { Conversation.isRecord($0, app.isOn) }.count, format: .number)
                LabeledContent("me.places", value: app.store.places.count, format: .number)
                LabeledContent("me.trips", value: app.store.trips.count, format: .number)
            }
            Section("me.items") {
                ForEach(Self.modules, id: \.self) { module in
                    Toggle(isOn: Binding { app.isOn(module) } set: { app.set(module, on: $0) }) {
                        Text(verbatim: word("module.\(module.rawValue)"))
                    }
                    .tint(Ink.accent)
                }
            }
        }
        .textStyle(TextStyles.body)
        .foregroundStyle(Ink.tx)
        .listRowBackground(Ink.surface)
        .scrollContentBackground(.hidden)
        .background(Ink.bg)
        .navigationTitle("tab.me")
        .onAppear { address = app.apiURL; token = app.token }
    }

    /// The modules this app shows anything of.
    private static let modules: [Module] = [.checkin, .food, .cost, .transit, .ledger, .car]

    private var changed: Bool { address != app.apiURL || token != app.token }
}
