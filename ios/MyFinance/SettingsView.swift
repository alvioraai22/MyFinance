import SwiftData
import SwiftUI

struct SettingsView: View {
    @Environment(\.modelContext) private var context
    @State private var confirmDelete = false

    var body: some View {
        NavigationStack {
            List {
                Section("Where your records are kept") {
                    Text("Income, expenses, debts, and payments are stored on this iPhone, inside MyFinance. They are not sent to a server and they are not shared with the Android app.")
                }
                Section("What the totals use") {
                    Text("Cash flow is income you have marked received, minus living expenses you have marked paid, minus debt payments. A monthly subscription is counted only in the months you mark paid.")
                }
                Section {
                    Button("Delete all records on this iPhone", role: .destructive) {
                        confirmDelete = true
                    }
                }
            }
            .navigationTitle("Settings")
            .confirmationDialog("Delete every record stored by MyFinance on this iPhone?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Delete all", role: .destructive) {
                    FinanceStore.deleteAll(context: context)
                }
            }
        }
    }
}
