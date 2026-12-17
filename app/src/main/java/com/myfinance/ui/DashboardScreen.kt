package com.myfinance.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.Frequency
import com.myfinance.core.budgetPerformance
import com.myfinance.core.incomeBySource
import com.myfinance.core.monthFigures
import com.myfinance.core.position
import com.myfinance.core.savingsSummary
import com.myfinance.core.yearSummary
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
fun DashboardScreen(state: AppUiState, viewModel: AppViewModel, nav: NavHostController) {
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (!state.ready && state.snapshot.incomes.isEmpty() && state.snapshot.debts.isEmpty()) {
        Column(Modifier.padding(24.dp)) {
            Text("Preparing your records")
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
        }
        return
    }
    val today = LocalDate.now()
    val month = monthFigures(state.snapshot, state.month, today)
    val year = yearSummary(state.snapshot, state.month.year, today)
    val outstanding = state.snapshot.debts.sumOf { position(it, state.snapshot.ledger).outstandingMinor }
    val savings = savingsSummary(state.snapshot)
    val currency = state.settings.currencyCode
    val palette = LocalFinanceColors.current
    val upcoming = state.snapshot.bills.filter {
        it.status.name != "PAID" && it.status.name != "CANCELLED" && !it.dueDate.isAfter(today.plusDays(45))
    }.sortedBy { it.dueDate }.take(6)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HeroBalance(
                month = state.month.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                amount = month.cashFlowMinor.money(currency),
                caption = "Income received − living expenses − debt repayments.",
                onPrevious = { viewModel.shiftMonth(-1) },
                onNext = { viewModel.shiftMonth(1) }
            )
        }
        if (state.snapshot.hasSampleData()) {
            item {
                SummaryCard(
                    "These numbers are only a demonstration",
                    "Sample data",
                    "They are not your money. Remove them, then add the expenses, income, and debts that are yours.",
                    Modifier.fillMaxWidth()
                )
                Button(onClick = viewModel::removeSample, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Remove sample numbers")
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("Expense", Icons.Default.Add, { nav.navigate(Routes.expense(0)) }, Modifier.weight(1f))
                ActionTile("Income", Icons.Default.Payments, { nav.navigate(Routes.income(0)) }, Modifier.weight(1f))
                ActionTile("Debt", Icons.Default.AccountBalance, { nav.navigate(Routes.debt(0)) }, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Income", month.incomeReceivedMinor.money(currency), palette.incomeFg, palette.incomeBg, Modifier.weight(1f))
                MetricTile("Expenses", month.livingExpensesPaidMinor.money(currency), palette.expenseFg, palette.expenseBg, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Debt paid", month.debtRepaymentsPaidMinor.money(currency), palette.debtFg, palette.debtBg, Modifier.weight(1f))
                MetricTile("Still owed", outstanding.money(currency), palette.oweFg, palette.oweBg, Modifier.weight(1f))
            }
        }
        item {
            val spentToday = state.snapshot.expenses.filter {
                it.date == today && (it.status == ExpenseStatus.PAID || it.status == ExpenseStatus.PARTIAL)
            }
            SoftPanel("Spent today") {
                if (spentToday.isEmpty()) {
                    Text("Nothing recorded today yet. Tap Expense for each thing you pay.")
                }
                spentToday.forEach { expense ->
                    KeyValue(expense.description, "${expense.countedMinor.money(currency)} · ${expense.categoryName}")
                }
            }
        }
        item {
            val subscriptions = state.snapshot.expenses.filter {
                it.frequency == Frequency.MONTHLY && YearMonth.from(it.date) == state.month && it.status != ExpenseStatus.CANCELLED
            }.sortedBy { it.date }
            SoftPanel("Monthly subscriptions") {
                if (subscriptions.isEmpty()) {
                    Text("Tap Expense and choose Every month. It is added again on the same date each month.")
                }
                subscriptions.forEach { expense ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(expense.description, style = MaterialTheme.typography.titleMedium)
                            Text("${expense.amountMinor.money(currency)} · due ${expense.date.pretty()}")
                        }
                        if (expense.status == ExpenseStatus.PAID) {
                            Text("Paid", color = MaterialTheme.colorScheme.primary)
                        } else {
                            Button(onClick = { viewModel.markExpensePaid(expense.id) }) { Text("Paid") }
                        }
                    }
                }
            }
        }
        item {
            val openDebts = state.snapshot.debts.map { position(it, state.snapshot.ledger) }.filter { it.outstandingMinor > 0 }
            SoftPanel("Debts") {
                if (openDebts.isEmpty()) {
                    Text("Tap Debt to add what you already owe. I paid reduces the balance.")
                }
                openDebts.forEach { place ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(place.debt.name, style = MaterialTheme.typography.titleMedium)
                            Text("Still owed ${place.outstandingMinor.money(currency)}")
                        }
                        Button(onClick = { nav.navigate(Routes.repayment(place.debt.id, 0)) }) { Text("I paid") }
                    }
                }
            }
        }
        item {
            SummaryCard(
                "Recorded savings",
                savings.totalMinor.money(currency),
                savings.emergencyTargetMinor?.let { "Emergency target ${it.money(currency)}. Gap ${(savings.emergencyGapMinor ?: 0).money(currency)}." }
                    ?: "No emergency target yet. Cash flow is not treated as saved.",
                Modifier.fillMaxWidth(),
                palette.saveFg,
                palette.saveBg
            )
        }
        item {
            Text("Year to date ${state.month.year}: income ${year.incomeReceivedMinor.money(currency)}, living expenses ${year.livingExpensesPaidMinor.money(currency)}, cash flow ${year.cashFlowMinor.money(currency)}.")
            if (year.incomplete) Text("This year is incomplete. Those totals are actual records, not a projection.")
        }
        item {
            SectionTitle("Recent months")
            val recent = year.months.filter { !it.month.isAfter(state.month) }.takeLast(6)
            MonthBars(recent)
            recent.forEach {
                KeyValue(
                    it.month.month.name.take(3),
                    "${it.incomeReceivedMinor.money(currency)} in · ${it.livingExpensesPaidMinor.money(currency)} out"
                )
            }
        }
        item {
            SectionTitle("Income by source")
            val sources = incomeBySource(state.snapshot, state.month, receivedOnly = true)
            if (sources.isEmpty()) Text("No received income in this month.")
            sources.forEach { KeyValue(it.name, it.amountMinor.money(currency)) }
        }
        if (month.excludedDebtCategoryMinor > 0) {
            item {
                Text("Excluded from living expenses: ${month.excludedDebtCategoryMinor.money(currency)} recorded in a debt-repayment category. Debt totals come from the Debts ledger.")
            }
        }
        item {
            SectionTitle("Upcoming")
            if (upcoming.isEmpty()) Text("No bills due in the next 45 days.")
            upcoming.forEach { bill ->
                val overdue = if (bill.isOverdue(today)) "Overdue · " else ""
                KeyValue("$overdue${bill.title}", "${bill.remainingMinor().money(currency)} · ${bill.dueDate.pretty()}")
            }
            TextButton(onClick = { nav.navigate(Routes.Bills) }) { Text("Open bills") }
        }
        item {
            SectionTitle("Budget alerts")
            val alerts = budgetPerformance(state.snapshot, state.month).filter { it.alert.name != "OK" }
            if (alerts.isEmpty()) Text("No category is near or over its budget.")
            alerts.forEach {
                val name = it.categoryName ?: "Debt repayments"
                Text("$name is ${it.spentMinor.money(currency)} of ${it.budgetedMinor.money(currency)} (${it.alert.name.lowercase()}).")
            }
            TextButton(onClick = { nav.navigate(Routes.Budgets) }) { Text("Edit budgets") }
        }
    }
}
