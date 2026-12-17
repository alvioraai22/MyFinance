import Foundation

struct IncomeLine {
    var amountMinor: Int
    var date: Date
    var received: Bool
}

struct ExpenseLine {
    var amountMinor: Int
    var date: Date
    var paid: Bool
}

struct RepaymentLine {
    var amountMinor: Int
    var date: Date
}

struct MonthFigures {
    var incomeReceivedMinor: Int
    var incomeExpectedMinor: Int
    var livingExpensesPaidMinor: Int
    var debtRepaymentsPaidMinor: Int
    var cashFlowMinor: Int
}

func monthFigures(
    incomes: [IncomeLine],
    expenses: [ExpenseLine],
    repayments: [RepaymentLine],
    month: YearMonth
) -> MonthFigures {
    let incomeReceived = incomes.filter { $0.received && month.contains($0.date) }.reduce(0) { $0 + $1.amountMinor }
    let incomeExpected = incomes.filter { !$0.received && month.contains($0.date) }.reduce(0) { $0 + $1.amountMinor }
    let living = expenses.filter { $0.paid && month.contains($0.date) }.reduce(0) { $0 + $1.amountMinor }
    let debt = repayments.filter { month.contains($0.date) }.reduce(0) { $0 + $1.amountMinor }
    return MonthFigures(
        incomeReceivedMinor: incomeReceived,
        incomeExpectedMinor: incomeExpected,
        livingExpensesPaidMinor: living,
        debtRepaymentsPaidMinor: debt,
        cashFlowMinor: incomeReceived - living - debt
    )
}

struct DebtPosition {
    var outstandingMinor: Int
    var interestPaidMinor: Int
    var principalPaidMinor: Int
    var interestDueNowMinor: Int
}

/// Replays payments from the opening balance. Interest uses actual/365 from the previous event.
/// A payment larger than the payoff does not reduce the balance below zero; the extra is reported separately.
func replayDebt(
    openingMinor: Int,
    annualRateBps: Int,
    trackedFrom: Date,
    payments: [RepaymentLine],
    asOf: Date = Date()
) -> DebtPosition {
    var balance = max(0, openingMinor)
    var cursor = trackedFrom
    var interestPaid = 0
    var principalPaid = 0
    for payment in payments.sorted(by: { $0.date < $1.date }) {
        let days = max(0, DayCalendar.daysBetween(cursor, payment.date))
        let interest = MoneyMath.accruedInterest(balanceMinor: balance, annualRateBps: annualRateBps, days: days)
        let cash = max(0, payment.amountMinor)
        if cash <= interest {
            balance += interest - cash
            interestPaid += cash
        } else {
            let principal = min(balance, cash - interest)
            balance -= principal
            interestPaid += interest
            principalPaid += principal
        }
        cursor = payment.date
    }
    let due = MoneyMath.accruedInterest(
        balanceMinor: balance,
        annualRateBps: annualRateBps,
        days: max(0, DayCalendar.daysBetween(cursor, asOf))
    )
    return DebtPosition(
        outstandingMinor: balance,
        interestPaidMinor: interestPaid,
        principalPaidMinor: principalPaid,
        interestDueNowMinor: due
    )
}

/// How much of `cash` can be applied today. Extra above the payoff is not applied.
func paymentSplit(
    openingMinor: Int,
    annualRateBps: Int,
    trackedFrom: Date,
    payments: [RepaymentLine],
    on date: Date,
    cash: Int
) -> (applied: Int, interest: Int, principal: Int, excess: Int, balanceAfter: Int) {
    let before = payments.filter { DayCalendar.startOfDay($0.date) <= DayCalendar.startOfDay(date) }
    let place = replayDebt(
        openingMinor: openingMinor,
        annualRateBps: annualRateBps,
        trackedFrom: trackedFrom,
        payments: before,
        asOf: date
    )
    let interest = place.interestDueNowMinor
    let payoff = place.outstandingMinor + interest
    let applied = min(max(0, cash), payoff)
    let interestPaid = min(applied, interest)
    let principal = applied - interestPaid
    return (applied, interestPaid, principal, max(0, cash - payoff), place.outstandingMinor - principal)
}
