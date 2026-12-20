import SwiftUI
import UIKit

/// One quiet line while all is well, a large plain message when the app does not hear.
struct StatusView: View {
    @ObservedObject var model: CaptionModel

    var body: some View {
        switch model.state {
        case .starting:
            line("Đang mở micro…", Style.faint)
        case .listening where model.isMuted:
            banner("Micro đang im lặng hoàn toàn. Có thể app khác đang giữ micro.", button: nil)
        case .listening:
            line(model.isReady ? "Đang nghe" : "Đang nghe, chữ sẽ hiện sau giây lát", Style.live)
        case .paused:
            line("Đã tạm dừng", Style.warning)
        case .interrupted:
            banner("iPhone không cho nghe micro trong lúc gọi điện hoặc khi app khác dùng micro. Xong việc đó, app sẽ nghe lại.",
                   button: ("Nghe lại", "listenAgain", model.listen))
        case .failed(let reason):
            banner("Không nghe được: \(reason)", button: ("Nghe lại", "listenAgain", model.listen))
        case .denied:
            banner("App chưa được phép dùng micro nên không hiện chữ được. Mở Cài đặt và bật Micro.",
                   button: ("Mở Cài đặt", "openSettings", openSettings))
        }
    }

    private func line(_ text: String, _ color: Color) -> some View {
        HStack(spacing: 8) {
            Circle().fill(color).frame(width: 10, height: 10).accessibilityHidden(true)
            Text(text).font(.subheadline.weight(.semibold)).foregroundStyle(color)
                .accessibilityIdentifier("status")
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16).padding(.vertical, 6)
    }

    private func banner(_ text: String, button: (title: String, id: String, action: () -> Void)?) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(text).font(.title2.bold()).fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("status")
            if let button {
                Button(action: button.action) {
                    Text(button.title).font(.title3.bold()).frame(maxWidth: .infinity, minHeight: 52)
                        .background(.black, in: RoundedRectangle(cornerRadius: 12)).foregroundStyle(Style.warning)
                }
                .accessibilityIdentifier(button.id)
            }
        }
        .foregroundStyle(.black)
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Style.warning)
    }

    private func openSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }
}
