package com.myfinance.data

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.myfinance.core.FinanceSnapshot
import com.myfinance.core.Money
import com.myfinance.core.inRange
import com.myfinance.core.isLivingActual
import com.myfinance.core.monthFigures
import com.myfinance.core.position
import com.myfinance.core.savingsSummary
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun exportCsv(context: Context, snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): File {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, "myfinance-${start}-to-${end}.zip")
    ZipOutputStream(FileOutputStream(file)).use { zip ->
        zip.put("incomes.csv", incomesCsv(snapshot, start, end))
        zip.put("expenses.csv", expensesCsv(snapshot, start, end))
        zip.put("debts.csv", debtsCsv(snapshot))
        zip.put("repayments.csv", repaymentsCsv(snapshot, start, end))
        zip.put("bills.csv", billsCsv(snapshot, start, end))
        zip.put("savings.csv", savingsCsv(snapshot, start, end))
        zip.put("budgets.csv", budgetsCsv(snapshot))
    }
    return file
}

fun exportPdf(
    context: Context,
    snapshot: FinanceSnapshot,
    start: LocalDate,
    end: LocalDate,
    currency: String,
    locale: Locale
): File {
    val document = PdfDocument()
    val paint = Paint().apply { textSize = 11f; isAntiAlias = true }
    val title = Paint().apply { textSize = 18f; isFakeBoldText = true }
    val lines = reportLines(snapshot, start, end, currency, locale)
    var pageNumber = 1
    var page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
    var y = 48f
    page.canvas.drawText("MyFinance report", 40f, y, title)
    y += 28f
    lines.forEach { line ->
        if (y > 800f) {
            document.finishPage(page)
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
            y = 48f
        }
        page.canvas.drawText(line.take(110), 40f, y, paint)
        y += 16f
    }
    document.finishPage(page)
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, "myfinance-report-${start}-to-${end}.pdf")
    FileOutputStream(file).use { document.writeTo(it) }
    document.close()
    return file
}

private fun reportLines(
    snapshot: FinanceSnapshot,
    start: LocalDate,
    end: LocalDate,
    currency: String,
    locale: Locale
): List<String> {
    fun money(value: Long) = Money.format(value, currency, locale)
    val lines = mutableListOf<String>()
    lines += "Period ${start.format(DateTimeFormatter.ISO_DATE)} to ${end.format(DateTimeFormatter.ISO_DATE)}"
    if (snapshot.hasSampleData()) lines += "This report includes sample data."
    lines += "Cash flow is income received minus living expenses paid minus debt repayments."
    lines += ""
    var income = 0L
    var living = 0L
    var debtPaid = 0L
    var cursor = YearMonth.from(start)
    val last = YearMonth.from(end)
    while (!cursor.isAfter(last)) {
        val month = monthFigures(snapshot, cursor, end)
        lines += "${cursor.month.name.lowercase().replaceFirstChar { it.titlecase(locale) }} ${cursor.year}: income ${money(month.incomeReceivedMinor)}, living ${money(month.livingExpensesPaidMinor)}, debt ${money(month.debtRepaymentsPaidMinor)}, cash flow ${money(month.cashFlowMinor)}"
        if (!cursor.isBefore(YearMonth.from(start)) && !cursor.isAfter(last)) {
            income += month.incomeReceivedMinor
            living += month.livingExpensesPaidMinor
            debtPaid += month.debtRepaymentsPaidMinor
        }
        cursor = cursor.plusMonths(1)
    }
    lines += ""
    lines += "Income received: ${money(income)}"
    lines += "Living expenses: ${money(living)}"
    lines += "Debt repayments: ${money(debtPaid)}"
    lines += "Cash flow: ${money(income - living - debtPaid)}"
    lines += ""
    lines += "Outstanding debt"
    snapshot.debts.forEach { debt ->
        val place = position(debt, snapshot.ledger)
        lines += "${debt.name} (${debt.creditor}): outstanding ${money(place.outstandingMinor)}, interest paid ${money(place.interestPaidMinor)}"
        if (place.error != null) lines += "  ${place.error}"
    }
    val savings = savingsSummary(snapshot)
    lines += ""
    lines += "Recorded savings: ${money(savings.totalMinor)}"
    savings.emergencyTargetMinor?.let { lines += "Emergency target: ${money(it)}. Gap: ${money(savings.emergencyGapMinor ?: 0)}" }
    lines += ""
    lines += "Savings are not treated as spending, and expected income is not treated as received."
    lines += "Amounts use your recorded data. Forecast interest is not included in these actual totals."
    return lines
}

