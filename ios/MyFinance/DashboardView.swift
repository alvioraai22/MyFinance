import SwiftData
import SwiftUI

struct DashboardView: View {
    @Environment(\.modelContext) private var context
    @Query(sort: \ExpenseRecord.date) private var expenses: [ExpenseRecord]
    @Query(sort: \IncomeRecord.date) private var incomes: [IncomeRecord]
    @Query(sort: \DebtRecord.name) private var debts: [DebtRecord]
    @Query(sort: \RepaymentRecord.date) private var repayments: [RepaymentRecord]
    @State private var month = YearMonth.current
    @State private var showExpense = false
    @State private var showIncome = false
    @State private var showDebt = false
    @State private var paying: DebtRecord?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    hero
                    actions
                    metrics
                    spentToday
                    subscriptions
                    openDebts
                }
                .padding(16)
            }
            .background(FinanceTone.page)
            .navigationTitle("MyFinance")
            .sheet(isPresented: $showExpense) { ExpenseForm() }
            .sheet(isPresented: $showIncome) { IncomeForm() }
            .sheet(isPresented: $showDebt) { DebtForm() }
            .sheet(item: $paying) { debt in RepaymentForm(debt: debt) }
        }
    }

    private var figures: MonthFigures {
        monthFigures(
            incomes: incomes.map { IncomeLine(amountMinor: $0.amountMinor, date: $0.date, received: $0.received) },
            expenses: expenses.map { ExpenseLine(amountMinor: $0.amountMinor, date: $0.date, paid: $0.paid) },
            repayments: repayments.map { RepaymentLine(amountMinor: $0.amountMinor, date: $0.date) },
            month: month
        )
    }

    private var hero: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Button("Previous") { month = month.shifted(by: -1) }.foregroundStyle(.white)
                Spacer()
                Text(month.title).font(.headline).foregroundStyle(.white)
                Spacer()
                Button("Next") { month = month.shifted(by: 1) }.foregroundStyle(.white)
            }
            Text("Left this month").font(.subheadline).foregroundStyle(.white.opacity(0.82))
            Text(MoneyMath.format(figures.cashFlowMinor))
                .font(.system(size: 40, weight: .bold))
                .foregroundStyle(.white)
            Text("Income received − living expenses − debt repayments.")
                .font(.footnote)
                .foregroundStyle(.white.opacity(0.88))
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            LinearGradient(
                colors: [
                    Color(red: 0.31, green: 0.27, blue: 0.90),
                    Color(red: 0.49, green: 0.23, blue: 0.93),
                    Color(red: 0.05, green: 0.58, blue: 0.53)
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        )
        .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
    }

    private var actions: some View {
        HStack(spacing: 10) {
            quickAction("Expense", "plus.circle.fill") { showExpense = true }
            quickAction("Income", "sterlingsign.circle.fill") { showIncome = true }
            quickAction("Debt", "building.columns.fill") { showDebt = true }
        }
    }

    private var metrics: some View {
        let figures = figures
        let owed = debts.reduce(0) { $0 + position(for: $1).outstandingMinor }
        let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]
        return LazyVGrid(columns: columns, spacing: 10) {
            metric("Income", MoneyMath.format(figures.incomeReceivedMinor), FinanceTone.income, FinanceTone.incomeBg)
            metric("Expenses", MoneyMath.format(figures.livingExpensesPaidMinor), FinanceTone.expense, FinanceTone.expenseBg)
            metric("Debt paid", MoneyMath.format(figures.debtRepaymentsPaidMinor), FinanceTone.debt, FinanceTone.debtBg)
            metric("Still owed", MoneyMath.format(owed), FinanceTone.owe, FinanceTone.oweBg)
        }
    }

    private func quickAction(_ title: String, _ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 8) {
                Image(systemName: symbol)
                    .font(.title3)
                    .foregroundStyle(FinanceTone.indigo)
                    .frame(width: 36, height: 36)
                    .background(FinanceTone.flowBg, in: Circle())
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color(red: 0.12, green: 0.11, blue: 0.29))
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(Color.white, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    private func metric(_ label: String, _ amount: String, _ foreground: Color, _ background: Color) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.subheadline.weight(.semibold)).foregroundStyle(foreground)
            Text(amount).font(.title3.weight(.bold)).foregroundStyle(foreground)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(background, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private var spentToday: some View {
        let rows = expenses.filter { $0.paid && DayCalendar.sameDay($0.date, Date()) }
        return VStack(alignment: .leading, spacing: 6) {
            Text("Spent today").font(.headline)
            if rows.isEmpty {
                Text("Nothing recorded today yet. Use Add today's expense for each thing you pay.")
            } else {
                ForEach(rows) { expense in
                    labeled(expense.title, MoneyMath.format(expense.amountMinor) + " · " + expense.category)
                }
            }
        }
    }

    private var subscriptions: some View {
        let rows = expenses.filter { $0.monthly && month.contains($0.date) }.sorted { $0.date < $1.date }
        return VStack(alignment: .leading, spacing: 8) {
            Text("Monthly subscriptions").font(.headline)
            if rows.isEmpty {
                Text("Add an expense and choose Every month. It is added again on the same date each month.")
            }
            ForEach(rows) { expense in
                HStack {
                    VStack(alignment: .leading) {
                        Text(expense.title).font(.headline)
                        Text("\(MoneyMath.format(expense.amountMinor)) · due \(DayCalendar.pretty(expense.date))")
                            .font(.subheadline)
                    }
                    Spacer()
                    if expense.paid {
                        Text("Paid").foregroundStyle(FinanceTone.income)
                    } else {
                        Button("Paid") {
                            expense.paid = true
                            try? context.save()
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(FinanceTone.indigo)
                    }
                }
            }
        }
    }

    private var openDebts: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Mark a debt as paid").font(.headline)
            if debts.isEmpty {
                Text("When you add a debt, it appears here. Tap I paid after you pay it.")
            }
            ForEach(debts) { debt in
                let place = position(for: debt)
                if place.outstandingMinor > 0 {
                    HStack {
                        VStack(alignment: .leading) {
                            Text(debt.name).font(.headline)
                            Text("Still owed \(MoneyMath.format(place.outstandingMinor))").font(.subheadline)
                        }
                        Spacer()
                        Button("I paid") { paying = debt }
                            .buttonStyle(.borderedProminent)
                            .tint(FinanceTone.indigo)
                    }
                }
            }
        }
    }

    private func position(for debt: DebtRecord) -> DebtPosition {
        let lines = repayments.filter { $0.debtID == debt.uuid }.map { RepaymentLine(amountMinor: $0.amountMinor, date: $0.date) }
        return replayDebt(openingMinor: debt.openingMinor, annualRateBps: debt.annualRateBps, trackedFrom: debt.startDate, payments: lines)
    }

    private func labeled(_ title: String, _ value: String) -> some View {
        HStack {
            Text(title)
            Spacer()
            Text(value).fontWeight(.semibold)
        }
    }
}

struct FilledButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(FinanceTone.indigo, in: Capsule())
            .foregroundStyle(.white)
    }
}

struct OutlineButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(Color.white, in: Capsule())
            .overlay(Capsule().stroke(FinanceTone.indigo, lineWidth: 1.5))
            .foregroundStyle(FinanceTone.indigo)
    }
}
