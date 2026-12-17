import SwiftData
import SwiftUI

struct TransactionsView: View {
    @Query(sort: \ExpenseRecord.date, order: .reverse) private var expenses: [ExpenseRecord]
    @Query(sort: \IncomeRecord.date, order: .reverse) private var incomes: [IncomeRecord]
    @State private var showingExpenses = true
    @State private var editingExpense: ExpenseRecord?
    @State private var editingIncome: IncomeRecord?
    @State private var showExpense = false
    @State private var showIncome = false

    var body: some View {
        NavigationStack {
            List {
                Picker("Kind", selection: $showingExpenses) {
                    Text("Expenses").tag(true)
                    Text("Income").tag(false)
                }
                .pickerStyle(.segmented)
                .listRowSeparator(.hidden)
                if showingExpenses {
                    ForEach(expenses) { expense in
                        Button {
                            editingExpense = expense
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(expense.title).font(.headline).foregroundStyle(.primary)
                                Text("\(MoneyMath.format(expense.amountMinor)) · \(expense.category) · \(DayCalendar.pretty(expense.date))")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                if expense.monthly {
                                    Text(expense.paid ? "Every month · paid" : "Every month · not paid yet")
                                        .font(.footnote)
                                        .foregroundStyle(FinanceTone.expense)
                                }
                            }
                            .padding(.vertical, 6)
                        }
                        .listRowBackground(FinanceTone.expenseBg)
                    }
                } else {
                    ForEach(incomes) { income in
                        Button {
                            editingIncome = income
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(income.source).font(.headline).foregroundStyle(.primary)
                                Text("\(MoneyMath.format(income.amountMinor)) · \(income.received ? "received" : "expected") · \(DayCalendar.pretty(income.date))")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.vertical, 6)
                        }
                        .listRowBackground(FinanceTone.incomeBg)
                    }
                }
            }
            .navigationTitle("Transactions")
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button(showingExpenses ? "Add expense" : "Add income") {
                        if showingExpenses { showExpense = true } else { showIncome = true }
                    }
                }
            }
            .sheet(isPresented: $showExpense) { ExpenseForm() }
            .sheet(isPresented: $showIncome) { IncomeForm() }
            .sheet(item: $editingExpense) { expense in ExpenseForm(existing: expense) }
            .sheet(item: $editingIncome) { income in IncomeForm(existing: income) }
        }
    }
}