private fun ZipOutputStream.put(name: String, body: String) {
    putNextEntry(ZipEntry(name))
    write(body.toByteArray(Charsets.UTF_8))
    closeEntry()
}

private fun major(minor: Long) = BigDecimal.valueOf(minor, 2).toPlainString()

private fun csv(rows: List<List<String>>): String = rows.joinToString("\n") { row ->
    row.joinToString(",") { cell -> "\"" + cell.replace("\"", "\"\"") + "\"" }
}

private fun incomesCsv(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): String {
    val rows = mutableListOf(listOf("date", "source", "category", "amount", "status", "frequency", "sample", "notes"))
    snapshot.incomes.filter { inRange(it.date, start, end) }.forEach {
        rows += listOf(it.date.toString(), it.source, it.categoryName, major(it.amountMinor), it.status.name, it.frequency.name, it.isSample.toString(), it.notes)
    }
    return csv(rows)
}

private fun expensesCsv(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): String {
    val rows = mutableListOf(listOf("date", "description", "category", "amount", "paid", "status", "living_expense", "sample", "notes"))
    snapshot.expenses.filter { inRange(it.date, start, end) }.forEach {
        rows += listOf(
            it.date.toString(), it.description, it.categoryName, major(it.amountMinor), major(it.countedMinor),
            it.status.name, isLivingActual(it).toString(), it.isSample.toString(), it.notes
        )
    }
    return csv(rows)
}

private fun debtsCsv(snapshot: FinanceSnapshot): String {
    val rows = mutableListOf(listOf("name", "creditor", "type", "original", "opening", "outstanding", "rate_percent", "minimum", "priority", "due", "sample"))
    snapshot.debts.forEach { debt ->
        val place = position(debt, snapshot.ledger)
        rows += listOf(
            debt.name, debt.creditor, debt.type.name, major(debt.originalMinor), major(debt.openingMinor),
            major(place.outstandingMinor), BigDecimal.valueOf(debt.annualRateBps.toLong(), 2).toPlainString(),
            major(debt.minimumMinor), debt.priority.name, debt.dueDate?.toString().orEmpty(), debt.isSample.toString()
        )
    }
    return csv(rows)
}

private fun repaymentsCsv(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): String {
    val rows = mutableListOf(listOf("date", "debt_id", "cash", "principal", "interest", "excess", "balance_after", "sample", "notes"))
    snapshot.ledger.filter { inRange(it.date, start, end) }.forEach {
        rows += listOf(it.date.toString(), it.debtId.toString(), major(it.cashMinor), major(it.principalMinor), major(it.interestMinor), major(it.excessMinor), major(it.balanceAfterMinor), it.isSample.toString(), it.notes)
    }
    return csv(rows)
}

private fun billsCsv(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): String {
    val rows = mutableListOf(listOf("due", "title", "amount", "paid", "status", "debt_id", "category", "sample"))
    snapshot.bills.filter { inRange(it.dueDate, start, end) }.forEach {
        rows += listOf(it.dueDate.toString(), it.title, major(it.amountMinor), major(it.paidAmountMinor), it.status.name, it.debtId?.toString().orEmpty(), it.categoryName.orEmpty(), it.isSample.toString())
    }
    return csv(rows)
}

private fun savingsCsv(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): String {
    val rows = mutableListOf(listOf("date", "goal_id", "amount", "sample", "notes"))
    snapshot.savings.filter { inRange(it.date, start, end) }.forEach {
        rows += listOf(it.date.toString(), it.goalId?.toString().orEmpty(), major(it.amountMinor), it.isSample.toString(), it.notes)
    }
    return csv(rows)
}

private fun budgetsCsv(snapshot: FinanceSnapshot): String {
    val rows = mutableListOf(listOf("year", "month", "category", "debt_budget", "limit"))
    snapshot.budgets.forEach {
        rows += listOf(it.year.toString(), it.month.toString(), it.categoryName.orEmpty(), it.isDebtBudget.toString(), major(it.limitMinor))
    }
    return csv(rows)
}
