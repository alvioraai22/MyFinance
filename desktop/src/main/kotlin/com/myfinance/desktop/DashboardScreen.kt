package com.myfinance.desktop

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import com.myfinance.core.budgetPerformance
import com.myfinance.core.monthFigures
import com.myfinance.core.position
import com.myfinance.core.savingsSummary
import com.myfinance.core.upcomingBills
import java.time.LocalDate

@Composable
fun DashboardScreen(model: DesktopModel) {
    val today = LocalDate.now()
    val figures = monthFigures(model.snapshot, model.month, today)
    val colors = LocalFinanceColors.current
    val outstanding = model.snapshot.debts.sumOf { position(it, model.snapshot.ledger).outstandingMinor }
    val savings = savingsSummary(model.snapshot)
    val budgets = budgetPerformance(model.snapshot, model.month)
    val bills = upcomingBills(model.snapshot.bills, today, 45)
    Page(title = "Dashboard") {
        if (model.snapshot.hasSampleData()) {
            Text(
                "These figures include sample records. Remove them in Settings before treating the totals as your own.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "Cash flow is income received minus living expenses paid minus debt repayments. Expected income and unpaid bills are not included.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            MetricCard(
                "Income received",
                model.money(figures.incomeReceivedMinor),
                if (figures.incomeExpectedMinor > 0) "Expected ${model.money(figures.incomeExpectedMinor)} is not included" else null,
                colors.incomeBg, colors.incomeFg, Modifier.weight(1f)
            )
            MetricCard(
                "Living expenses",
                model.money(figures.livingExpensesPaidMinor),
                null,
                colors.expenseBg, colors.expenseFg, Modifier.weight(1f)
            )
            MetricCard(
                "Debt repayments",
                model.money(figures.debtRepaymentsPaidMinor),
                if (figures.interestPaidMinor > 0) "Interest ${model.money(figures.interestPaidMinor)}" else null,
                colors.debtBg, colors.debtFg, Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            MetricCard(
                "Cash flow",
                model.money(figures.cashFlowMinor),
                null,
                colors.flowBg, colors.flowFg, Modifier.weight(1f)
            )
            MetricCard(
                "Outstanding debt",
                model.money(outstanding),
                null,
                colors.oweBg, colors.oweFg, Modifier.weight(1f)
            )
            MetricCard(
                "Savings",
                model.money(savings.totalMinor),
                savings.emergencyGapMinor?.let { "Emergency fund gap ${model.money(it)}" },
                colors.saveBg, colors.saveFg, Modifier.weight(1f)
            )
        }
        if (bills.isNotEmpty()) {
            Text("Upcoming bills", style = MaterialTheme.typography.titleLarge)
            bills.take(6).forEach { bill ->
                val late = if (bill.isOverdue(today)) "Overdue" else "Due ${bill.dueDate.pretty()}"
                RecordRow(bill.title, "$late · ${bill.status.label()}", model.money(bill.remainingMinor()), colors.expenseFg, onClick = {
                    model.screen = DeskScreen.Bills
                })
            }
        }
        val alerts = budgets.filter { it.alert != com.myfinance.core.BudgetAlert.OK }
        if (alerts.isNotEmpty()) {
            Text("Budget alerts", style = MaterialTheme.typography.titleLarge)
            alerts.forEach { alert ->
                val name = if (alert.debtBudget) "Debt repayments" else alert.categoryName.orEmpty()
                Text("$name is ${alert.alert.name.lowercase()} the budget. Spent ${model.money(alert.spentMinor)} of ${model.money(alert.budgetedMinor)}.")
            }
        }
    }
}
