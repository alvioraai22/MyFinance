package com.myfinance.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.myfinance.core.DebtRecord
import com.myfinance.core.DebtType
import com.myfinance.core.ExcessPolicy
import com.myfinance.core.Frequency
import com.myfinance.core.LedgerKind
import com.myfinance.core.Money
import com.myfinance.core.PlanDebt
import com.myfinance.core.Priority
import com.myfinance.core.RepaymentStrategy
import com.myfinance.core.briefing
import com.myfinance.core.planDebt
import com.myfinance.core.position
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

private sealed interface DebtDialog {
    data object Add : DebtDialog
    data class Edit(val debt: DebtRecord) : DebtDialog
    data class Pay(val debtId: Long) : DebtDialog
    data class Correct(val debtId: Long) : DebtDialog
}

@Composable
fun DebtsScreen(model: DesktopModel) {
    var selected by remember { mutableStateOf<Long?>(null) }
    var dialog by remember { mutableStateOf<DebtDialog?>(null) }
    val colors = LocalFinanceColors.current
    val positions = model.snapshot.debts.map { position(it, model.snapshot.ledger) }
    val current = positions.firstOrNull { it.debt.id == selected } ?: positions.firstOrNull()
    Box(Modifier.fillMaxSize()) {
        Page(title = "Debts", action = "Add debt", onAction = { dialog = DebtDialog.Add }, scroll = false) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(0.4f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (positions.isEmpty()) Text("No debts yet. Add one to track the balance and the payments you make.")
                    positions.forEach { place ->
                        val subtitle = buildString {
                            append(place.debt.creditor)
                            if (place.closed) append(" · Paid off")
                            if (place.debt.isSample) append(" · Sample")
                        }
                        RecordRow(place.debt.name, subtitle, model.money(place.outstandingMinor), colors.oweFg, onClick = {
                            selected = place.debt.id
                        })
                        if (place.error != null) Text(place.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    }
                }
                Column(Modifier.weight(0.6f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val shown = current
                    if (shown == null) {
                        Text("A repayment recorded here is not also counted as a living expense.")
                    } else {
                        DebtDetail(model, shown.debt, onEdit = { dialog = DebtDialog.Edit(shown.debt) }, onPay = { dialog = DebtDialog.Pay(shown.debt.id) }, onCorrect = { dialog = DebtDialog.Correct(shown.debt.id) })
                    }
                    DebtPlan(model, positions.map { planDebt(it.debt, it.outstandingMinor) })
                }
            }
        }
        when (val open = dialog) {
            null -> Unit
            DebtDialog.Add -> DebtForm(model, null) { dialog = null }
            is DebtDialog.Edit -> DebtForm(model, open.debt) { dialog = null }
            is DebtDialog.Pay -> RepaymentForm(model, open.debtId) { dialog = null }
            is DebtDialog.Correct -> CorrectionForm(model, open.debtId) { dialog = null }
        }
    }
}

@Composable
private fun DebtDetail(
    model: DesktopModel,
    debt: DebtRecord,
    onEdit: () -> Unit,
    onPay: () -> Unit,
    onCorrect: () -> Unit
) {
    val place = position(debt, model.snapshot.ledger)
    val work = rememberWork(model)
    Text(debt.name, style = MaterialTheme.typography.titleLarge)
    Text("${debt.creditor} · ${debt.type.label()} · ${Money.formatBps(debt.annualRateBps)} · ${debt.priority.label()}")
    Text("Outstanding ${model.money(place.outstandingMinor)}. Interest paid ${model.money(place.interestPaidMinor)}.")
    if (place.error != null) Text(place.error.orEmpty(), color = MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPay) { Text("Add repayment") }
        OutlinedButton(onClick = onCorrect) { Text("Correct balance") }
        OutlinedButton(onClick = onEdit) { Text("Edit") }
    }
    place.entries.sortedByDescending { it.date }.forEach { entry ->
        val label = if (entry.kind == LedgerKind.PAYMENT) {
            "Principal ${model.money(entry.principalMinor)} · interest ${model.money(entry.interestMinor)}"
        } else {
            "Balance correction"
        }
        RecordRow(entry.date.pretty(), label, model.money(entry.balanceAfterMinor), LocalFinanceColors.current.debtFg, onClick = {}) {
            TextButton(onClick = { work { model.save { deleteRepayment(entry.id) } } }) { Text("Delete") }
        }
    }
    TextButton(onClick = { work { model.edit { deleteDebt(debt.id) } } }) { Text("Delete debt") }
}

