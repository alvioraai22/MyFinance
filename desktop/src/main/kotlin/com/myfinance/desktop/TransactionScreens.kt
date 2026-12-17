package com.myfinance.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.layout.Arrangement
import com.myfinance.core.CategoryKind
import com.myfinance.core.ExpenseRecord
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.Frequency
import com.myfinance.core.IncomeRecord
import com.myfinance.core.IncomeStatus
import com.myfinance.core.Money
import com.myfinance.core.PaymentMethod
import com.myfinance.core.contains

@Composable
fun TransactionsScreen(model: DesktopModel) {
    var incomeTab by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var income by remember { mutableStateOf<IncomeRecord?>(null) }
    var expense by remember { mutableStateOf<ExpenseRecord?>(null) }
    var addingIncome by remember { mutableStateOf(false) }
    var addingExpense by remember { mutableStateOf(false) }
    val colors = LocalFinanceColors.current
    val work = rememberWork(model)
    val incomes = model.snapshot.incomes.filter {
        model.month.contains(it.date) && (query.isBlank() || it.source.contains(query, true) || it.categoryName.contains(query, true))
    }
    val expenses = model.snapshot.expenses.filter {
        model.month.contains(it.date) && (query.isBlank() || it.description.contains(query, true) || it.categoryName.contains(query, true))
    }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        Page(
            title = "Transactions",
            action = if (incomeTab) "Add income" else "Add expense",
            onAction = { if (incomeTab) addingIncome = true else addingExpense = true }
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (incomeTab) Button(onClick = {}) { Text("Income") } else OutlinedButton(onClick = { incomeTab = true }) { Text("Income") }
                if (!incomeTab) Button(onClick = {}) { Text("Expenses") } else OutlinedButton(onClick = { incomeTab = false }) { Text("Expenses") }
            }
            Field("Search", query, { query = it })
            val rows = if (incomeTab) incomes else emptyList()
            if (incomeTab && rows.isEmpty()) Text("No income in this month.")
            if (!incomeTab && expenses.isEmpty()) Text("No expenses in this month.")
            if (incomeTab) {
                incomes.sortedByDescending { it.date }.forEach { row ->
                    RecordRow(
                        row.source,
                        "${row.date.pretty()} · ${row.categoryName} · ${row.status.label()}" + if (row.isSample) " · Sample" else "",
                        model.money(row.amountMinor),
                        colors.incomeFg,
                        onClick = { income = row }
                    )
                }
            } else {
                expenses.sortedByDescending { it.date }.forEach { row ->
                    RecordRow(
                        row.description,
                        "${row.date.pretty()} · ${row.categoryName} · ${row.status.label()}" + if (row.isSample) " · Sample" else "",
                        model.money(row.countedMinor),
                        colors.expenseFg,
                        onClick = { expense = row }
                    )
                }
            }
        }
        if (addingIncome || income != null) {
            IncomeForm(model, income, onDismiss = { addingIncome = false; income = null }, work)
        }
        if (addingExpense || expense != null) {
            ExpenseForm(model, expense, onDismiss = { addingExpense = false; expense = null }, work)
        }
    }
}

