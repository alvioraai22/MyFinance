import XCTest
@testable import MyFinance

final class MoneyTests: XCTestCase {
    func testParseAndInterestMatchTheAndroidRules() {
        XCTAssertEqual(MoneyMath.parse("£2,000"), 200_000)
        XCTAssertEqual(MoneyMath.parse("12.34"), 1234)
        XCTAssertEqual(MoneyMath.parse("12.5"), 1250)
        XCTAssertNil(MoneyMath.parse("12.345"))
        XCTAssertNil(MoneyMath.parse("-5"))
        XCTAssertEqual(MoneyMath.parsePercentToBps("19.99"), 1999)
        XCTAssertEqual(MoneyMath.parsePercentToBps(""), 0)
        XCTAssertNil(MoneyMath.parsePercentToBps("100.01"))
        XCTAssertEqual(MoneyMath.accruedInterest(balanceMinor: 90_000, annualRateBps: 1999, days: 30), 1479)
        XCTAssertEqual(MoneyMath.accruedInterest(balanceMinor: 10_000, annualRateBps: 1999, days: 365), 1999)
        XCTAssertEqual(MoneyMath.accruedInterest(balanceMinor: 10_000, annualRateBps: 0, days: 30), 0)
        XCTAssertEqual(MoneyMath.monthlyInterest(balanceMinor: 10_000, annualRateBps: 1999), 167)
    }

    func testCashFlowIgnoresExpectedIncomeAndUnpaidExpenses() {
        let today = Date()
        let figures = monthFigures(
            incomes: [
                IncomeLine(amountMinor: 200_000, date: today, received: true),
                IncomeLine(amountMinor: 50_000, date: today, received: false)
            ],
            expenses: [
                ExpenseLine(amountMinor: 90_000, date: today, paid: true),
                ExpenseLine(amountMinor: 25_000, date: today, paid: false)
            ],
            repayments: [RepaymentLine(amountMinor: 30_000, date: today)],
            month: YearMonth.current
        )
        XCTAssertEqual(figures.incomeReceivedMinor, 200_000)
        XCTAssertEqual(figures.incomeExpectedMinor, 50_000)
        XCTAssertEqual(figures.livingExpensesPaidMinor, 90_000)
        XCTAssertEqual(figures.debtRepaymentsPaidMinor, 30_000)
        XCTAssertEqual(figures.cashFlowMinor, 80_000)
    }

    func testOverpaymentDoesNotReduceADebtBelowZero() {
        let today = Date()
        let split = paymentSplit(
            openingMinor: 10_000,
            annualRateBps: 0,
            trackedFrom: today,
            payments: [],
            on: today,
            cash: 12_500
        )
        XCTAssertEqual(split.applied, 10_000)
        XCTAssertEqual(split.excess, 2_500)
        XCTAssertEqual(split.balanceAfter, 0)
    }
}
