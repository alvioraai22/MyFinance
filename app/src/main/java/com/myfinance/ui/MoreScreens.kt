package com.myfinance.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.myfinance.ai.AiNarrator
import com.myfinance.core.AssistantContext
import com.myfinance.core.CategoryKind
import com.myfinance.core.FinancialAssistant
import com.myfinance.core.Money
import com.myfinance.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

@Composable
fun MoreScreen(state: AppUiState, viewModel: AppViewModel, nav: NavHostController) {
    var confirmDelete by remember { mutableStateOf(false) }
    var cash by remember(state.settings.unallocatedCashMinor) {
        mutableStateOf(state.settings.unallocatedCashMinor?.let { majorText(it) }.orEmpty())
    }
    var aiUrl by remember(state.settings.aiBaseUrl) { mutableStateOf(state.settings.aiBaseUrl) }
    var aiKey by remember { mutableStateOf("") }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Settings and assistant", style = MaterialTheme.typography.headlineMedium) }
        item { Button(onClick = { nav.navigate(Routes.Assistant) }) { Text("Open financial assistant") } }
        item { TextButton(onClick = { nav.navigate(Routes.Savings) }) { Text("Savings") } }
        item { TextButton(onClick = { nav.navigate(Routes.Budgets) }) { Text("Budgets") } }
        item { TextButton(onClick = { nav.navigate(Routes.Bills) }) { Text("Bills and reminders") } }
        item { TextButton(onClick = { nav.navigate(Routes.Categories) }) { Text("Categories") } }
        item {
            SectionTitle("Appearance")
            OptionField("Theme", state.settings.theme, ThemeMode.entries) { mode -> viewModel.updateSettings { it.copy(theme = mode) } }
            OptionField("Currency", state.settings.currencyCode, listOf("GBP", "USD", "EUR")) { code -> viewModel.updateSettings { it.copy(currencyCode = code) } }
        }
        item {
            SectionTitle("Security")
            Text("Records are stored in an encrypted database on this device. The app does not ask for bank passwords, card PINs, or one-time codes, and it does not connect to a bank.")
            OptionField("App lock", if (state.settings.biometricEnabled) "On" else "Off", listOf("Off", "On")) { choice ->
                viewModel.updateSettings { it.copy(biometricEnabled = choice == "On") }
            }
            OptionField("Reminder lead time", "${state.settings.reminderDays} days", listOf("1 days", "2 days", "3 days", "7 days")) { choice ->
                viewModel.updateSettings { it.copy(reminderDays = choice.substringBefore(' ').toInt()) }
            }
        }
        item {
            SectionTitle("Cash on hand")
            Text("Enter money that is actually available and not already recorded as savings. Leave this blank if you do not want the assistant to assume a balance.")
            MoneyField("Unallocated cash", cash, { cash = it })
            TextButton(onClick = {
                viewModel.updateSettings { it.copy(unallocatedCashMinor = Money.parse(cash)) }
            }) { Text("Save cash on hand") }
            TextButton(onClick = {
                cash = ""
                viewModel.updateSettings { it.copy(unallocatedCashMinor = null) }
            }) { Text("Clear cash on hand") }
        }
        item {
            SectionTitle("Optional AI rewrite")
            Text("Answers are calculated in the app. If you add an HTTPS endpoint and key, a model can rewrite the wording. It is told not to change the figures. The key stays in encrypted storage on this device.")
            OutlinedTextField(aiUrl, { aiUrl = it }, label = { Text("HTTPS base URL") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(aiKey, { aiKey = it }, label = { Text("API key") }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = {
                viewModel.updateSettings { it.copy(aiBaseUrl = aiUrl.trim(), aiEnabled = aiUrl.isNotBlank()) }
                if (aiKey.isNotBlank()) viewModel.setAiKey(aiKey)
            }) { Text("Save AI settings") }
        }
        item {
            SectionTitle("Sample and data")
            TextButton(onClick = viewModel::loadSample) { Text("Load sample data") }
            TextButton(onClick = viewModel::removeSample) { Text("Remove sample data") }
            TextButton(onClick = { confirmDelete = true }) { Text("Delete all financial records") }
            if (confirmDelete) {
                Text("This deletes income, expenses, debts, bills, budgets, and savings from this device. It cannot be undone.")
                Button(onClick = { confirmDelete = false; viewModel.deleteEverything() }) { Text("Delete everything") }
                TextButton(onClick = { confirmDelete = false }) { Text("Keep my records") }
            }
        }
    }
}

@Composable
fun AssistantScreen(state: AppUiState, viewModel: AppViewModel, onBack: () -> Unit) {
    val currency = state.settings.currencyCode
    val locale = Locale.getDefault()
    val assistant = remember(currency, locale) { FinancialAssistant { minor -> minor.money(currency, locale) } }
    val context = AssistantContext(
        today = LocalDate.now(),
        currencyCode = currency,
        locale = locale,
        snapshot = state.snapshot,
        unallocatedCashMinor = state.settings.unallocatedCashMinor,
        monthlyDebtBudgetMinor = state.settings.monthlyDebtBudgetMinor,
        includesSample = state.snapshot.hasSampleData()
    )
    var question by remember { mutableStateOf("") }
    var answer by remember(state.snapshot, state.settings) { mutableStateOf(assistant.answer("How am I doing this month?", context)) }
    var rewrite by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val suggestions = listOf(
        "How much money did I earn this month?",
        "How much did I spend this year?",
        "How much debt do I still owe?",
        "How much did I repay this month?",
        "How much money can I afford to put toward debt?",
        "How much money should I keep for essential expenses?",
        "Which expenses can I reduce?",
        "How can I become debt-free sooner?",
        "What will happen if I repay an extra £100 every month?",
        "Can I afford a £50 purchase?",
        "How does my financial situation compare with last year?"
    )
    FormPage("Assistant", onBack, onBack) {
        Text("Figures come from your records. The assistant does not invent balances, and it does not treat leftover cash flow as money you have saved.")
        suggestions.forEach { prompt ->
            TextButton(onClick = {
                question = prompt
                answer = assistant.answer(prompt, context)
                rewrite = null
            }) { Text(prompt) }
        }
        OutlinedTextField(question, { question = it }, label = { Text("Ask") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            answer = assistant.answer(question, context)
            rewrite = null
        }) { Text("Answer from my records") }
        Card(Modifier.fillMaxWidth()) {
            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(answer.title, style = MaterialTheme.typography.titleMedium)
                Text(answer.summary)
                answer.figures.forEach { KeyValue(it.label, it.amountMinor.money(currency)) }
                answer.action?.let { Text("You could: $it") }
                answer.effect?.let { Text(it) }
                answer.assumptions.forEach { Text("Assumption: $it") }
            }
        }
        if (state.settings.aiEnabled && state.settings.aiBaseUrl.startsWith("https://")) {
            TextButton(onClick = {
                scope.launch {
                    val text = withContext(Dispatchers.IO) {
                        AiNarrator.rewrite(answer, state.settings.aiBaseUrl, viewModel.aiKey())
                    }
                    rewrite = text ?: "The rewrite did not return. The calculated answer above is unchanged."
                }
            }) { Text("Rewrite the wording with AI") }
            rewrite?.let { Text(it) }
        }
        SectionTitle("Observations")
        assistant.insights(context).forEach { insight ->
            Text(insight.title, style = MaterialTheme.typography.titleMedium)
            Text(insight.summary)
        }
    }
}

@Composable
fun CategoriesScreen(state: AppUiState, viewModel: AppViewModel, onBack: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(CategoryKind.EXPENSE) }
    var savings by remember { mutableStateOf(false) }
    FormPage("Categories", onBack, onBack) {
        OutlinedTextField(name, { name = it }, label = { Text("New category") }, modifier = Modifier.fillMaxWidth())
        OptionField("Kind", kind, CategoryKind.entries) { kind = it }
        if (kind == CategoryKind.EXPENSE) {
            OptionField("Savings transfer", if (savings) "Yes" else "No", listOf("No", "Yes")) { savings = it == "Yes" }
            Text("A savings transfer is excluded from living expenses. Record the contribution in Savings as well.")
        }
        TextButton(onClick = { viewModel.saveCategory(name, kind, savings); name = "" }) { Text("Add category") }
        state.snapshot.categories.forEach { category ->
            Text("${category.name} · ${category.kind.name.lowercase()}" + if (category.system) " · built in" else "")
            if (!category.system) TextButton(onClick = { viewModel.deleteCategory(category.id) }) { Text("Delete") }
        }
    }
}

private fun majorText(minor: Long): String {
    val abs = kotlin.math.abs(minor)
    return "${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
}
