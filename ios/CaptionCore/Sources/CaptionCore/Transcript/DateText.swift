import Foundation

/// Dates the way the app writes them, whatever calendar the phone uses.
struct DateText {

    // Index = weekday of Calendar - 1 (Sunday first)
    private static let weekdays = [
        "Chủ Nhật", "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy"]

    private let calendar: Calendar

    init(_ zone: TimeZone) {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        self.calendar = calendar
    }

    private func parts(_ millis: Int64) -> DateComponents {
        calendar.dateComponents([.year, .month, .day, .hour, .minute, .second, .weekday],
                                from: Self.date(millis))
    }

    static func date(_ millis: Int64) -> Date {
        Date(timeIntervalSince1970: Double(millis) / 1000)
    }

    private static func pad(_ n: Int?, _ width: Int = 2) -> String {
        let s = String(n ?? 0)
        return String(repeating: "0", count: max(0, width - s.count)) + s
    }

    /// yyyy-MM-dd_HH-mm-ss
    func id(_ millis: Int64) -> String {
        let p = parts(millis)
        return "\(Self.pad(p.year, 4))-\(Self.pad(p.month))-\(Self.pad(p.day))"
            + "_\(Self.pad(p.hour))-\(Self.pad(p.minute))-\(Self.pad(p.second))"
    }

    /// Nil when there is no such date.
    func millis(id: String) -> Int64? {
        let n = id.split(whereSeparator: { $0 == "-" || $0 == "_" }).prefix(6).compactMap { Int($0) }
        guard n.count == 6 else { return nil }
        let wanted = DateComponents(year: n[0], month: n[1], day: n[2], hour: n[3], minute: n[4],
                                    second: n[5])
        guard (1...12).contains(n[1]), (1...31).contains(n[2]), n[3] < 24, n[4] < 60, n[5] < 60,
              let date = calendar.date(from: wanted) else { return nil }
        return Int64((date.timeIntervalSince1970 * 1000).rounded())
    }

    /// HH:mm
    func time(_ millis: Int64) -> String {
        let p = parts(millis)
        return "\(Self.pad(p.hour)):\(Self.pad(p.minute))"
    }

    /// dd/MM/yyyy
    func day(_ millis: Int64) -> String {
        let p = parts(millis)
        return "\(Self.pad(p.day))/\(Self.pad(p.month))/\(Self.pad(p.year, 4))"
    }

    func dateTime(_ millis: Int64) -> String {
        "\(day(millis)) \(time(millis))"
    }

    func dayLabel(_ millis: Int64, now: Int64) -> String {
        let day = calendar.startOfDay(for: Self.date(millis))
        let today = calendar.startOfDay(for: Self.date(now))
        if day == today { return "Hôm nay" }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: today),
           calendar.isDate(day, inSameDayAs: yesterday) { return "Hôm qua" }
        return "\(Self.weekdays[(parts(millis).weekday ?? 1) - 1]), \(self.day(millis))"
    }
}