@Composable
private fun IncomeForm(
    model: DesktopModel,
    existing: IncomeRecord?,
    onDismiss: () -> Unit,
    work: (suspend () -> Unit) -> Unit
) {
    val categories = model.snapshot.categories.filter { it.kind == CategoryKind.INCOME && !it.archived }.map { it.name }
    var source by remember { mutableStateOf(existing?.source.orEmpty()) }
    var amount by remember { mutableStateOf(existing?.amountMinor?.let { major(it) }.orEmpty()) }
    var date by remember { mutableStateOf((existing?.date ?: today()).toString()) }
    var category by remember { mutableStateOf(existing?.categoryName ?: categories.firstOrNull().orEmpty()) }
    var status by remember { mutableStateOf(existing?.status ?: IncomeStatus.RECEIVED) }
    var frequency by remember { mutableStateOf(existing?.frequency ?: Frequency.ONE_TIME) }
    var until by remember { mutableStateOf(existing?.date?.plusMonths(3)?.toString().orEmpty()) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    var updateFuture by remember { mutableStateOf(false) }
    var deleteFuture by remember { mutableStateOf(false) }
    FormOverlay(onDismiss) {
        Text(if (existing == null) "Add income" else "Edit income", style = MaterialTheme.typography.titleLarge)
        Field("Source", source, { source = it })
        Field("Amount", amount, { amount = it })
        Field("Date (YYYY-MM-DD)", date, { date = it })
        if (categories.isNotEmpty()) ChoiceField("Category", category, categories, { it }) { category = it }
        ChoiceField("Status", status.label(), IncomeStatus.entries, { it.label() }) { status = it }
        ChoiceField("Repeat", frequency.label(), Frequency.entries, { it.label() }) { frequency = it }
        if (frequency != Frequency.ONE_TIME) Field("Repeat until (YYYY-MM-DD)", until, { until = it })
        Field("Notes", notes, { notes = it })
        if (existing?.seriesId != null) CheckRow("Update later expected entries", updateFuture) { updateFuture = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val parsedDate = parseDate(date)
                if (parsedDate == null) {
                    model.message = "Enter the date as YYYY-MM-DD."
                    return@Button
                }
                val horizon = if (frequency == Frequency.ONE_TIME) null else parseDate(until)
                if (frequency != Frequency.ONE_TIME && horizon == null) {
                    model.message = "Enter the repeat end date as YYYY-MM-DD."
                    return@Button
                }
                work {
                    val error = model.save {
                        saveIncome(
                            existing?.id ?: 0, source, Money.parse(amount), parsedDate, frequency, category,
                            status, notes, horizon, updateFuture
                        )
                    }
                    if (error == null) onDismiss()
                }
            }) { Text("Save") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
        if (existing != null) {
            if (existing.seriesId != null) CheckRow("Also delete later expected entries", deleteFuture) { deleteFuture = it }
            TextButton(onClick = {
                work {
                    model.edit { deleteIncome(existing.id, deleteFuture) }
                    onDismiss()
                }
            }) { Text("Delete") }
        }
    }
}

@Composable
private fun ExpenseForm(
    model: DesktopModel,
    existing: ExpenseRecord?,
    onDismiss: () -> Unit,
    work: (suspend () -> Unit) -> Unit
) {
    val categories = model.snapshot.categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived && !it.debtRepayment }.map { it.name }
    var description by remember { mutableStateOf(existing?.description.orEmpty()) }
    var amount by remember { mutableStateOf(existing?.let { major(it.amountMinor) }.orEmpty()) }
    var paid by remember { mutableStateOf(existing?.let { major(it.paidAmountMinor) }.orEmpty()) }
    var date by remember { mutableStateOf((existing?.date ?: today()).toString()) }
    var category by remember { mutableStateOf(existing?.categoryName ?: categories.firstOrNull().orEmpty()) }
    var method by remember { mutableStateOf(existing?.paymentMethod ?: PaymentMethod.DEBIT_CARD) }
    var status by remember { mutableStateOf(existing?.status ?: ExpenseStatus.PAID) }
    var frequency by remember { mutableStateOf(existing?.frequency ?: Frequency.ONE_TIME) }
    var until by remember { mutableStateOf(existing?.date?.plusMonths(12)?.toString().orEmpty()) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    var updateFuture by remember { mutableStateOf(false) }
    FormOverlay(onDismiss) {
        Text(if (existing == null) "Add expense" else "Edit expense", style = MaterialTheme.typography.titleLarge)
        Field("Description", description, { description = it })
        Field("Amount", amount, { amount = it })
        if (status == ExpenseStatus.PARTIAL) Field("Amount paid", paid, { paid = it })
        Field("Date (YYYY-MM-DD)", date, { date = it })
        if (categories.isNotEmpty()) ChoiceField("Category", category, categories, { it }) { category = it }
        ChoiceField("Payment", method.label(), PaymentMethod.entries, { it.label() }) { method = it }
        ChoiceField("Status", status.label(), ExpenseStatus.entries, { it.label() }) { status = it }
        ChoiceField("Repeat", frequency.label(), Frequency.entries, { it.label() }) { frequency = it }
        if (frequency != Frequency.ONE_TIME) Field("Repeat until (YYYY-MM-DD)", until, { until = it })
        Field("Notes", notes, { notes = it })
        if (existing?.seriesId != null) CheckRow("Update later unpaid entries", updateFuture) { updateFuture = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val parsedDate = parseDate(date)
                if (parsedDate == null) {
                    model.message = "Enter the date as YYYY-MM-DD."
                    return@Button
                }
                val horizon = if (frequency == Frequency.ONE_TIME) null else parseDate(until)
                if (frequency != Frequency.ONE_TIME && horizon == null) {
                    model.message = "Enter the repeat end date as YYYY-MM-DD."
                    return@Button
                }
                work {
                    val error = model.save {
                        saveExpense(
                            existing?.id ?: 0, description, Money.parse(amount), parsedDate, category, method,
                            frequency, status, Money.parse(paid), notes, horizon, updateFuture
                        )
                    }
                    if (error == null) onDismiss()
                }
            }) { Text("Save") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
        if (existing?.seriesId != null && existing.frequency != Frequency.ONE_TIME) {
            TextButton(onClick = {
                work {
                    model.edit { stopFutureExpenses(existing.id) }
                    onDismiss()
                }
            }) { Text("Stop future repeats") }
        }
        if (existing != null && existing.billId == null && existing.linkedRepaymentId == null) {
            TextButton(onClick = {
                work {
                    val error = model.save { deleteExpense(existing.id) }
                    if (error == null) onDismiss()
                }
            }) { Text("Delete") }
        }
    }
}

private fun major(minor: Long): String = java.math.BigDecimal.valueOf(minor, 2).toPlainString()
