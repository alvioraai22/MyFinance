package com.myfinance.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.myfinance.core.BillRecord
import com.myfinance.core.BillStatus
import com.myfinance.core.BudgetAlert
import com.myfinance.core.CategoryKind
import com.myfinance.core.ExcessPolicy
import com.myfinance.core.Frequency
import com.myfinance.core.Money
import com.myfinance.core.PaymentMethod
import com.myfinance.core.SavingsGoalRecord
import com.myfinance.core.budgetPerformance
import com.myfinance.core.contains
import com.myfinance.core.savingsSummary
import java.math.BigDecimal
import java.time.LocalDate

@Composable
fun BillsScreen(model: DesktopModel) {
    var editing by remember { mutableStateOf<BillRecord?>(null) }
    var adding by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val colors = LocalFinanceColors.current
    val bills = model.snapshot.bills.filter { bill ->
        model.month.contains(bill.dueDate) || (bill.isOverdue(today) && bill.status != BillStatus.CANCELLED)
    }.sortedBy { it.dueDate }
    Box(Modifier.fillMaxSize()) {
        Page(title = "Bills", action = "Add bill", onAction = { adding = true }) {
            Text("Paying a bill creates one linked expense or debt repayment. Paying it again updates that link instead of adding a second one.")
            if (bills.isEmpty()) Text("No bills due this month.")
            bills.forEach { bill ->
                val late = if (bill.isOverdue(today)) "Overdue" else "Due ${bill.dueDate.pretty()}"
                RecordRow(
                    bill.title,
                    "$late · ${bill.status.label()}" + if (bill.isSample) " · Sample" else "",
                    model.money(bill.remainingMinor()),
                    colors.expenseFg,
                    onClick = { editing = bill }
                )
            }
        }
        if (adding || editing != null) BillForm(model, if (adding) null else editing) { adding = false; editing = null }
    }
}

