package com.myfinance.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.myfinance.core.AssistantContext
import com.myfinance.core.CategoryKind
import com.myfinance.core.FinancialAssistant
import com.myfinance.core.Money
import com.myfinance.core.compareYears
import com.myfinance.core.yearSummary
import java.math.BigDecimal
import java.time.LocalDate

@Composable
fun ReportsScreen(model: DesktopModel) {
    var year by remember { mutableIntStateOf(LocalDate.now().year) }
    val summary = yearSummary(model.snapshot, year, LocalDate.now())
    val comparison = compareYears(model.snapshot, year, year - 1, LocalDate.now())
    val colors = LocalFinanceColors.current
    val work = rememberWork(model)
    Page(title = "Reports", action = "Export CSV", onAction = {
        work {
            val file = model.mutate { writeCsvZip(snapshot(), LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)) }
            model.message = "Saved ${file.name}"
            openFile(file.parentFile)
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { year -= 1 }) { Text("‹") }
            Text(year.toString(), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { year += 1 }) { Text("›") }
        }
        Text("Cash flow ${model.money(summary.cashFlowMinor)}. Income received ${model.money(summary.incomeReceivedMinor)}. Living expenses ${model.money(summary.livingExpensesPaidMinor)}. Debt repayments ${model.money(summary.debtRepaymentsPaidMinor)}.")
        if (summary.incomplete) Text("This year is not finished, so the totals only include what is already recorded.")
        YearBars(summary.months)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Income", color = colors.incomeFg)
            Text("Living expenses", color = colors.expenseFg)
            Text("Debt repayments", color = colors.debtFg)
        }
        summary.bestCashFlow?.let { Text("Best complete month: ${it.month.month.name.lowercase().replaceFirstChar { c -> c.titlecase() }} ${model.money(it.cashFlowMinor)}") }
        summary.worstCashFlow?.let { Text("Worst complete month: ${it.month.month.name.lowercase().replaceFirstChar { c -> c.titlecase() }} ${model.money(it.cashFlowMinor)}") }
        Text("Compared with ${year - 1}: income ${signed(model, comparison.incomeDeltaMinor)}, living expenses ${signed(model, comparison.expenseDeltaMinor)}, cash flow ${signed(model, comparison.cashFlowDeltaMinor)}.")
        if (summary.incomeBySource.isNotEmpty()) {
            Text("Income by source", style = MaterialTheme.typography.titleLarge)
            summary.incomeBySource.forEach { Text("${it.name}  ${model.money(it.amountMinor)}") }
        }
        if (summary.expensesByCategory.isNotEmpty()) {
            Text("Living expenses by category", style = MaterialTheme.typography.titleLarge)
            summary.expensesByCategory.forEach { Text("${it.name}  ${model.money(it.amountMinor)}") }
        }
    }
}

