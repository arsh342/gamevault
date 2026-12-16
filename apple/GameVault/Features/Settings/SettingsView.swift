import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var app
    @State private var name = ""
    @State private var nameLoaded = false
    @State private var confirmReset = false
    @State private var resetError: String?
    @FocusState private var nameFocused: Bool

    private var appVersion: String {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(version) (\(build))"
    }

    private var showsHaptics: Bool {
        #if os(iOS)
        UIDevice.current.userInterfaceIdiom == .phone
        #else
        false
        #endif
    }

    var body: some View {
        @Bindable var app = app
        Form {
            Section("Appearance") {
                Picker("Theme", selection: $app.settings.theme) {
                    ForEach(Theme.allCases, id: \.self) { theme in
                        Text(theme.title).tag(theme)
                    }
                }
                .pickerStyle(.segmented)
            }
            .listRowBackground(Tokens.Palette.surface)

            Section {
                Toggle(isOn: $app.settings.sound) {
                    Label("Sound", systemImage: "speaker.wave.2.fill")
                }
                if showsHaptics {
                    Toggle(isOn: $app.settings.haptics) {
                        Label("Haptics", systemImage: "iphone.radiowaves.left.and.right")
                    }
                }
            } header: {
                Text("Sound & haptics")
            }
            .listRowBackground(Tokens.Palette.surface)

            Section {
                TextField("Your name", text: $name)
                    .focused($nameFocused)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.words)
                    #endif
                    .submitLabel(.done)
                    .onSubmit(commitName)
            } header: {
                Text("Player name")
            } footer: {
                Text("Used for you in games against the AI.")
            }
            .listRowBackground(Tokens.Palette.surface)

            Section {
                HStack(spacing: Tokens.Space.m) {
                    Label("All stats", systemImage: "chart.bar.fill")
                    Spacer(minLength: Tokens.Space.s)
                    Button { confirmReset = true } label: {
                        Label("Reset", systemImage: "arrow.counterclockwise")
                    }
                    .buttonStyle(SlabButtonStyle(colors: .danger, minHeight: 44, fullWidth: false, role: .callout))
                    .accessibilityLabel(Text("Reset all stats"))
                }
                .padding(.vertical, Tokens.Space.xs)
            } header: {
                Text("Data")
            } footer: {
                Text("Clears results for every game. Settings are kept.")
            }
            .listRowBackground(Tokens.Palette.surface)

            Section("About") {
                LabeledContent("App version", value: appVersion)
                LabeledContent("Game core", value: coreVersion())
                Text("Pixels & Pawns has no ads, no tracking and no analytics.")
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            }
            .listRowBackground(Tokens.Palette.surface)
        }
        .formStyle(.grouped)
        .tint(Tokens.Palette.success)
        .scrollContentBackground(.hidden)
        .background(Tokens.Palette.background.ignoresSafeArea())
        .navigationTitle("Settings")
        .onAppear {
            name = app.settings.playerName
            nameLoaded = true
        }
        .onChange(of: nameFocused) { _, focused in if !focused { commitName() } }
        .onDisappear(perform: commitName)
        .task(id: name) {
            // Save the name shortly after typing stops.
            try? await Task.sleep(for: .milliseconds(600))
            if !Task.isCancelled { commitName() }
        }
        .confirmationDialog("Reset all stats?", isPresented: $confirmReset, titleVisibility: .visible) {
            Button("Reset all stats", role: .destructive) {
                do { try app.resetAllStats() } catch { resetError = error.localizedDescription }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Results for every game will be cleared. This can't be undone.")
        }
        .alert("Couldn't reset stats", isPresented: Binding(get: { resetError != nil }, set: { if !$0 { resetError = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(resetError ?? "")
        }
    }

    private func commitName() {
        guard nameLoaded else { return }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let value = trimmed.isEmpty ? "You" : String(trimmed.prefix(24))
        if app.settings.playerName != value {
            app.settings.playerName = value
        }
    }
}