@Composable
private fun BillForm(model: DesktopModel, existing: BillRecord?, onDismiss: () -> Unit) {
    val categories = model.snapshot.categories.filter { it.kind == CategoryKind.EXPENSE && !it.debtRepayment && !it.archived }.map { it.name }
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var amount by remember { mutableStateOf(existing?.let { major(it.amountMinor) }.orEmpty()) }
    var due by remember { mutableStateOf((existing?.dueDate ?: today()).toString()) }
    var frequency by remember { mutableStateOf(existing?.frequency ?: Frequency.ONE_TIME) }
    var until by remember { mutableStateOf(existing?.dueDate?.plusMonths(3)?.toString().orEmpty()) }
    var category by remember { mutableStateOf(existing?.categoryName ?: categories.firstOrNull().orEmpty()) }
    var debtId by remember { mutableStateOf(existing?.debtId) }
    var method by remember { mutableStateOf(existing?.paymentMethod ?: PaymentMethod.BANK_TRANSFER) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    var partial by remember { mutableStateOf("") }
    var policies by remember { mutableStateOf<Map<Long, ExcessPolicy>>(emptyMap()) }
    var excess by remember { mutableStateOf<RepaymentResult.NeedsExcess?>(null) }
    val work = rememberWork(model)
    val debts = model.snapshot.debts
    fun changeStatus(status: BillStatus, paidText: String?, newDue: LocalDate?, next: Map<Long, ExcessPolicy>) {
        val bill = existing ?: return
        val payDate = parseDate(due) ?: today()
        work {
            when (
                val result = model.mutate {
                    updateBillStatus(bill.id, status, paidText?.let(Money::parse), payDate, newDue, next)
                }
            ) {
                RepaymentResult.Saved -> onDismiss()
                is RepaymentResult.Failed -> model.message = result.message
                is RepaymentResult.NeedsExcess -> excess = result
            }
        }
    }
    FormOverlay(onDismiss) {
        Text(if (existing == null) "Add bill" else "Bill", style = MaterialTheme.typography.titleLarge)
        Field("Name", title, { title = it })
        Field("Amount", amount, { amount = it })
        Field("Due date", due, { due = it })
        ChoiceField("Repeat", frequency.label(), Frequency.entries, { it.label() }) { frequency = it }
        if (frequency != Frequency.ONE_TIME) Field("Repeat until", until, { until = it })
        if (categories.isNotEmpty()) ChoiceField("Category", if (debtId == null) category else "Debt repayment", categories, { it }) {
            category = it
            debtId = null
        }
        if (debts.isNotEmpty()) {
            ChoiceField(
                "Debt",
                debts.firstOrNull { it.id == debtId }?.name ?: "None",
                listOf<Long?>(null) + debts.map { it.id },
                { id -> debts.firstOrNull { it.id == id }?.name ?: "None" }
            ) { debtId = it }
        }
        ChoiceField("Payment", method.label(), PaymentMethod.entries, { it.label() }) { method = it }
        Field("Notes", notes, { notes = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val dueDate = parseDate(due)
                if (dueDate == null) {
                    model.message = "Enter the due date as YYYY-MM-DD."
                    return@Button
                }
                val horizon = if (frequency == Frequency.ONE_TIME) null else parseDate(until)
                if (frequency != Frequency.ONE_TIME && horizon == null) {
                    model.message = "Enter the repeat end date as YYYY-MM-DD."
                    return@Button
                }
                work {
                    val error = model.save {
                        saveBill(
                            existing?.id ?: 0, title, Money.parse(amount), dueDate, frequency, debtId,
                            if (debtId == null) category else null, method, existing?.reminderDays ?: 2, notes, horizon
                        )
                    }
                    if (error == null) onDismiss()
                }
            }) { Text("Save") }
            TextButton(onClick = onDismiss) { Text("Close") }
        }
        if (existing != null && existing.status != BillStatus.CANCELLED) {
            Field("Partial amount", partial, { partial = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { changeStatus(BillStatus.PAID, null, null, policies) }) { Text("Mark paid") }
                TextButton(onClick = { changeStatus(BillStatus.PARTIAL, partial, null, policies) }) { Text("Mark partial") }
                TextButton(onClick = {
                    val nextDue = parseDate(due)
                    if (nextDue == null) model.message = "Enter the new due date as YYYY-MM-DD."
                    else changeStatus(BillStatus.POSTPONED, null, nextDue, policies)
                }) { Text("Postpone") }
                TextButton(onClick = { changeStatus(BillStatus.CANCELLED, null, null, policies) }) { Text("Cancel") }
            }
            if (existing.linkedExpenseId == null && existing.linkedRepaymentId == null) {
                TextButton(onClick = {
                    work {
                        val error = model.save { deleteBill(existing.id) }
                        if (error == null) onDismiss()
                    }
                }) { Text("Delete") }
            }
        }
    }
    val prompt = excess
    if (prompt != null && existing != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { excess = null },
            title = { Text("This payment is larger than the balance") },
            text = { Text("Clearing the debt takes ${model.money(prompt.payoffMinor)}. The extra is ${model.money(prompt.excessMinor)}.") },
            confirmButton = {
                TextButton(onClick = {
                    val next = policies + (prompt.eventId to ExcessPolicy.RECORD_EXCESS)
                    policies = next
                    excess = null
                    changeStatus(BillStatus.PAID, null, null, next)
                }) { Text("Record the extra") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val next = policies + (prompt.eventId to ExcessPolicy.REDUCE_TO_PAYOFF)
                    policies = next
                    excess = null
                    changeStatus(BillStatus.PAID, null, null, next)
                }) { Text("Pay the exact balance") }
            }
        )
    }
}

@Composable
fun BudgetsScreen(model: DesktopModel) {
    var adding by remember { mutableStateOf(false) }
    val rows = budgetPerformance(model.snapshot, model.month)
    Box(Modifier.fillMaxSize()) {
        Page(title = "Budgets", action = "Set budget", onAction = { adding = true }) {
            if (rows.isEmpty()) Text("No budgets for this month. A budget compares what you planned with what you have paid.")
            rows.forEach { row ->
                val name = if (row.debtBudget) "Debt repayments" else row.categoryName.orEmpty()
                val fraction = if (row.percentUsed.isFinite()) row.percentUsed.toFloat() else 1f
                BudgetBar(
                    name,
                    "${model.money(row.spentMinor)} of ${model.money(row.budgetedMinor)}",
                    fraction,
                    row.alert == BudgetAlert.OVER
                )
            }
        }
        if (adding) BudgetForm(model) { adding = false }
    }
}

@Composable
private fun BudgetForm(model: DesktopModel, onDismiss: () -> Unit) {
    val categories = model.snapshot.categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived }.map { it.name }
    var category by remember { mutableStateOf(categories.firstOrNull { it != "Debt repayments" }.orEmpty()) }
    var debt by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf("") }
    val work = rememberWork(model)
    FormOverlay(onDismiss) {
        Text("Budget for ${model.month.month.name.lowercase().replaceFirstChar { it.titlecase() }} ${model.month.year}", style = MaterialTheme.typography.titleLarge)
        CheckRow("This is the debt repayment budget", debt) { debt = it }
        if (!debt && categories.isNotEmpty()) ChoiceField("Category", category, categories.filter { it != "Debt repayments" }, { it }) { category = it }
        Field("Limit", limit, { limit = it })
        Button(onClick = {
            work {
                val error = model.save { saveBudget(model.month.year, model.month.monthValue, Money.parse(limit), category, debt) }
                if (error == null) onDismiss()
            }
        }) { Text("Save") }
    }
}

