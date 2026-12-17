package com.myfinance.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.myfinance.core.BillStatus
import com.myfinance.core.CategoryKind
import com.myfinance.core.Frequency
import com.myfinance.core.Money
import com.myfinance.core.PaymentMethod
import com.myfinance.core.budgetPerformance
import com.myfinance.core.savingsSummary
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun BillsScreen(state: AppUiState, viewModel: AppViewModel, nav: NavHostController) {
    val today = LocalDate.now()
    val currency = state.settings.currencyCode
    val bills = state.snapshot.bills.sortedBy { it.dueDate }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Bills and repayments", style = MaterialTheme.typography.headlineMedium)
            Text("Marking a debt bill paid records a repayment and does not also create a living expense.")
            BillCalendar(bills, YearMonth.from(today), today)
            Button(onClick = { nav.navigate(Routes.bill(0)) }) { Text("Add bill") }
        }
        items(bills, key = { it.id }) { bill ->
            val overdue = bill.isOverdue(today)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(bill.title, style = MaterialTheme.typography.titleMedium)
                    Text("${bill.remainingMinor().money(currency)} due ${bill.dueDate.pretty()} · ${bill.status.name.lowercase()}")
                    if (overdue) Text("Overdue", color = MaterialTheme.colorScheme.error)
                    if (bill.isSample) Text("Sample data")
                    var partial by remember(bill.id) { mutableStateOf("") }
                    OutlinedTextField(partial, { partial = it }, label = { Text("Partial amount") }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { viewModel.updateBill(bill.id, BillStatus.PARTIAL, Money.parse(partial), today, null) {} }) { Text("Part paid") }
                    TextButton(onClick = { viewModel.updateBill(bill.id, BillStatus.PAID, null, today, null) {} }) { Text("Paid") }
                    TextButton(onClick = { viewModel.updateBill(bill.id, BillStatus.POSTPONED, null, today, bill.dueDate.plusWeeks(1)) {} }) { Text("Postpone a week") }
                    TextButton(onClick = { viewModel.updateBill(bill.id, BillStatus.CANCELLED, null, today, null) {} }) { Text("Cancel") }
                    TextButton(onClick = { nav.navigate(Routes.bill(bill.id)) }) { Text("Edit") }
                }
            }
        }
    }
}

