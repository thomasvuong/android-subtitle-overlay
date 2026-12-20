import SwiftUI

/// Colours and shapes of the app, as on Android: light text on black.
enum Style {
    static let text = Color(hex: 0xE0E0E0)
    static let live = Color(hex: 0x64B5F6)
    static let faint = Color(hex: 0x9E9E9E)
    static let panel = Color(hex: 0x1E1E1E)
    static let warning = Color(hex: 0xFFD54F)
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255,
                  blue: Double(hex & 0xFF) / 255)
    }
}

/// A large button with a picture above its word.
struct ToolButton: View {
    let title: String
    let icon: String
    let id: String
    var tint = Style.text
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.title3).frame(height: 24)
                Text(title).font(.footnote.weight(.semibold)).multilineTextAlignment(.center)
                    .lineLimit(2).minimumScaleFactor(0.7)
            }
            .frame(maxWidth: .infinity, minHeight: 56)
            .padding(.horizontal, 4)
            .background(Style.panel, in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(tint)
        .accessibilityLabel(title)
        .accessibilityIdentifier(id)
    }
}

/// A choice in a sheet, as wide as the sheet.
struct ChoiceButton: View {
    let title: String
    let id: String
    var role: ButtonRole?
    let action: () -> Void

    var body: some View {
        Button(role: role, action: action) {
            Text(title).font(.title3).multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        }
        .accessibilityIdentifier(id)
    }
}

/// The latest message, with a button that takes the change back.
struct NoticeView: View {
    @ObservedObject var model: CaptionModel

    var body: some View {
        if let notice = model.notice {
            HStack(spacing: 12) {
                Text(notice.text).font(.body).foregroundStyle(.white)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("notice")
                if let undo = notice.undo {
                    Button("Hoàn tác") {
                        model.dismissNotice()
                        undo()
                    }
                    .font(.body.bold()).foregroundStyle(Style.warning).frame(minHeight: 44)
                    .accessibilityIdentifier("undo")
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(Color(hex: 0x37474F), in: RoundedRectangle(cornerRadius: 14))
            .padding(8)
        }
    }
}

extension View {
    /// Messages belong to every screen that covers the captions, too. They get a place of their own
    /// below it, so they never hide a button.
    func notices(_ model: CaptionModel) -> some View {
        VStack(spacing: 0) {
            self
            NoticeView(model: model)
        }
        .background(Color.black.ignoresSafeArea())
    }
}