@Composable
fun SavingsScreen(model: DesktopModel) {
    var addingGoal by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SavingsGoalRecord?>(null) }
    var moving by remember { mutableStateOf(false) }
    val summary = savingsSummary(model.snapshot)
    val colors = LocalFinanceColors.current
    Box(Modifier.fillMaxSize()) {
        Page(title = "Savings", action = "Add goal", onAction = { addingGoal = true }) {
            Text("Savings are not living expenses. A contribution is money you set aside, and a withdrawal brings it back.")
            Button(onClick = { moving = true }) { Text("Record contribution or withdrawal") }
            summary.byGoal.forEach { goal ->
                val gap = summary.emergencyGapMinor
                val target = goal.targetMinor
                val note = when {
                    goal.emergency && gap != null -> "Emergency · gap ${model.money(gap)}"
                    target != null -> "Target ${model.money(target)}"
                    else -> "No target"
                }
                RecordRow(goal.name, note, model.money(goal.balanceMinor), colors.saveFg, onClick = {
                    editing = model.snapshot.goals.firstOrNull { it.id == goal.goalId }
                })
            }
            Text("Movements", style = MaterialTheme.typography.titleLarge)
            val work = rememberWork(model)
            model.snapshot.savings.sortedByDescending { it.date }.take(30).forEach { row ->
                val goalName = model.snapshot.goals.firstOrNull { it.id == row.goalId }?.name ?: "General savings"
                RecordRow(goalName, row.date.pretty() + if (row.isSample) " · Sample" else "", model.money(row.amountMinor), colors.saveFg, onClick = {}) {
                    TextButton(onClick = { work { model.edit { deleteSavings(row.id) } } }) { Text("Delete") }
                }
            }
        }
        if (addingGoal || editing != null) GoalForm(model, if (addingGoal) null else editing) { addingGoal = false; editing = null }
        if (moving) SavingsForm(model) { moving = false }
    }
}

@Composable
private fun GoalForm(model: DesktopModel, existing: SavingsGoalRecord?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var target by remember { mutableStateOf(existing?.let { major(it.targetMinor) }.orEmpty()) }
    var emergency by remember { mutableStateOf(existing?.emergency ?: false) }
    val work = rememberWork(model)
    FormOverlay(onDismiss) {
        Text(if (existing == null) "Add goal" else "Edit goal", style = MaterialTheme.typography.titleLarge)
        Field("Name", name, { name = it })
        Field("Target", target, { target = it })
        CheckRow("This is the emergency fund", emergency) { emergency = it }
        Button(onClick = {
            work {
                val saved = model.mutate { saveGoal(existing?.id ?: 0, name, Money.parse(target), emergency) }
                if (saved.error != null) model.message = saved.error else onDismiss()
            }
        }) { Text("Save") }
        if (existing != null) {
            TextButton(onClick = {
                work {
                    val error = model.save { deleteGoal(existing.id) }
                    if (error == null) onDismiss()
                }
            }) { Text("Delete goal") }
        }
    }
}

@Composable
private fun SavingsForm(model: DesktopModel, onDismiss: () -> Unit) {
    val goals = model.snapshot.goals
    var goalId by remember { mutableStateOf<Long?>(goals.firstOrNull()?.id) }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(today().toString()) }
    var withdrawal by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    val work = rememberWork(model)
    FormOverlay(onDismiss) {
        Text(if (withdrawal) "Withdrawal" else "Contribution", style = MaterialTheme.typography.titleLarge)
        ChoiceField(
            "Goal",
            goals.firstOrNull { it.id == goalId }?.name ?: "General savings",
            listOf<Long?>(null) + goals.map { it.id },
            { id -> goals.firstOrNull { it.id == id }?.name ?: "General savings" }
        ) { goalId = it }
        Field("Amount", amount, { amount = it })
        Field("Date", date, { date = it })
        Field("Notes", notes, { notes = it })
        CheckRow("This is a withdrawal", withdrawal) { withdrawal = it }
        Button(onClick = {
            val parsed = parseDate(date)
            if (parsed == null) {
                model.message = "Enter the date as YYYY-MM-DD."
                return@Button
            }
            work {
                val error = model.save { saveSavings(goalId, Money.parse(amount), withdrawal, parsed, notes) }
                if (error == null) onDismiss()
            }
        }) { Text("Save") }
    }
}

private fun major(minor: Long): String = BigDecimal.valueOf(minor, 2).stripTrailingZeros().toPlainString()
