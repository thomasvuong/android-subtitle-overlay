import CaptionCore
import SwiftUI
import UIKit

/// The captions, newest at the bottom. It follows new text until the reader scrolls up.
struct CaptionList: UIViewRepresentable {
    let rows: [SubtitleHistory.Row]
    let live: String
    let size: Double
    @Binding var isFollowing: Bool
    let onSpeaker: (SpeakerLabels.Label) -> Void
    let onEdit: (Int) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> FollowingTable {
        let table = FollowingTable(frame: .zero, style: .plain)
        table.backgroundColor = .black
        table.separatorStyle = .none
        table.allowsSelection = false
        table.estimatedRowHeight = 120
        table.contentInset.bottom = 12
        table.accessibilityIdentifier = "captions"
        table.delegate = context.coordinator
        table.register(UITableViewCell.self, forCellReuseIdentifier: "line")
        context.coordinator.attach(table)
        return table
    }

    func updateUIView(_ table: FollowingTable, context: Context) {
        context.coordinator.update(self)
    }

    final class Coordinator: NSObject, UITableViewDelegate {
        private static let liveId = -1
        private static let nearEnd = 24.0

        private var list: CaptionList
        private weak var table: FollowingTable?
        private var source: UITableViewDiffableDataSource<Int, Int>?
        private var shown: [Int: SubtitleHistory.Row] = [:]

        init(_ list: CaptionList) {
            self.list = list
        }

        func attach(_ table: FollowingTable) {
            self.table = table
            table.onResize = { [weak self] in self?.follow() }
            source = UITableViewDiffableDataSource(tableView: table) { [weak self] table, path, id in
                let cell = table.dequeueReusableCell(withIdentifier: "line", for: path)
                cell.backgroundColor = .black
                self?.fill(cell, id)
                return cell
            }
            source?.defaultRowAnimation = .none
        }

        private func fill(_ cell: UITableViewCell, _ id: Int) {
            let list = list
            cell.contentConfiguration = UIHostingConfiguration {
                if id == Self.liveId {
                    LiveLine(text: list.live, size: list.size)
                } else if let row = shown[id] {
                    CaptionLine(row: row, size: list.size, onSpeaker: list.onSpeaker) { list.onEdit(id) }
                }
            }
            .margins(.vertical, 6)
        }

        func update(_ next: CaptionList) {
            let old = list
            list = next
            var changed = next.rows.filter { row in shown[row.id].map { $0 != row } ?? false }.map(\.id)
            if old.size != next.size { changed = next.rows.map(\.id) + [Self.liveId] }
            if old.live != next.live { changed.append(Self.liveId) }
            shown = Dictionary(uniqueKeysWithValues: next.rows.map { ($0.id, $0) })

            var snapshot = NSDiffableDataSourceSnapshot<Int, Int>()
            snapshot.appendSections([0])
            snapshot.appendItems(next.rows.map(\.id) + (next.live.isEmpty ? [] : [Self.liveId]))
            let before = Set(source?.snapshot().itemIdentifiers ?? [])
            let still = Set(snapshot.itemIdentifiers).intersection(before)
            snapshot.reconfigureItems(Set(changed).intersection(still).sorted())
            if Set(snapshot.itemIdentifiers) == before && changed.isEmpty {
                if next.isFollowing && !old.isFollowing {
                    if let table { table.setContentOffset(table.contentOffset, animated: false) } // ends a swipe
                    follow()
                }
                return
            }
            source?.apply(snapshot, animatingDifferences: false)
            follow()
        }

        /// Never while a finger holds the text.
        private func follow() {
            guard list.isFollowing, let table, !table.isTracking, !table.isDecelerating else { return }
            table.layoutIfNeeded()
            guard table.numberOfSections > 0 else { return } // nothing was shown yet
            let count = table.numberOfRows(inSection: 0)
            guard count > 0 else { return }
            let last = IndexPath(row: count - 1, section: 0)
            table.scrollToRow(at: last, at: .bottom, animated: false)
            table.layoutIfNeeded() // now the real heights are known
            table.scrollToRow(at: last, at: .bottom, animated: false)
        }

        func scrollViewDidScroll(_ view: UIScrollView) {
            let byReader = view.isTracking || view.isDecelerating || UIAccessibility.isVoiceOverRunning
            if byReader { set(isAtEnd(view)) }
        }

        func scrollViewDidScrollToTop(_ view: UIScrollView) {
            set(isAtEnd(view))
        }

        private func isAtEnd(_ view: UIScrollView) -> Bool {
            let end = view.contentSize.height + view.adjustedContentInset.bottom
            return view.contentOffset.y + view.bounds.height >= end - Self.nearEnd
        }

        private func set(_ following: Bool) {
            guard list.isFollowing != following else { return }
            // Not while SwiftUI is updating this view
            DispatchQueue.main.async { [list] in list.isFollowing = following }
        }
    }
}

/// Tells when its size changes, as on rotation.
final class FollowingTable: UITableView {
    var onResize: (() -> Void)?
    private var lastSize = CGSize.zero

    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size != lastSize {
            lastSize = bounds.size
            DispatchQueue.main.async { [weak self] in self?.onResize?() }
        }
    }
}

private struct CaptionLine: View {
    let row: SubtitleHistory.Row
    let size: Double
    let onSpeaker: (SpeakerLabels.Label) -> Void
    let onEdit: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            if let label = row.label {
                SpeakerName(label: label, size: size * 0.6) { onSpeaker(label) }
            }
            Text(row.text).font(.system(size: size, weight: .medium)).foregroundStyle(Style.text)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
                .onLongPressGesture(perform: onEdit)
                .accessibilityAction(named: "Sửa câu này", onEdit)
                .accessibilityIdentifier("sentence")
        }
    }
}

/// Who speaks; tapping it gives the person a name.
struct SpeakerName: View {
    let label: SpeakerLabels.Label
    let size: Double
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label.name).font(.system(size: max(17, size), weight: .bold))
                .foregroundStyle(Color(hex: label.color))
                .multilineTextAlignment(.leading)
                .frame(minWidth: 44, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint("Chạm hai lần để đặt tên")
        .accessibilityIdentifier("speaker")
    }
}

private struct LiveLine: View {
    let text: String
    let size: Double

    var body: some View {
        Text(text).font(.system(size: size, weight: .bold)).foregroundStyle(Style.live)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityIdentifier("live")
    }
}