@Composable
private fun DebtPlan(model: DesktopModel, debts: List<PlanDebt>) {
    var budgetText by remember(model.settings.monthlyDebtBudgetMinor) {
        mutableStateOf(model.settings.monthlyDebtBudgetMinor?.let { major(it) }.orEmpty())
    }
    val work = rememberWork(model)
    val tie = runCatching { RepaymentStrategy.valueOf(model.settings.planTieBreak) }.getOrDefault(RepaymentStrategy.DUE_DATE)
    val budget = model.settings.monthlyDebtBudgetMinor ?: debts.sumOf { it.minimumMonthlyMinor }
    val brief = briefing(debts, budget, tie, YearMonth.from(LocalDate.now()), model::money)
    Text("Payoff estimate", style = MaterialTheme.typography.titleLarge)
    Text(brief.narrative, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Field("Monthly amount for this estimate", budgetText, { budgetText = it })
    ChoiceField("Also compare", tie.label(), RepaymentStrategy.entries, { it.label() }) { strategy ->
        work { model.edit { saveSettings(readSettings().copy(planTieBreak = strategy.name)) } }
    }
    TextButton(onClick = {
        work { model.edit { saveSettings(readSettings().copy(monthlyDebtBudgetMinor = Money.parse(budgetText))) } }
    }) { Text("Use this monthly amount") }
    brief.results.forEach { result ->
        val whenFree = if (result.feasible) result.debtFreeDate?.pretty() ?: "No balance to clear" else "No debt-free date"
        Text("${result.strategy.label()}: $whenFree. Interest ${model.money(result.totalInterestMinor)}.")
        if (!result.warning.isNullOrBlank()) Text(result.warning.orEmpty(), color = MaterialTheme.colorScheme.error)
    }
    Text("This estimate uses balance × APR / 12. A recorded payment uses day-count interest, so the two can differ by a small amount.", color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DebtForm(model: DesktopModel, existing: DebtRecord?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var creditor by remember { mutableStateOf(existing?.creditor.orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: DebtType.OTHER) }
    var original by remember { mutableStateOf(existing?.let { major(it.originalMinor) }.orEmpty()) }
    var opening by remember { mutableStateOf(existing?.let { major(it.openingMinor) }.orEmpty()) }
    var start by remember { mutableStateOf((existing?.startDate ?: today()).toString()) }
    var tracked by remember { mutableStateOf((existing?.trackedFrom ?: today()).toString()) }
    var due by remember { mutableStateOf(existing?.dueDate?.toString().orEmpty()) }
    var agreed by remember { mutableStateOf(existing?.let { major(it.agreedMinor) } ?: "0") }
    var minimum by remember { mutableStateOf(existing?.let { major(it.minimumMinor) } ?: "0") }
    var rate by remember { mutableStateOf(existing?.let { Money.formatBps(it.annualRateBps).removeSuffix("%") } ?: "0") }
    var frequency by remember { mutableStateOf(existing?.frequency ?: Frequency.MONTHLY) }
    var priority by remember { mutableStateOf(existing?.priority ?: Priority.MEDIUM) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    val work = rememberWork(model)
    FormOverlay(onDismiss) {
        Text(if (existing == null) "Add debt" else "Edit debt", style = MaterialTheme.typography.titleLarge)
        Field("Name", name, { name = it })
        Field("Who you owe", creditor, { creditor = it })
        ChoiceField("Type", type.label(), DebtType.entries, { it.label() }) { type = it }
        Field("Original amount", original, { original = it })
        Field("Balance when tracking starts", opening, { opening = it })
        Field("Start date", start, { start = it })
        Field("Tracking starts", tracked, { tracked = it })
        Field("Due date, if any", due, { due = it })
        Field("Agreed payment", agreed, { agreed = it })
        Field("Minimum payment", minimum, { minimum = it })
        Field("Interest rate %", rate, { rate = it })
        ChoiceField("Payment frequency", frequency.label(), Frequency.entries, { it.label() }) { frequency = it }
        ChoiceField("Priority", priority.label(), Priority.entries, { it.label() }) { priority = it }
        Field("Notes", notes, { notes = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val startDate = parseDate(start)
                val trackedDate = parseDate(tracked)
                if (startDate == null || trackedDate == null) {
                    model.message = "Enter dates as YYYY-MM-DD."
                    return@Button
                }
                val dueDate = if (due.isBlank()) null else parseDate(due)
                if (due.isNotBlank() && dueDate == null) {
                    model.message = "Enter the due date as YYYY-MM-DD."
                    return@Button
                }
                work {
                    val saved = model.mutate {
                        saveDebt(
                            DebtRecord(
                                id = existing?.id ?: 0,
                                name = name,
                                creditor = creditor,
                                type = type,
                                originalMinor = Money.parse(original) ?: 0,
                                openingMinor = Money.parse(opening) ?: -1,
                                startDate = startDate,
                                trackedFrom = trackedDate,
                                dueDate = dueDate,
                                agreedMinor = Money.parse(agreed) ?: -1,
                                frequency = frequency,
                                annualRateBps = Money.parsePercentToBps(rate) ?: -1,
                                minimumMinor = Money.parse(minimum) ?: -1,
                                priority = priority,
                                notes = notes,
                                isSample = existing?.isSample ?: false
                            )
                        )
                    }
                    if (saved.error != null) model.message = saved.error else onDismiss()
                }
            }) { Text("Save") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    }
}

@Composable
private fun RepaymentForm(model: DesktopModel, debtId: Long, onDismiss: () -> Unit) {
    var date by remember { mutableStateOf(today().toString()) }
    var amount by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var excess by remember { mutableStateOf<RepaymentResult.NeedsExcess?>(null) }
    var policies by remember { mutableStateOf<Map<Long, ExcessPolicy>>(emptyMap()) }
    val work = rememberWork(model)
    fun submit(next: Map<Long, ExcessPolicy>) {
        val parsed = parseDate(date)
        if (parsed == null) {
            model.message = "Enter the date as YYYY-MM-DD."
            return
        }
        work {
            when (val result = model.mutate { saveRepayment(0, debtId, parsed, Money.parse(amount), null, null, notes, next) }) {
                RepaymentResult.Saved -> onDismiss()
                is RepaymentResult.Failed -> model.message = result.message
                is RepaymentResult.NeedsExcess -> excess = result
            }
        }
    }
    FormOverlay(onDismiss) {
        Text("Add repayment", style = MaterialTheme.typography.titleLarge)
        Text("The app splits interest and principal from the balance and the rate. A repayment is not added again as a living expense.")
        Field("Date", date, { date = it })
        Field("Amount paid", amount, { amount = it })
        Field("Notes", notes, { notes = it })
        Button(onClick = { submit(policies) }) { Text("Save repayment") }
    }
    val prompt = excess
    if (prompt != null) {
        AlertDialog(
            onDismissRequest = { excess = null },
            title = { Text("This payment is larger than the balance") },
            text = {
                Text(
                    "The amount needed to clear the debt is ${model.money(prompt.payoffMinor)}. " +
                        "The extra ${model.money(prompt.excessMinor)} cannot reduce the balance below zero."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val next = policies + (prompt.eventId to ExcessPolicy.RECORD_EXCESS)
                    policies = next
                    excess = null
                    submit(next)
                }) { Text("Record the extra") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val next = policies + (prompt.eventId to ExcessPolicy.REDUCE_TO_PAYOFF)
                    policies = next
                    excess = null
                    submit(next)
                }) { Text("Pay the exact balance") }
            }
        )
    }
}

@Composable
private fun CorrectionForm(model: DesktopModel, debtId: Long, onDismiss: () -> Unit) {
    var date by remember { mutableStateOf(today().toString()) }
    var balance by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    val work = rememberWork(model)
    FormOverlay(onDismiss) {
        Text("Correct the balance", style = MaterialTheme.typography.titleLarge)
        Field("Date", date, { date = it })
        Field("Balance after correction", balance, { balance = it })
        Field("Notes", notes, { notes = it })
        Button(onClick = {
            val parsed = parseDate(date)
            if (parsed == null) {
                model.message = "Enter the date as YYYY-MM-DD."
                return@Button
            }
            work {
                val error = model.save { correctBalance(debtId, parsed, Money.parse(balance), notes) }
                if (error == null) onDismiss()
            }
        }) { Text("Save correction") }
    }
}

private fun major(minor: Long): String = BigDecimal.valueOf(minor, 2).stripTrailingZeros().toPlainString()
