package com.myfinance.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.myfinance.core.compareYears
import com.myfinance.core.monthFigures
import com.myfinance.core.yearSummary
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ReportsScreen(state: AppUiState, viewModel: AppViewModel) {
    val today = LocalDate.now()
    val summary = yearSummary(state.snapshot, state.year, today)
    val comparison = compareYears(state.snapshot, state.year, state.year - 1, today)
    val currency = state.settings.currencyCode
    var start by remember(state.year) { mutableStateOf(LocalDate.of(state.year, 1, 1)) }
    var end by remember(state.year) { mutableStateOf(LocalDate.of(state.year, 12, 31)) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = { viewModel.shiftYear(-1) }) { Text("Previous year") }
            Text(state.year.toString(), style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = { viewModel.shiftYear(1) }) { Text("Next year") }
        }
        if (summary.incomplete) {
            item { Text("This year is incomplete. Figures marked as received or paid are actual. Expected income and unpaid bills are projections and are not included in cash flow.") }
        }
        item { SummaryCard("Income received", summary.incomeReceivedMinor.money(currency), "Still expected: ${summary.incomeExpectedUnreceivedMinor.money(currency)}", Modifier.fillMaxWidth()) }
        item { SummaryCard("Living expenses", summary.livingExpensesPaidMinor.money(currency), "Projected unpaid: ${summary.livingProjectedRemainingMinor.money(currency)}", Modifier.fillMaxWidth()) }
        item { SummaryCard("Debt repayments", summary.debtRepaymentsPaidMinor.money(currency), "Interest ${summary.interestPaidMinor.money(currency)}. Principal ${summary.principalPaidMinor.money(currency)}.", Modifier.fillMaxWidth()) }
        item { SummaryCard("Net cash flow", summary.cashFlowMinor.money(currency), "Income received − living expenses − debt repayments.", Modifier.fillMaxWidth()) }
        item { KeyValue("Savings contributions", summary.savingsContributionsMinor.money(currency)) }
        item { KeyValue("Savings withdrawals", summary.savingsWithdrawalsMinor.money(currency)) }
        item {
            val startText = if (summary.debtAtStart.complete) summary.debtAtStart.knownMinor.money(currency) else "Not fully known"
            val endLabel = if (summary.incomplete) "Outstanding through today" else "Outstanding at year end"
            val endText = if (summary.debtAtEnd.complete) summary.debtAtEnd.knownMinor.money(currency) else "Not fully known"
            KeyValue("Debt at 1 January", startText)
            KeyValue(endLabel, endText)
            (summary.debtAtStart.unknownNames + summary.debtAtEnd.unknownNames).distinct().forEach {
                Text("$it existed before it was tracked, so its balance at the year boundary is not invented.")
            }
        }
        item {
            SectionTitle("All 12 months")
            MonthBars(summary.months)
            summary.months.forEach { month ->
                val tag = if (month.actualOnly) "actual" else "includes later or current month"
                Text("${month.month.month.name.take(3)} $tag: in ${month.incomeReceivedMinor.money(currency)}, living ${month.livingExpensesPaidMinor.money(currency)}, debt ${month.debtRepaymentsPaidMinor.money(currency)}, flow ${month.cashFlowMinor.money(currency)}")
                if (month.incomeExpectedMinor > 0 || month.livingExpensesProjectedMinor > 0 || month.debtRepaymentsProjectedMinor > 0) {
                    Text("Projected: income ${month.incomeExpectedMinor.money(currency)}, bills ${month.livingExpensesProjectedMinor.money(currency)}, debt bills ${month.debtRepaymentsProjectedMinor.money(currency)}")
                }
            }
        }
        item {
            SectionTitle("Best and worst complete months")
            val best = summary.bestCashFlow
            val worst = summary.worstCashFlow
            if (best == null) Text("There is not a complete month to compare yet.")
            else Text("Best cash flow: ${best.month.month.name.lowercase()} ${best.cashFlowMinor.money(currency)}.")
            worst?.let { Text("Worst cash flow: ${it.month.month.name.lowercase()} ${it.cashFlowMinor.money(currency)}.") }
            Text("The current month is left out of best and worst because it is still in progress.")
        }
        item {
            SectionTitle("Compared with ${state.year - 1}")
            if (comparison.current.incomplete) Text("This year is still in progress, so the comparison uses money recorded so far.")
            KeyValue("Income change", comparison.incomeDeltaMinor.money(currency))
            KeyValue("Living expense change", comparison.expenseDeltaMinor.money(currency))
            KeyValue("Debt repayment change", comparison.debtPaymentDeltaMinor.money(currency))
            KeyValue("Cash flow change", comparison.cashFlowDeltaMinor.money(currency))
            comparison.categoryDeltas.take(6).forEach { KeyValue(it.name, it.amountMinor.money(currency)) }
        }
        item {
            SectionTitle("Export")
            DateField("From", start) { start = it }
            DateField("To", end) { end = it }
            Button(onClick = {
                scope.launch {
                    val file = viewModel.exportCsv(start, end)
                    shareExport(context, file, "application/zip")
                }
            }) { Text("Export CSV") }
            OutlinedButton(onClick = {
                scope.launch {
                    val file = viewModel.exportPdf(start, end)
                    shareExport(context, file, "application/pdf")
                }
            }) { Text("Export PDF") }
        }
        item {
            val left = monthFigures(state.snapshot, state.month.minusMonths(1), today)
            val right = monthFigures(state.snapshot, state.month, today)
            SectionTitle("This month and last month")
            KeyValue("Income change", (right.incomeReceivedMinor - left.incomeReceivedMinor).money(currency))
            KeyValue("Expense change", (right.livingExpensesPaidMinor - left.livingExpensesPaidMinor).money(currency))
        }
    }
}