@Composable
private fun YearBars(months: List<com.myfinance.core.MonthFigures>) {
    val max = months.maxOfOrNull { maxOf(it.incomeReceivedMinor, it.livingExpensesPaidMinor, it.debtRepaymentsPaidMinor) }?.coerceAtLeast(1) ?: 1
    val colors = LocalFinanceColors.current
    Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        months.forEach { month ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.height(120.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Bar(month.incomeReceivedMinor, max, colors.incomeFg, Modifier.weight(1f))
                    Bar(month.livingExpensesPaidMinor, max, colors.expenseFg, Modifier.weight(1f))
                    Bar(month.debtRepaymentsPaidMinor, max, colors.debtFg, Modifier.weight(1f))
                }
                Text(month.month.month.name.take(1), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun Bar(value: Long, max: Long, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val fraction = (value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(fraction).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(color))
    }
}

private fun signed(model: DesktopModel, minor: Long): String {
    val text = model.money(kotlin.math.abs(minor))
    return when {
        minor > 0 -> "+$text"
        minor < 0 -> "-$text"
        else -> text
    }
}

@Composable
fun AssistantScreen(model: DesktopModel) {
    var question by remember { mutableStateOf("") }
    val assistant = remember(model.settings.currencyCode) { FinancialAssistant { formatMoney(it, model.settings.currencyCode) } }
    val context = AssistantContext(
        today = LocalDate.now(),
        currencyCode = model.settings.currencyCode,
        locale = currencyLocale(model.settings.currencyCode),
        snapshot = model.snapshot,
        unallocatedCashMinor = model.settings.unallocatedCashMinor,
        monthlyDebtBudgetMinor = model.settings.monthlyDebtBudgetMinor,
        includesSample = model.snapshot.hasSampleData()
    )
    var answer by remember { mutableStateOf(assistant.answer("", context)) }
    val insights = assistant.insights(context)
    Page(title = "Assistant") {
        Text("Answers use the figures already stored on this computer. The assistant does not invent totals.")
        OutlinedTextField(
            question,
            { question = it },
            label = { Text("Ask about this month") },
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { answer = assistant.answer(question, context) }) { Text("Ask") }
            listOf("What did I earn?", "What do I still owe?", "When could I be debt-free?").forEach { sample ->
                TextButton(onClick = {
                    question = sample
                    answer = assistant.answer(sample, context)
                }) { Text(sample) }
            }
        }
        Text(answer.title, style = MaterialTheme.typography.titleLarge)
        Text(answer.summary)
        answer.figures.forEach { Text("${it.label}: ${model.money(it.amountMinor)}") }
        if (answer.action != null) Text(answer.action.orEmpty())
        answer.assumptions.forEach { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("From your records", style = MaterialTheme.typography.titleLarge)
        insights.forEach { item ->
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text(item.summary)
        }
    }
}

@Composable
fun SettingsScreen(model: DesktopModel) {
    var spare by remember(model.settings.unallocatedCashMinor) {
        mutableStateOf(model.settings.unallocatedCashMinor?.let { major(it) }.orEmpty())
    }
    var category by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(CategoryKind.EXPENSE) }
    var confirmDelete by remember { mutableStateOf(false) }
    val work = rememberWork(model)
    Page(title = "Settings") {
        Text("Records stay in a file on this computer. They are not copied from the Android or iPhone app, and this file is not the encrypted phone database.")
        Text(model.store.file.absolutePath, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChoiceField("Currency", model.settings.currencyCode, listOf("GBP", "USD", "EUR"), { it }) { code ->
            work { model.edit { saveSettings(readSettings().copy(currencyCode = code)) } }
        }
        ChoiceField("Theme", model.settings.theme.name.lowercase().replaceFirstChar { it.titlecase() }, ThemeMode.entries, { it.name.lowercase().replaceFirstChar { c -> c.titlecase() } }) { mode ->
            work { model.edit { saveSettings(readSettings().copy(theme = mode)) } }
        }
        Text("Changing the currency does not convert amounts you have already recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Field("Spare cash you want the assistant to know about", spare, { spare = it })
        TextButton(onClick = {
            work { model.edit { saveSettings(readSettings().copy(unallocatedCashMinor = Money.parse(spare))) } }
        }) { Text("Save spare cash") }
        Text("Categories", style = MaterialTheme.typography.titleLarge)
        Field("New category", category, { category = it })
        ChoiceField("Kind", if (kind == CategoryKind.INCOME) "Income" else "Expense", CategoryKind.entries, { if (it == CategoryKind.INCOME) "Income" else "Expense" }) { kind = it }
        TextButton(onClick = {
            work {
                val error = model.save { saveCategory(category, kind, false) }
                if (error == null) category = ""
            }
        }) { Text("Add category") }
        Text("Sample data", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { work { model.edit { loadSample() }; model.message = "Sample records were added." } }) { Text("Load sample") }
            TextButton(onClick = {
                work {
                    model.edit {
                        removeSample()
                        saveSettings(readSettings().copy(sampleSeeded = true))
                    }
                    model.message = "Sample records were removed."
                }
            }) { Text("Remove sample") }
        }
        Text("Delete everything", style = MaterialTheme.typography.titleLarge)
        Text("This deletes income, expenses, debts, bills, budgets, and savings on this computer. Categories stay.")
        TextButton(onClick = { confirmDelete = true }) { Text("Delete all records") }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete all records on this computer?",
            body = "Export a CSV first if you need a copy. This does not affect the phone apps.",
            confirm = "Delete",
            onConfirm = {
                confirmDelete = false
                work {
                    model.edit {
                        deleteAllFinancialData()
                        saveSettings(readSettings().copy(sampleSeeded = true, unallocatedCashMinor = null, monthlyDebtBudgetMinor = null))
                    }
                    model.message = "Records on this computer were deleted."
                }
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

private fun major(minor: Long): String = BigDecimal.valueOf(minor, 2).stripTrailingZeros().toPlainString()
