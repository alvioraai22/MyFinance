import SwiftData
import SwiftUI

struct DebtsView: View {
    @Query(sort: \DebtRecord.name) private var debts: [DebtRecord]
    @Query(sort: \RepaymentRecord.date) private var repayments: [RepaymentRecord]
    @State private var showDebt = false
    @State private var paying: DebtRecord?

    var body: some View {
        NavigationStack {
            List {
                let owed = debts.reduce(0) { $0 + place($1).outstandingMinor }
                Section {
                    SummaryCard(
                        label: "Outstanding",
                        amount: MoneyMath.format(owed),
                        caption: "Payments you record reduce what you still owe.",
                        foreground: FinanceTone.owe,
                        background: FinanceTone.oweBg
                    )
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                }
                ForEach(debts) { debt in
                    let position = place(debt)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(debt.name).font(.headline)
                        Text(debt.creditor).font(.subheadline)
                        Text("Owed \(MoneyMath.format(position.outstandingMinor))")
                        if position.outstandingMinor > 0 {
                            Button("I paid this") { paying = debt }
                                .buttonStyle(.borderedProminent)
                                .tint(FinanceTone.indigo)
                        }
                    }
                    .padding(.vertical, 6)
                    .listRowBackground(FinanceTone.oweBg)
                }
            }
            .navigationTitle("Debts")
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button("Add") { showDebt = true }
                }
            }
            .sheet(isPresented: $showDebt) { DebtForm() }
            .sheet(item: $paying) { debt in RepaymentForm(debt: debt) }
        }
    }

    private func place(_ debt: DebtRecord) -> DebtPosition {
        let lines = repayments.filter { $0.debtID == debt.uuid }.map { RepaymentLine(amountMinor: $0.amountMinor, date: $0.date) }
        return replayDebt(openingMinor: debt.openingMinor, annualRateBps: debt.annualRateBps, trackedFrom: debt.startDate, payments: lines)
    }
}

struct DebtForm: View {
    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var creditor = ""
    @State private var original = ""
    @State private var opening = ""
    @State private var start = Date()
    @State private var rate = "0"
    @State private var agreed = ""
    @State private var notes = ""
    @State private var message: String?

    var body: some View {
        FormScreen(title: "Add debt", save: save) {
            TextField("Name", text: $name)
            TextField("Person or organisation", text: $creditor)
            TextField("Original amount", text: $original).keyboardType(.decimalPad)
            TextField("Amount you still owe", text: $opening).keyboardType(.decimalPad)
            Text("If you have not paid any of it, leave the second amount blank and the original amount is used.")
                .font(.footnote)
            DatePicker("Started", selection: $start, displayedComponents: .date)
            TextField("Interest rate % (0 if interest-free)", text: $rate).keyboardType(.decimalPad)
            TextField("Usual payment", text: $agreed).keyboardType(.decimalPad)
            TextField("Notes", text: $notes)
            if let message { Text(message).foregroundStyle(.red) }
        }
    }

    private func save() {
        let parsedOriginal = MoneyMath.parse(original)
        let parsedOpening = MoneyMath.parse(opening)
        guard let openingMinor = parsedOpening ?? parsedOriginal, openingMinor > 0 else {
            message = "Enter the amount you still owe."
            return
        }
        let originalMinor = parsedOriginal ?? openingMinor
        guard !name.trimmingCharacters(in: .whitespaces).isEmpty else {
            message = "Enter a name."
            return
        }
        guard let bps = MoneyMath.parsePercentToBps(rate) else {
            message = "Enter an interest rate from 0 to 100, or leave it blank."
            return
        }
        context.insert(DebtRecord(
            name: name.trimmingCharacters(in: .whitespaces),
            creditor: creditor.trimmingCharacters(in: .whitespaces),
            originalMinor: originalMinor,
            openingMinor: openingMinor,
            startDate: DayCalendar.startOfDay(start),
            annualRateBps: bps,
            agreedMinor: MoneyMath.parse(agreed) ?? 0,
            notes: notes
        ))
        try? context.save()
        dismiss()
    }
}

struct RepaymentForm: View {
    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss
    @Query private var repayments: [RepaymentRecord]
    var debt: DebtRecord

    @State private var amount = ""
    @State private var date = Date()
    @State private var notes = ""
    @State private var message: String?

    var body: some View {
        FormScreen(title: "I paid this debt", save: save) {
            Text(debt.name).font(.headline)
            TextField("Amount paid", text: $amount).keyboardType(.decimalPad)
            DatePicker("Date", selection: $date, displayedComponents: .date)
            Text("Interest-free debts reduce the balance by the amount you pay. A payment cannot take the balance below zero.")
                .font(.footnote)
            TextField("Notes", text: $notes)
            if let message { Text(message).foregroundStyle(.red) }
        }
        .onAppear {
            if amount.isEmpty, debt.agreedMinor > 0 {
                amount = major(debt.agreedMinor)
            }
        }
    }

    private func save() {
        guard let cash = MoneyMath.parse(amount), cash > 0 else {
            message = "Enter an amount greater than zero."
            return
        }
        let lines = repayments.filter { $0.debtID == debt.uuid }.map { RepaymentLine(amountMinor: $0.amountMinor, date: $0.date) }
        let split = paymentSplit(
            openingMinor: debt.openingMinor,
            annualRateBps: debt.annualRateBps,
            trackedFrom: debt.startDate,
            payments: lines,
            on: date,
            cash: cash
        )
        if split.applied == 0 {
            message = "This debt is already clear on that date."
            return
        }
        context.insert(RepaymentRecord(debtID: debt.uuid, amountMinor: split.applied, date: DayCalendar.startOfDay(date), notes: notes))
        try? context.save()
        if split.excess > 0 {
            message = "The extra \(MoneyMath.format(split.excess)) was not applied. \(MoneyMath.format(split.applied)) cleared the balance."
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) { dismiss() }
            return
        }
        dismiss()
    }
}
