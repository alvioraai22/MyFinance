import SwiftData
import SwiftUI

@main
struct MyFinanceApp: App {
    var body: some Scene {
        WindowGroup {
            RootView()
        }
        .modelContainer(for: [IncomeRecord.self, ExpenseRecord.self, DebtRecord.self, RepaymentRecord.self, RepeatSeries.self])
    }
}

struct RootView: View {
    @Environment(\.modelContext) private var context

    var body: some View {
        TabView {
            DashboardView()
                .tabItem { Label("Dashboard", systemImage: "house.fill") }
            TransactionsView()
                .tabItem { Label("Transactions", systemImage: "arrow.left.arrow.right") }
            DebtsView()
                .tabItem { Label("Debts", systemImage: "building.columns.fill") }
            SettingsView()
                .tabItem { Label("Settings", systemImage: "gearshape.fill") }
        }
        .tint(FinanceTone.indigo)
        .onAppear { FinanceStore.extendRepeats(context: context) }
    }
}
