package com.myfinance.desktop

import com.myfinance.core.FinanceSnapshot
import com.myfinance.core.inRange
import com.myfinance.core.isLivingActual
import com.myfinance.core.position
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun exportDirectory(): File {
    val documents = File(System.getProperty("user.home"), "Documents")
    val root = if (documents.isDirectory) documents else File(System.getProperty("user.home"))
    return File(root, "MyFinance").apply { mkdirs() }
}

fun writeCsvZip(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): File {
    val file = File(exportDirectory(), "myfinance-$start-to-$end.zip")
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
        rows += listOf(
            it.date.toString(), it.debtId.toString(), major(it.cashMinor), major(it.principalMinor), major(it.interestMinor),
            major(it.excessMinor), major(it.balanceAfterMinor), it.isSample.toString(), it.notes
        )
    }
    return csv(rows)
}

private fun billsCsv(snapshot: FinanceSnapshot, start: LocalDate, end: LocalDate): String {
    val rows = mutableListOf(listOf("due", "title", "amount", "paid", "status", "debt_id", "category", "sample"))
    snapshot.bills.filter { inRange(it.dueDate, start, end) }.forEach {
        rows += listOf(
            it.dueDate.toString(), it.title, major(it.amountMinor), major(it.paidAmountMinor), it.status.name,
            it.debtId?.toString().orEmpty(), it.categoryName.orEmpty(), it.isSample.toString()
        )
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
