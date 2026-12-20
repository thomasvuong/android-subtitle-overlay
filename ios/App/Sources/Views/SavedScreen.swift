import CaptionCore
import SwiftUI

/// All saved conversations by day. Listening goes on behind it.
struct SavedScreen: View {
    @ObservedObject var model: CaptionModel
    @Environment(\.dismiss) private var dismiss
    @State private var days: [Day]?
    @State private var showsVoices = false

    struct Day: Identifiable {
        let id: String
        var sessions: [TranscriptStore.Session]
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(days ?? []) { day in
                    Section {
                        ForEach(day.sessions) { session in
                            SavedRow(model: model, session: session) { await load() }
                        }
                    } header: {
                        Text(day.id).font(.headline).textCase(nil).foregroundStyle(Style.live)
                    }
                }
                Section {} footer: {
                    Text("Vuong Dao Nghe").frame(maxWidth: .infinity).accessibilityIdentifier("authorSaved")
                }
            }
            .overlay { if days?.isEmpty == true { empty } }
            .notices(model)
            .navigationTitle("Bản đã lưu")
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(for: String.self) { DetailScreen(model: model, id: $0) }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Đóng") { dismiss() }.accessibilityIdentifier("closeSaved")
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("Giọng đã nhớ") { showsVoices = true }.accessibilityIdentifier("voices")
                }
            }
        }
        .task { await load() }
        .onAppear { if days != nil { Task { await load() } } }
        .onChange(of: model.rows.count) { _ in Task { await load() } }
        .sheet(isPresented: $showsVoices) { VoicesSheet(model: model) }
        .preferredColorScheme(.dark)
    }

    private var empty: some View {
        Text("Chưa có bản nào. Mở app và nói, app sẽ tự lưu lại.")
            .font(.title3).foregroundStyle(Style.faint).multilineTextAlignment(.center).padding()
            .accessibilityIdentifier("emptySaved")
    }

    private func load() async {
        let sessions = await SavedWork(model: model).list()
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        var next: [Day] = []
        for session in sessions {
            let day = TranscriptStore.dayLabel(session.startMillis, now: now)
            if next.last?.id == day { next[next.count - 1].sessions.append(session) } else {
                next.append(Day(id: day, sessions: [session]))
            }
        }
        days = next
    }
}

private struct SavedRow: View {
    let model: CaptionModel
    let session: TranscriptStore.Session
    let reload: () async -> Void

    @StateObject private var actions = SessionActions()

    var body: some View {
        HStack {
            NavigationLink(value: session.id) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(session.displayName).font(.title3.bold()).foregroundStyle(Style.text)
                    Text(meta).font(.body).foregroundStyle(Style.faint).lineLimit(2)
                }
                .padding(.vertical, 4)
            }
            .accessibilityIdentifier("session")
            Menu {
                Button("Đổi tên", systemImage: "pencil") { actions.isRenaming = true }
                Button("Chia sẻ", systemImage: "square.and.arrow.up") { actions.isSharing = true }
                Button("Xoá", systemImage: "trash", role: .destructive) { actions.isDeleting = true }
            } label: {
                Image(systemName: "ellipsis.circle").font(.title2).frame(width: 44, height: 44)
            }
            .accessibilityLabel("Đổi tên, chia sẻ, xoá \(session.displayName)")
            .accessibilityIdentifier("sessionMenu")
        }
        .sessionDialogs(actions, model: model, session: session) { _ in Task { await reload() } }
    }

    private var meta: String {
        "\(TranscriptText.time(session.startMillis)) · \(session.lineCount) câu"
            + (session.preview.isEmpty ? "" : " · \(session.preview)")
    }
}

private extension Button where Label == SwiftUI.Label<Text, Image> {
    /// The same as in iOS 17.
    init(_ title: String, systemImage: String, role: ButtonRole? = nil, action: @escaping () -> Void) {
        self.init(role: role, action: action) { SwiftUI.Label(title, systemImage: systemImage) }
    }
}
