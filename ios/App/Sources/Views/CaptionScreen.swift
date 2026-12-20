import CaptionCore
import SwiftUI

/// The first and main screen: captions as large as possible, the buttons below or beside them.
struct CaptionScreen: View {

    private enum Sheet: Identifiable {
        case conversationName
        case speaker(SpeakerLabels.Label, session: Int)

        var id: String {
            switch self {
            case .conversationName: return "name"
            case .speaker(let label, let session): return "\(session)/\(label.speaker)"
            }
        }
    }

    @ObservedObject var model: CaptionModel
    @Environment(\.verticalSizeClass) private var height
    @AppStorage(Settings.textSizeKey) private var step = Settings.defaultTextSize
    @State private var isFollowing = true
    @State private var sheet: Sheet?
    @State private var showsSaved = false

    private var size: Double { Settings.textSizes[min(max(step, 0), Settings.textSizes.count - 1)] }

    var body: some View {
        Group {
            if model.edit != nil {
                EditScreen(model: model, size: size)
            } else if height == .compact {
                HStack(spacing: 0) {
                    captions
                    ScrollView { tools(columns: 2) }.frame(width: 190)
                }
            } else {
                VStack(spacing: 0) {
                    captions
                    tools(columns: 4)
                }
            }
        }
        .background(Color.black.ignoresSafeArea())
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .sheet(item: $sheet, content: nameSheet)
        .fullScreenCover(isPresented: $showsSaved) { SavedScreen(model: model) }
    }

    private var captions: some View {
        VStack(spacing: 0) {
            StatusView(model: model)
            ZStack {
                CaptionList(rows: model.rows, live: model.live, size: size, isFollowing: $isFollowing,
                            onSpeaker: { sheet = .speaker($0, session: model.sessionNumber) },
                            onEdit: { model.startEditing($0) })
                if model.rows.isEmpty && model.live.isEmpty { empty }
            }
            .overlay(alignment: .bottom) { if !isFollowing { toNewest } }
            .notices(model, at: .top)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var empty: some View {
        ViewThatFits(in: .vertical) {
            emptyText(size: size)
            emptyText(size: 22)
        }
        .allowsHitTesting(false)
    }

    private func emptyText(size: Double) -> some View {
        VStack(spacing: 16) {
            Text("Cứ nói, chữ sẽ hiện ở đây").font(.system(size: size, weight: .medium))
                .foregroundStyle(Style.faint).multilineTextAlignment(.center)
            Text("Vuong Dao Nghe").font(.footnote).foregroundStyle(Style.faint)
                .accessibilityIdentifier("author")
        }
        .padding()
    }

    private var toNewest: some View {
        Button { isFollowing = true } label: {
            Label("Về câu mới nhất", systemImage: "arrow.down").font(.title3.bold())
                .padding(.horizontal, 20).frame(minHeight: 52)
                .background(Style.live, in: Capsule()).foregroundStyle(.black)
        }
        .padding(.bottom, 12)
        .accessibilityIdentifier("toNewest")
    }

    // --- buttons ---

    private func tools(columns: Int) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: columns), spacing: 8) {
            if model.state == .listening {
                ToolButton(title: "Tạm dừng", icon: "pause.fill", id: "pause", tint: Style.warning) { model.pause() }
            } else {
                ToolButton(title: "Nghe tiếp", icon: "mic.fill", id: "resume", tint: Style.live) { model.listen() }
            }
            ToolButton(title: "Bản mới", icon: "plus", id: "new") {
                model.startNew()
                isFollowing = true
            }
            ToolButton(title: "Bản đã lưu", icon: "folder", id: "saved") { showsSaved = true }
            ToolButton(title: "Đặt tên", icon: "tag", id: "name") { sheet = .conversationName }
            ToolButton(title: "Chọn / Sửa", icon: "character.cursor.ibeam", id: "edit") { model.startEditing() }
            ToolButton(title: "Chép hết", icon: "doc.on.doc", id: "copyAll") { model.copyAll() }
            ToolButton(title: "Chữ nhỏ", icon: "textformat.size.smaller", id: "smaller") { step = max(0, step - 1) }
                .disabled(step <= 0).opacity(step <= 0 ? 0.4 : 1)
            ToolButton(title: "Chữ to", icon: "textformat.size.larger", id: "larger") {
                step = min(Settings.textSizes.count - 1, step + 1)
            }
            .disabled(step >= Settings.textSizes.count - 1)
            .opacity(step >= Settings.textSizes.count - 1 ? 0.4 : 1)
        }
        .padding(8)
    }

    @ViewBuilder private func nameSheet(_ sheet: Sheet) -> some View {
        switch sheet {
        case .conversationName:
            NameSheet(title: "Đặt tên bản này", hint: "Ví dụ: Gọi với An. Để trống thì dùng ngày giờ làm tên.",
                      value: model.name, maxLength: TranscriptStore.maxNameLength) { model.setName($0) }
        case .speaker(let label, let session):
            NameSheet(title: "Đổi tên “\(label.name)”", hint: "Để trống thì dùng tên mặc định",
                      value: model.recorder.speakerNames[label.speaker] ?? "",
                      maxLength: TranscriptStore.maxSpeakerNameLength) {
                model.rename(label, session: session, to: $0)
            }
        }
    }
}