@Composable
private fun BillCalendar(bills: List<com.myfinance.core.BillRecord>, month: YearMonth, today: LocalDate) {
    val firstOffset = month.atDay(1).dayOfWeek.value % 7
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${month.month.name.lowercase().replaceFirstChar { it.titlecase() }} ${month.year}", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach { day ->
                Text(day, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val cells = firstOffset + month.lengthOfMonth()
        val rows = (cells + 6) / 7
        for (row in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (column in 0 until 7) {
                    val index = row * 7 + column - firstOffset + 1
                    val date = if (index in 1..month.lengthOfMonth()) month.atDay(index) else null
                    val due = date?.let { day -> bills.filter { it.dueDate == day && it.status != BillStatus.CANCELLED } }.orEmpty()
                    val overdue = date != null && due.any { it.isOverdue(today) }
                    Column(Modifier.weight(1f), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Text(
                            date?.dayOfMonth?.toString().orEmpty(),
                            textAlign = TextAlign.Center,
                            color = when {
                                overdue -> MaterialTheme.colorScheme.error
                                date == today -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                        if (due.isNotEmpty()) {
                            Text(
                                "",
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                    .padding(3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BillForm(id: Long, state: AppUiState, viewModel: AppViewModel, onDone: () -> Unit) {
    val existing = state.snapshot.bills.firstOrNull { it.id == id }
    var title by remember(id) { mutableStateOf(existing?.title.orEmpty()) }
    var amount by remember(id) { mutableStateOf(existing?.amountMinor?.let { majorText(it) }.orEmpty()) }
    var due by remember(id) { mutableStateOf(existing?.dueDate ?: LocalDate.now()) }
    var frequency by remember(id) { mutableStateOf(existing?.frequency ?: Frequency.MONTHLY) }
    var category by remember(id) { mutableStateOf(existing?.categoryName ?: "Electricity and utilities") }
    var debtId by remember(id) { mutableStateOf(existing?.debtId) }
    var method by remember(id) { mutableStateOf(existing?.paymentMethod ?: PaymentMethod.BANK_TRANSFER) }
    var notes by remember(id) { mutableStateOf(existing?.notes.orEmpty()) }
    var project by remember(id) { mutableStateOf(false) }
    var until by remember(id) { mutableStateOf(LocalDate.now().plusMonths(6)) }
    val categories = state.snapshot.categories.filter { it.kind == CategoryKind.EXPENSE && !it.debtRepayment }
    FormPage(if (id == 0L) "Add bill" else "Edit bill", onDone, {
        viewModel.saveBill(id, title, Money.parse(amount), due, frequency, debtId, if (debtId == null) category else null, method, state.settings.reminderDays, notes, if (project) until else null, onDone)
    }) {
        OutlinedTextField(title, { title = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
        MoneyField("Amount", amount, { amount = it })
        DateField("Due", due) { due = it }
        OptionField("Frequency", frequency, Frequency.entries) { frequency = it }
        OptionField("Link to a debt", debtId?.let { id -> state.snapshot.debts.firstOrNull { it.id == id }?.name } ?: "No", listOf("No") + state.snapshot.debts.map { it.name }) { choice ->
            debtId = state.snapshot.debts.firstOrNull { it.name == choice }?.id
        }
        if (debtId == null) OptionField("Category", category, categories.map { it.name }) { category = it }
        OptionField("Payment method", method, PaymentMethod.entries) { method = it }
        if (id == 0L && frequency != Frequency.ONE_TIME) {
            OptionField("Repeat", if (project) "Yes" else "No", listOf("No", "Yes")) { project = it == "Yes" }
            if (project) DateField("Until", until) { until = it }
        }
        OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
        if (id != 0L) TextButton(onClick = { viewModel.deleteBill(id, onDone) }) { Text("Delete") }
    }
}

@Composable
fun BudgetScreen(state: AppUiState, viewModel: AppViewModel, onBack: () -> Unit) {
    val month = state.month
    val currency = state.settings.currencyCode
    val categories = state.snapshot.categories.filter { it.kind == CategoryKind.EXPENSE && !it.debtRepayment && !it.archived }
    val performance = budgetPerformance(state.snapshot, month)
    FormPage("Budgets", onBack, onBack) {
        Text("${month.month.name.lowercase().replaceFirstChar { it.titlecase() }} ${month.year}. A blank limit removes the alert. Limits apply only to the month you save.")
        categories.forEach { category ->
            val existing = state.snapshot.budgets.firstOrNull { it.year == month.year && it.month == month.monthValue && it.categoryName == category.name }
            var text by remember(category.id, month) { mutableStateOf(existing?.limitMinor?.let { majorText(it) }.orEmpty()) }
            MoneyField(category.name, text, { text = it })
            TextButton(onClick = { viewModel.saveBudget(month.year, month.monthValue, Money.parse(text) ?: 0, category.name, false) }) { Text("Save ${category.name}") }
            performance.firstOrNull { it.categoryName == category.name }?.let { row ->
                Text("Spent ${row.spentMinor.money(currency)} · left ${row.remainingMinor.money(currency)} · ${row.alert.name.lowercase()}")
                if (row.percentUsed.isFinite()) LinearProgressIndicator(progress = { row.percentUsed.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
        }
        val debtBudget = state.snapshot.budgets.firstOrNull { it.isDebtBudget && it.year == month.year && it.month == month.monthValue }
        var debtText by remember(month, debtBudget?.id) { mutableStateOf(debtBudget?.limitMinor?.let { majorText(it) }.orEmpty()) }
        MoneyField("Debt repayment budget", debtText, { debtText = it })
        Text("This is planned repayments, separate from living expenses. Spent uses repayments already recorded.")
        TextButton(onClick = { viewModel.saveBudget(month.year, month.monthValue, Money.parse(debtText) ?: 0, null, true) }) { Text("Save debt budget") }
        performance.firstOrNull { it.debtBudget }?.let { Text("Repaid ${it.spentMinor.money(currency)} of ${it.budgetedMinor.money(currency)}") }
        TextButton(onClick = { viewModel.copyBudgets(month.year, month.monthValue, month.year) }) { Text("Use this month's limits for all of ${month.year}") }
    }
}

@Composable
fun SavingsScreen(state: AppUiState, viewModel: AppViewModel, onBack: () -> Unit) {
    val summary = savingsSummary(state.snapshot)
    val currency = state.settings.currencyCode
    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var emergency by remember { mutableStateOf(summary.emergencyTargetMinor == null) }
    var amount by remember { mutableStateOf("") }
    var goalName by remember { mutableStateOf("General savings") }
    var withdrawal by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    FormPage("Savings", onBack, onBack) {
        SummaryCard("Recorded savings", summary.totalMinor.money(currency), "This is money you recorded as saved. It is not the cash left after expenses.", Modifier.fillMaxWidth())
        summary.byGoal.forEach { goal ->
            val target = goal.targetMinor
            val progress = if (target != null && target > 0) goal.balanceMinor.toFloat() / target.toFloat() else 0f
            Text("${goal.name}: ${goal.balanceMinor.money(currency)}" + (goal.targetMinor?.let { " of ${it.money(currency)}" } ?: ""))
            if (goal.targetMinor != null) LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            if (goal.emergency) Text("Emergency fund")
            goal.goalId?.let { id -> TextButton(onClick = { viewModel.deleteGoal(id) }) { Text("Delete goal") } }
        }
        SectionTitle("Add a goal")
        OutlinedTextField(name, { name = it }, label = { Text("Goal name") }, modifier = Modifier.fillMaxWidth())
        MoneyField("Target", target, { target = it })
        OptionField("Emergency fund", if (emergency) "Yes" else "No", listOf("No", "Yes")) { emergency = it == "Yes" }
        TextButton(onClick = { viewModel.saveGoal(0, name, Money.parse(target), emergency) { name = ""; target = "" } }) { Text("Save goal") }
        SectionTitle("Contribution or withdrawal")
        MoneyField("Amount", amount, { amount = it })
        OptionField("Goal", goalName, listOf("General savings") + state.snapshot.goals.map { it.name }) { goalName = it }
        OptionField("Type", if (withdrawal) "Withdrawal" else "Contribution", listOf("Contribution", "Withdrawal")) { withdrawal = it == "Withdrawal" }
        OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = {
            val goalId = state.snapshot.goals.firstOrNull { it.name == goalName }?.id
            viewModel.saveSavings(goalId, Money.parse(amount), withdrawal, LocalDate.now(), notes) { amount = "" }
        }) { Text("Save transaction") }
        state.snapshot.savings.take(12).forEach { row ->
            Text("${row.date.pretty()} ${row.amountMinor.money(currency)} ${row.notes}")
            TextButton(onClick = { viewModel.deleteSavings(row.id) }) { Text("Delete") }
        }
    }
}

private fun majorText(minor: Long): String {
    val abs = kotlin.math.abs(minor)
    return "${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
}
