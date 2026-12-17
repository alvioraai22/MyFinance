package com.myfinance.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.myfinance.core.DebtType
import com.myfinance.core.Frequency
import com.myfinance.core.LedgerKind
import com.myfinance.core.Money
import com.myfinance.core.Priority
import com.myfinance.core.RepaymentStrategy
import com.myfinance.core.briefing
import com.myfinance.core.planDebt
import com.myfinance.core.position
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun DebtsScreen(state: AppUiState, viewModel: AppViewModel, nav: NavHostController) {
    val currency = state.settings.currencyCode
    val positions = state.snapshot.debts.map { position(it, state.snapshot.ledger) }
    val outstanding = positions.sumOf { it.outstandingMinor }
    val repaid = positions.sumOf { it.principalRepaidMinor + it.estimatedPreTrackingPrincipalMinor }
    val interest = positions.sumOf { it.interestPaidMinor }
    val month = state.snapshot.ledger.filter { it.kind == LedgerKind.PAYMENT && YearMonth.from(it.date) == state.month }.sumOf { it.cashMinor }
    val year = state.snapshot.ledger.filter { it.kind == LedgerKind.PAYMENT && it.date.year == state.year }.sumOf { it.cashMinor }
    val today = LocalDate.now()
    Scaffold(floatingActionButton = { FloatingActionButton(onClick = { nav.navigate(Routes.debt(0)) }) { Text("Add") } }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                val palette = LocalFinanceColors.current
                SummaryCard("Outstanding", outstanding.money(currency), "Original balances are kept separately from what you still owe.", Modifier.fillMaxWidth(), palette.oweFg, palette.oweBg)
            }
            item { KeyValue("Principal repaid", repaid.money(currency)) }
            item { KeyValue("Interest paid", interest.money(currency)) }
            item { KeyValue("Repaid this month", month.money(currency)) }
            item { KeyValue("Repaid this year", year.money(currency)) }
            item { Text("Principal repaid before tracking is estimated as original minus opening balance, and only when the opening balance is lower. That assumes interest was not capitalised before you started tracking.") }
            item { Button(onClick = { nav.navigate(Routes.Plan) }) { Text("Repayment plan") } }
            items(positions, key = { it.debt.id }) { place ->
                val overdue = place.debt.dueDate?.let { it < today && place.outstandingMinor > 0 } == true
                Card(
                    onClick = { nav.navigate(Routes.debtDetail(place.debt.id)) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = LocalFinanceColors.current.oweBg)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(place.debt.name, style = MaterialTheme.typography.titleMedium)
                        Text(place.debt.creditor)
                        Text("Owed ${place.outstandingMinor.money(currency)} · ${Money.formatBps(place.debt.annualRateBps)} · ${place.debt.priority.name.lowercase()}")
                        place.debt.dueDate?.let { Text("Due ${it.pretty()}") }
                        if (overdue) Text("Overdue", color = MaterialTheme.colorScheme.error)
                        if (place.debt.isSample) Text("Sample data")
                        place.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (place.outstandingMinor > 0) {
                            Button(onClick = { nav.navigate(Routes.repayment(place.debt.id, 0)) }) { Text("I paid this") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DebtDetailScreen(id: Long, state: AppUiState, viewModel: AppViewModel, nav: NavHostController) {
    val debt = state.snapshot.debts.firstOrNull { it.id == id }
    if (debt == null) {
        Text("This debt is no longer in the records.", modifier = Modifier.padding(16.dp))
        return
    }
    val place = position(debt, state.snapshot.ledger)
    val currency = state.settings.currencyCode
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text(debt.name, style = MaterialTheme.typography.headlineMedium) }
        item { Text("${debt.creditor} · ${debt.type.name.lowercase().replace('_', ' ')}") }
        item { KeyValue("Original", debt.originalMinor.money(currency)) }
        item { KeyValue("Opening balance", debt.openingMinor.money(currency)) }
        item { KeyValue("Outstanding", place.outstandingMinor.money(currency)) }
        item { KeyValue("Principal repaid", place.principalRepaidMinor.money(currency)) }
        item { KeyValue("Estimated before tracking", place.estimatedPreTrackingPrincipalMinor.money(currency)) }
        item { KeyValue("Interest paid", place.interestPaidMinor.money(currency)) }
        item { Text("Interest between repayments is not added to the balance until you record a payment or a balance correction. Recorded payments use actual days divided by 365 unless you enter the split yourself.") }
        item {
            Button(onClick = { nav.navigate(Routes.repayment(debt.id, 0)) }) { Text("Record repayment") }
            OutlinedButton(onClick = { nav.navigate(Routes.debt(debt.id)) }) { Text("Edit") }
        }
        item {
            var corrected by remember { mutableStateOf("") }
            SectionTitle("Correct the balance")
            Text("Use this when a statement does not match the ledger. It is not a cash repayment.")
            MoneyField("New balance", corrected, { corrected = it })
            TextButton(onClick = {
                viewModel.correctBalance(debt.id, LocalDate.now(), Money.parse(corrected), "Balance correction") {}
            }) { Text("Save correction") }
        }
        item { SectionTitle("History") }
        items(place.entries.asReversed(), key = { it.id }) { row ->
            Text("${row.date.pretty()} · ${row.kind.name.lowercase()} · ${row.cashMinor.money(currency)}")
            Text("Principal ${row.principalMinor.money(currency)}, interest ${row.interestMinor.money(currency)}, balance ${row.balanceAfterMinor.money(currency)}")
            if (row.excessMinor > 0) Text("Overpayment ${row.excessMinor.money(currency)} did not reduce another debt.")
            if (row.notes.isNotBlank()) Text(row.notes)
            TextButton(onClick = {
                if (row.kind == LedgerKind.PAYMENT) nav.navigate(Routes.repayment(debt.id, row.id))
            }) { Text(if (row.kind == LedgerKind.PAYMENT) "Edit" else "Balance correction") }
            TextButton(onClick = { viewModel.deleteRepayment(row.id) {} }) { Text("Delete") }
        }
    }
}

@Composable
fun DebtForm(id: Long, state: AppUiState, viewModel: AppViewModel, onDone: () -> Unit) {
    val existing = state.snapshot.debts.firstOrNull { it.id == id }
    var name by remember(id) { mutableStateOf(existing?.name.orEmpty()) }
    var creditor by remember(id) { mutableStateOf(existing?.creditor.orEmpty()) }
    var type by remember(id) { mutableStateOf(existing?.type ?: DebtType.OTHER) }
    var original by remember(id) { mutableStateOf(existing?.originalMinor?.let { if (it == 0L) "" else majorText(it) }.orEmpty()) }
    var opening by remember(id) { mutableStateOf(existing?.openingMinor?.let { if (existing.originalMinor == 0L && it == 0L) "" else majorText(it) }.orEmpty()) }
    var start by remember(id) { mutableStateOf(existing?.startDate ?: LocalDate.now()) }
    var tracked by remember(id) { mutableStateOf(existing?.trackedFrom ?: LocalDate.now()) }
    var due by remember(id) { mutableStateOf(existing?.dueDate) }
    var agreed by remember(id) { mutableStateOf(existing?.agreedMinor?.let { majorText(it) } ?: "0") }
    var minimum by remember(id) { mutableStateOf(existing?.minimumMinor?.let { majorText(it) } ?: "0") }
    var frequency by remember(id) { mutableStateOf(existing?.frequency ?: Frequency.MONTHLY) }
    var rate by remember(id) { mutableStateOf(existing?.let { Money.formatBps(it.annualRateBps).removeSuffix("%") } ?: "0") }
    var priority by remember(id) { mutableStateOf(existing?.priority ?: Priority.MEDIUM) }
    var notes by remember(id) { mutableStateOf(existing?.notes.orEmpty()) }
    FormPage(if (id == 0L) "Add debt" else "Edit debt", onDone, {
        val record = (existing ?: debtDraft()).copy(
            id = id,
            name = name,
            creditor = creditor,
            type = type,
            originalMinor = Money.parse(original) ?: Money.parse(opening) ?: 0,
            openingMinor = Money.parse(opening) ?: Money.parse(original) ?: 0,
            startDate = start,
            trackedFrom = tracked,
            dueDate = due,
            agreedMinor = Money.parse(agreed) ?: 0,
            frequency = frequency,
            annualRateBps = Money.parsePercentToBps(rate) ?: -1,
            minimumMinor = Money.parse(minimum) ?: 0,
            priority = priority,
            notes = notes
        )
        viewModel.saveDebt(record, onDone)
    }) {
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(creditor, { creditor = it }, label = { Text("Person or organisation") }, modifier = Modifier.fillMaxWidth())
        OptionField("Type", type, DebtType.entries) { type = it }
        MoneyField("Original amount", original, { original = it })
        MoneyField("Amount you still owe", opening, { opening = it })
        Text("For a debt you already have, enter what is left to pay. If you have not paid any of it, leave this blank and the original amount is used.")
        DateField("Started", start) { start = it }
        DateField("Tracking from", tracked) { tracked = it }
        OptionField("Due date", if (due == null) "None" else "Set", listOf("None", "Set")) { if (it == "None") due = null else if (due == null) due = LocalDate.now() }
        due?.let { current -> DateField("Due", current) { due = it } }
        MoneyField("Agreed payment", agreed, { agreed = it })
        MoneyField("Minimum payment", minimum, { minimum = it })
        OptionField("Frequency", frequency, Frequency.entries) { frequency = it }
        OutlinedTextField(rate, { rate = it }, label = { Text("Interest rate % (0 if interest-free)") }, modifier = Modifier.fillMaxWidth())
        OptionField("Priority", priority, Priority.entries) { priority = it }
        OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
        if (id != 0L) TextButton(onClick = { viewModel.deleteDebt(id, onDone) }) { Text("Delete debt and its history") }
    }
}

@Composable
fun RepaymentForm(debtId: Long, id: Long, state: AppUiState, viewModel: AppViewModel, onDone: () -> Unit) {
    val existing = state.snapshot.ledger.firstOrNull { it.id == id }
    val debt = state.snapshot.debts.firstOrNull { it.id == debtId }
    val suggested = if (id == 0L) debt?.agreedMinor?.takeIf { it > 0 }?.let { majorText(it) }.orEmpty() else ""
    var amount by remember(id) { mutableStateOf(existing?.cashMinor?.let { majorText(it) } ?: suggested) }
    var principal by remember(id) { mutableStateOf(existing?.explicitPrincipal?.let { majorText(it) }.orEmpty()) }
    var interest by remember(id) { mutableStateOf(existing?.explicitInterest?.let { majorText(it) }.orEmpty()) }
    var date by remember(id) { mutableStateOf(existing?.date ?: LocalDate.now()) }
    var notes by remember(id) { mutableStateOf(existing?.notes.orEmpty()) }
    FormPage(if (id == 0L) "I paid this debt" else "Edit payment", onDone, {
        viewModel.saveRepayment(id, debtId, date, Money.parse(amount), Money.parse(principal.ifBlank { "" }), Money.parse(interest.ifBlank { "" }), notes, onDone)
    }) {
        Text(debt?.name ?: "Debt")
        Text("Leave principal and interest blank to calculate them from the rate and the days since the previous balance. Enter both if you want to record the lender's split.")
        MoneyField("Amount paid", amount, { amount = it })
        DateField("Date", date) { date = it }
        MoneyField("Principal (optional)", principal, { principal = it })
        MoneyField("Interest (optional)", interest, { interest = it })
        OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun PlanScreen(state: AppUiState, viewModel: AppViewModel, onBack: () -> Unit) {
    val positions = state.snapshot.debts.map { position(it, state.snapshot.ledger) }.filter { it.outstandingMinor > 0 }
    val plans = positions.map { planDebt(it.debt, it.outstandingMinor) }
    val minimums = plans.sumOf { it.minimumMonthlyMinor }
    var budgetText by remember(minimums) { mutableStateOf(majorText(state.settings.monthlyDebtBudgetMinor ?: minimums)) }
    var tie by remember { mutableStateOf(runCatching { RepaymentStrategy.valueOf(state.settings.planTieBreak) }.getOrDefault(RepaymentStrategy.DUE_DATE)) }
    val currency = state.settings.currencyCode
    val budget = Money.parse(budgetText) ?: 0L
    val report = briefing(plans, budget, tie, YearMonth.now()) { it.money(currency) }
    FormPage("Repayment plan", onBack, {
        viewModel.updateSettings { it.copy(monthlyDebtBudgetMinor = budget, planTieBreak = tie.name) }
        onBack()
    }) {
        Text("Avalanche puts extra money on the highest rate after minimums. It usually costs less interest when rates differ, and the first debt can take longer to clear.")
        Text("Snowball puts extra money on the smallest balance. A debt disappears sooner, which some people find easier to stick to, and it can cost more interest.")
        Text("For interest-free debts, due date or priority is the useful order. The estimate does not pick a strategy for you.")
        MoneyField("Monthly amount for all debts", budgetText, { budgetText = it })
        Text("Recorded minimums add up to ${minimums.money(currency)}. The amount above is what the estimate uses. It is not taken from remaining cash automatically.")
        OptionField("Interest-free order", tie, listOf(RepaymentStrategy.DUE_DATE, RepaymentStrategy.PRIORITY, RepaymentStrategy.SMALLEST_BALANCE)) { tie = it }
        Text(report.narrative)
        report.results.forEach { result ->
            val date = result.debtFreeDate?.pretty() ?: "No date"
            Text("${result.strategy.name.lowercase().replaceFirstChar { it.titlecase() }}: $date. Interest ${result.totalInterestMinor.money(currency)}.")
            result.warning?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        SectionTitle("Assumptions")
        report.results.firstOrNull()?.assumptions?.forEach { Text(it) }
    }
}

private fun majorText(minor: Long): String {
    val abs = kotlin.math.abs(minor)
    return "${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
}
