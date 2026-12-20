import Foundation

/// A saved session as plain text for sharing.
public enum TranscriptText {

    public static func time(_ millis: Int64, zone: TimeZone = .current) -> String {
        DateText(zone).time(millis)
    }

    public static func dateTime(_ millis: Int64, zone: TimeZone = .current) -> String {
        DateText(zone).dateTime(millis)
    }

    public static func format(title: String, startMillis: Int64, lines: [TranscriptStore.Line],
                              names: [Int: String], zone: TimeZone = .current) -> String {
        let dates = DateText(zone)
        var out = "\(title)\n\(dates.dateTime(startMillis))\n\n"
        let labels = SpeakerLabels.whereChanged(lines.map(\.speaker), names)
        for (i, (line, label)) in zip(lines, labels).enumerated() {
            if let label { out += (i > 0 ? "\n" : "") + "\(label.name):\n" }
            out += "\(dates.time(line.millis))  \(line.text)\n"
        }
        return out
    }
}
