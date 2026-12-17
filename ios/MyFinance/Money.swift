import Foundation

/// Money is stored as integer minor units (pence). Rates use basis points: 19.99% is 1999.
enum MoneyMath {
    static func parse(_ input: String) -> Int? {
        var text = input.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return nil }
        text = text
            .replacingOccurrences(of: " ", with: "")
            .replacingOccurrences(of: "\u{00a0}", with: "")
            .replacingOccurrences(of: "£", with: "")
            .replacingOccurrences(of: "€", with: "")
            .replacingOccurrences(of: "$", with: "")
        if text.hasPrefix("+") { text.removeFirst() }
        if text.hasPrefix("-") { return nil }
        if text.filter({ $0 == "." }).count > 1 { return nil }
        if text.contains("."), text.contains(",") {
            text = text.replacingOccurrences(of: ",", with: "")
        } else if text.contains(","), !text.contains(".") {
            if let comma = text.lastIndex(of: ",") {
                let decimals = text.distance(from: text.index(after: comma), to: text.endIndex)
                if (1...2).contains(decimals) {
                    text = text.replacingOccurrences(of: ",", with: ".")
                } else {
                    text = text.replacingOccurrences(of: ",", with: "")
                }
            }
        } else {
            text = text.replacingOccurrences(of: ",", with: "")
        }
        guard let decimal = Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")) else { return nil }
        if decimal < 0 { return nil }
        let scaled = decimal * 100
        var rounded = Decimal()
        var source = scaled
        NSDecimalRound(&rounded, &source, 0, .plain)
        if rounded != scaled { return nil }
        return NSDecimalNumber(decimal: rounded).intValue
    }

    static func parsePercentToBps(_ input: String) -> Int? {
        let text = input.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "%", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return 0 }
        guard let decimal = Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")) else { return nil }
        if decimal < 0 || decimal > 100 { return nil }
        let scaled = decimal * 100
        var rounded = Decimal()
        var source = scaled
        NSDecimalRound(&rounded, &source, 0, .plain)
        if rounded != scaled { return nil }
        return NSDecimalNumber(decimal: rounded).intValue
    }

    /// Simple interest for `days` using actual/365, rounded half-even to minor units.
    static func accruedInterest(balanceMinor: Int, annualRateBps: Int, days: Int) -> Int {
        if balanceMinor <= 0 || annualRateBps <= 0 || days <= 0 { return 0 }
        let value = Decimal(balanceMinor) * Decimal(annualRateBps) * Decimal(days) / Decimal(3_650_000)
        return halfEven(value)
    }

    /// One month of simple interest at APR/12. Used only when describing a monthly estimate.
    static func monthlyInterest(balanceMinor: Int, annualRateBps: Int) -> Int {
        if balanceMinor <= 0 || annualRateBps <= 0 { return 0 }
        let value = Decimal(balanceMinor) * Decimal(annualRateBps) / Decimal(120_000)
        return halfEven(value)
    }

    static func halfEven(_ value: Decimal) -> Int {
        var result = Decimal()
        var source = value
        NSDecimalRound(&result, &source, 0, .bankers)
        return NSDecimalNumber(decimal: result).intValue
    }

    static func format(_ minor: Int, currencyCode: String = "GBP") -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .currency
        formatter.currencyCode = currencyCode
        formatter.minimumFractionDigits = 2
        formatter.maximumFractionDigits = 2
        let amount = Decimal(minor) / 100
        return formatter.string(from: amount as NSDecimalNumber) ?? "\(amount)"
    }
}

enum DayCalendar {
    static var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        return calendar
    }

    static func startOfDay(_ date: Date) -> Date {
        calendar.startOfDay(for: date)
    }

    static func sameDay(_ lhs: Date, _ rhs: Date) -> Bool {
        calendar.isDate(lhs, inSameDayAs: rhs)
    }

    static func daysBetween(_ start: Date, _ end: Date) -> Int {
        let from = startOfDay(start)
        let to = startOfDay(end)
        return calendar.dateComponents([.day], from: from, to: to).day ?? 0
    }

    static func addMonthsClamped(_ anchor: Date, months: Int) -> Date {
        let day = calendar.component(.day, from: anchor)
        let parts = calendar.dateComponents([.year, .month], from: anchor)
        guard let first = calendar.date(from: DateComponents(year: parts.year, month: parts.month, day: 1)),
              let shifted = calendar.date(byAdding: .month, value: months, to: first) else {
            return anchor
        }
        let length = calendar.range(of: .day, in: .month, for: shifted)?.count ?? 28
        let clamped = min(day, length)
        let shiftedParts = calendar.dateComponents([.year, .month], from: shifted)
        return calendar.date(from: DateComponents(year: shiftedParts.year, month: shiftedParts.month, day: clamped))
            ?? shifted
    }

    static func occurrenceDates(anchor: Date, through end: Date) -> [Date] {
        var dates: [Date] = []
        var step = 0
        let limit = startOfDay(end)
        while step < 240 {
            let date = startOfDay(addMonthsClamped(anchor, months: step))
            if date > limit { break }
            dates.append(date)
            step += 1
        }
        return dates
    }

    static func yearMonth(of date: Date) -> YearMonth {
        let parts = calendar.dateComponents([.year, .month], from: date)
        return YearMonth(year: parts.year ?? 2000, month: parts.month ?? 1)
    }

    static func pretty(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "d MMM yyyy"
        return formatter.string(from: date)
    }
}

struct YearMonth: Hashable {
    var year: Int
    var month: Int

    static var current: YearMonth { DayCalendar.yearMonth(of: Date()) }

    func contains(_ date: Date) -> Bool {
        DayCalendar.yearMonth(of: date) == self
    }

    func shifted(by delta: Int) -> YearMonth {
        let index = year * 12 + (month - 1) + delta
        return YearMonth(year: index / 12, month: index % 12 + 1)
    }

    var title: String {
        var parts = DateComponents()
        parts.year = year
        parts.month = month
        parts.day = 1
        let date = DayCalendar.calendar.date(from: parts) ?? Date()
        let formatter = DateFormatter()
        formatter.dateFormat = "MMMM yyyy"
        return formatter.string(from: date)
    }
}
