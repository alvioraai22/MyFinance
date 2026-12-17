package com.myfinance.desktop

import com.myfinance.core.BillRecord
import com.myfinance.core.BillStatus
import com.myfinance.core.BillingOutcome
import com.myfinance.core.BillingState
import com.myfinance.core.BookOp
import com.myfinance.core.BudgetRecord
import com.myfinance.core.CategoryKind
import com.myfinance.core.CategoryRecord
import com.myfinance.core.DebtRecord
import com.myfinance.core.DebtType
import com.myfinance.core.DefaultCategories
import com.myfinance.core.ExcessPolicy
import com.myfinance.core.ExpenseRecord
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.FinanceSnapshot
import com.myfinance.core.Frequency
import com.myfinance.core.IncomeRecord
import com.myfinance.core.IncomeStatus
import com.myfinance.core.LedgerKind
import com.myfinance.core.LedgerRecord
import com.myfinance.core.PaymentMethod
import com.myfinance.core.Priority
import com.myfinance.core.ReplayOutcome
import com.myfinance.core.SavingsGoalRecord
import com.myfinance.core.SavingsRecord
import com.myfinance.core.SeriesRecord
import com.myfinance.core.SplitMode
import com.myfinance.core.Validation
import com.myfinance.core.blankAdjustment
import com.myfinance.core.blankPayment
import com.myfinance.core.occurrenceDates
import com.myfinance.core.planBillChange
import com.myfinance.core.replayDebt
import com.myfinance.core.savingsSummary
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement
import java.sql.Types
import java.time.LocalDate

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class DesktopSettings(
    val currencyCode: String = "GBP",
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val sampleSeeded: Boolean = false,
    val unallocatedCashMinor: Long? = null,
    val monthlyDebtBudgetMinor: Long? = null,
    val planTieBreak: String = "DUE_DATE"
)

data class SavedId(val id: Long?, val error: String?)

sealed interface RepaymentResult {
    data object Saved : RepaymentResult
    data class Failed(val message: String) : RepaymentResult
    data class NeedsExcess(val eventId: Long, val payoffMinor: Long, val excessMinor: Long) : RepaymentResult
}

class DesktopStore private constructor(val file: File) : AutoCloseable {
    private val connection: Connection
    private var inTransaction = false

    init {
        Class.forName("org.sqlite.JDBC")
        file.parentFile?.mkdirs()
        connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath.replace('\\', '/')}")
        try {
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys = ON")
                statement.execute("PRAGMA busy_timeout = 5000")
            }
            migrate()
            ensureCategories()
        } catch (error: Exception) {
            connection.close()
            throw error
        }
    }

    @Synchronized
    fun snapshot(): FinanceSnapshot = readSnapshot()

    @Synchronized
    fun readSettings(): DesktopSettings = loadSettings()

    @Synchronized
    fun saveSettings(settings: DesktopSettings) = tx { writeSettings(settings) }

    @Synchronized
    fun isEmpty(): Boolean {
        val data = readSnapshot()
        return data.incomes.isEmpty() && data.expenses.isEmpty() && data.debts.isEmpty() &&
            data.bills.isEmpty() && data.savings.isEmpty()
    }

    @Synchronized
    fun saveCategory(name: String, kind: CategoryKind, savingsTransfer: Boolean): String? = tx {
        val error = Validation.categoryName(name)
        if (error != null) return@tx error
        val trimmed = name.trim()
        val existing = readSnapshot().categories.any { it.kind == kind && it.name.equals(trimmed, ignoreCase = true) }
        if (existing) return@tx "That category already exists."
        if (kind == CategoryKind.INCOME && savingsTransfer) return@tx "Income categories cannot be savings transfers."
        exec(
            """INSERT INTO categories(name, kind, system, debt_repayment, savings_transfer, archived)
               VALUES(?, ?, 0, 0, ?, 0)"""
        ) {
            it.setString(1, trimmed)
            it.setString(2, kind.name)
            it.bool(3, savingsTransfer)
        }
        null
    }

    @Synchronized
    fun saveIncome(
        id: Long,
        source: String,
        amountMinor: Long?,
        date: LocalDate,
        frequency: Frequency,
        categoryName: String,
        status: IncomeStatus,
        notes: String,
        projectUntil: LocalDate?,
        updateFuture: Boolean
    ): String? = tx {
        saveIncomeBody(id, source, amountMinor, date, frequency, categoryName, status, notes, projectUntil, updateFuture)
    }

    @Synchronized
    fun deleteIncome(id: Long, futureInSeries: Boolean) = tx {
        val income = readSnapshot().incomes.firstOrNull { it.id == id } ?: return@tx
        exec("DELETE FROM incomes WHERE id = ?") { it.setLong(1, id) }
        val seriesId = income.seriesId
        if (futureInSeries && seriesId != null) {
            exec("DELETE FROM incomes WHERE series_id = ? AND epoch_day > ? AND status = 'EXPECTED'") {
                it.setLong(1, seriesId)
                it.setLong(2, income.date.toEpochDay())
            }
        }
    }

    @Synchronized
    fun saveExpense(
        id: Long,
        description: String,
        amountMinor: Long?,
        date: LocalDate,
        categoryName: String,
        paymentMethod: PaymentMethod,
        frequency: Frequency,
        status: ExpenseStatus,
        paidAmountMinor: Long?,
        notes: String,
        projectUntil: LocalDate?,
        updateFuture: Boolean
    ): String? = tx {
        saveExpenseBody(
            id, description, amountMinor, date, categoryName, paymentMethod, frequency, status,
            paidAmountMinor, notes, projectUntil, updateFuture
        )
    }

    @Synchronized
    fun stopFutureExpenses(id: Long) = tx {
        val expense = readSnapshot().expenses.firstOrNull { it.id == id } ?: return@tx
        val seriesId = expense.seriesId ?: return@tx
        exec("DELETE FROM expenses WHERE series_id = ? AND epoch_day > ? AND status = 'UNPAID'") {
            it.setLong(1, seriesId)
            it.setLong(2, expense.date.toEpochDay())
        }
        exec(
            """UPDATE series SET active = 0, end_epoch = ?, amount_minor = ?, title = ?, frequency = ?,
               category_name = ?, payment_method = ?, notes = ? WHERE id = ?"""
        ) {
            it.setLong(1, expense.date.toEpochDay())
            it.setLong(2, expense.amountMinor)
            it.setString(3, expense.description)
            it.setString(4, Frequency.ONE_TIME.name)
            it.setString(5, expense.categoryName)
            it.setString(6, expense.paymentMethod.name)
            it.setString(7, expense.notes)
            it.setLong(8, seriesId)
        }
    }

    @Synchronized
    fun deleteExpense(id: Long): String? = tx {
        val expense = readSnapshot().expenses.firstOrNull { it.id == id } ?: return@tx null
        if (expense.billId != null || expense.linkedRepaymentId != null) {
            return@tx "Change the linked bill instead of deleting this row."
        }
        exec("DELETE FROM expenses WHERE id = ?") { it.setLong(1, id) }
        null
    }

    @Synchronized
    fun extendMonthlyExpenses(today: LocalDate) = tx {
        val data = readSnapshot()
        val horizon = today.plusMonths(12)
        data.series
            .filter { it.kind == "EXPENSE" && it.active && !it.isSample && it.frequency == Frequency.MONTHLY }
            .forEach { series ->
                val categoryName = series.categoryName ?: return@forEach
                val category = data.categories.firstOrNull { it.kind == CategoryKind.EXPENSE && it.name == categoryName }
                    ?: return@forEach
                val method = series.paymentMethod ?: PaymentMethod.OTHER
                val taken = data.expenses.filter { it.seriesId == series.id }.map { it.date }.toSet()
                occurrenceDates(series.anchor, horizon, Frequency.MONTHLY)
                    .filter { it !in taken }
                    .forEach { day ->
                        insertExpense(
                            ExpenseRecord(
                                id = 0,
                                description = series.title,
                                amountMinor = series.amountMinor,
                                paidAmountMinor = 0,
                                categoryName = categoryName,
                                excludesFromLiving = category.savingsTransfer,
                                date = day,
                                paymentMethod = method,
                                frequency = Frequency.MONTHLY,
                                status = ExpenseStatus.UNPAID,
                                notes = series.notes,
                                seriesId = series.id,
                                billId = null,
                                linkedRepaymentId = null,
                                isSample = false
                            )
                        )
                    }
                val seriesEnd = series.end
                if (seriesEnd == null || seriesEnd.isBefore(horizon)) {
                    updateSeriesPlan(
                        series.id, true, horizon, series.amountMinor, series.title, Frequency.MONTHLY,
                        categoryName, method, series.notes
                    )
                }
            }
    }

    @Synchronized
    fun saveDebt(record: DebtRecord): SavedId = tx { writeDebt(record) }

    @Synchronized
    fun deleteDebt(id: Long) = tx {
        val bills = readSnapshot().bills.filter { it.debtId == id }
        bills.forEach { bill ->
            bill.linkedExpenseId?.let { expenseId -> exec("DELETE FROM expenses WHERE id = ?") { it.setLong(1, expenseId) } }
            exec("DELETE FROM bills WHERE id = ?") { it.setLong(1, bill.id) }
        }
        exec("DELETE FROM ledger WHERE debt_id = ?") { it.setLong(1, id) }
        exec("DELETE FROM debts WHERE id = ?") { it.setLong(1, id) }
    }

    @Synchronized
    fun saveRepayment(
        id: Long,
        debtId: Long,
        date: LocalDate,
        cashMinor: Long?,
        explicitPrincipal: Long?,
        explicitInterest: Long?,
        notes: String,
        policies: Map<Long, ExcessPolicy>
    ): RepaymentResult = tx {
        saveRepaymentBody(id, debtId, date, cashMinor, explicitPrincipal, explicitInterest, notes, policies)
    }

    @Synchronized
    fun deleteRepayment(id: Long): String? = tx {
        val data = readSnapshot()
        val event = data.ledger.firstOrNull { it.id == id } ?: return@tx null
        val debt = data.debts.firstOrNull { it.id == event.debtId } ?: return@tx "Debt not found."
        val remaining = data.ledger.filter { it.debtId == debt.id && it.id != id }
        when (val replay = replayDebt(debt, remaining)) {
            is ReplayOutcome.Invalid -> replay.message
            is ReplayOutcome.NeedsExcessDecision -> "Another repayment needs a decision before this one can be deleted."
            is ReplayOutcome.Ok -> {
                replaceLedger(debt.id, replay.rows)
                val bill = data.bills.firstOrNull { it.linkedRepaymentId == id }
                if (bill != null) {
                    updateBill(bill.copy(status = BillStatus.UPCOMING, paidAmountMinor = 0, linkedRepaymentId = null))
                }
                null
            }
        }
    }

    @Synchronized
    fun correctBalance(debtId: Long, date: LocalDate, newBalanceMinor: Long?, notes: String): String? = tx {
        if (newBalanceMinor == null || newBalanceMinor < 0) return@tx "Enter a balance of zero or more."
        val data = readSnapshot()
        val debt = data.debts.firstOrNull { it.id == debtId } ?: return@tx "Debt not found."
        if (date.isBefore(debt.trackedFrom)) return@tx "The correction cannot be before tracking started."
        val eventId = (data.ledger.maxOfOrNull { it.id } ?: 0L) + 1L
        val event = blankAdjustment(eventId, debtId, date, newBalanceMinor, notes.trim())
        when (val replay = replayDebt(debt, data.ledger.filter { it.debtId == debtId } + event)) {
            is ReplayOutcome.Ok -> {
                replaceLedger(debtId, replay.rows)
                null
            }
            is ReplayOutcome.Invalid -> replay.message
            is ReplayOutcome.NeedsExcessDecision -> "A repayment needs a decision before the balance can be corrected."
        }
    }

    @Synchronized
    fun saveBill(
        id: Long,
        title: String,
        amountMinor: Long?,
        dueDate: LocalDate,
        frequency: Frequency,
        debtId: Long?,
        categoryName: String?,
        paymentMethod: PaymentMethod,
        reminderDays: Int,
        notes: String,
        projectUntil: LocalDate?
    ): String? = tx {
        saveBillBody(id, title, amountMinor, dueDate, frequency, debtId, categoryName, paymentMethod, reminderDays, notes, projectUntil)
    }

    @Synchronized
    fun updateBillStatus(
        billId: Long,
        status: BillStatus,
        paidAmountMinor: Long?,
        payDate: LocalDate,
        newDueDate: LocalDate?,
        policies: Map<Long, ExcessPolicy>
    ): RepaymentResult = tx {
        val data = readSnapshot()
        val bill = data.bills.firstOrNull { it.id == billId } ?: return@tx RepaymentResult.Failed("Bill not found.")
        val debt = bill.debtId?.let { id -> data.debts.firstOrNull { it.id == id } }
        applyBilling(
            planBillChange(
                BillingState(bill, data.expenses, debt, data.ledger),
                status,
                paidAmountMinor,
                payDate,
                newDueDate,
                policies
            )
        )
    }

    @Synchronized
    fun deleteBill(id: Long): String? = tx {
        val bill = readSnapshot().bills.firstOrNull { it.id == id } ?: return@tx null
        if (bill.linkedExpenseId != null || bill.linkedRepaymentId != null) {
            return@tx "Cancel the bill first so the linked payment is removed."
        }
        exec("DELETE FROM bills WHERE id = ?") { it.setLong(1, id) }
        null
    }

    @Synchronized
    fun saveBudget(year: Int, month: Int, limitMinor: Long?, categoryName: String?, debt: Boolean): String? = tx {
        val error = Validation.budgetLimit(limitMinor)
        if (error != null) return@tx error
        val name = if (debt) null else categoryName
        if (!debt && name.isNullOrBlank()) return@tx "Choose a category."
        val existing = readSnapshot().budgets.firstOrNull {
            it.year == year && it.month == month && it.isDebtBudget == debt && it.categoryName == name
        }
        val record = BudgetRecord(
            id = existing?.id ?: 0,
            year = year,
            month = month,
            limitMinor = limitMinor ?: 0,
            categoryName = name,
            isDebtBudget = debt,
            isSample = existing?.isSample ?: false
        )
        if (existing == null) insertBudget(record) else updateBudget(record)
        null
    }

    @Synchronized
    fun saveGoal(id: Long, name: String, targetMinor: Long?, emergency: Boolean): SavedId = tx {
        if (name.isBlank()) return@tx SavedId(null, "Enter a name.")
        if (targetMinor == null || targetMinor < 0) return@tx SavedId(null, "Enter a target of zero or more.")
        if (emergency) exec("UPDATE goals SET emergency = 0")
        val existing = readSnapshot().goals.firstOrNull { it.id == id }
        val record = SavingsGoalRecord(id, name.trim(), targetMinor, emergency, existing?.isSample ?: false)
        val saved = if (id == 0L) insertGoal(record.copy(id = 0)) else {
            updateGoal(record)
            id
        }
        SavedId(saved, null)
    }

    @Synchronized
    fun deleteGoal(id: Long): String? = tx {
        if (readSnapshot().savings.any { it.goalId == id }) return@tx "This goal has transactions. Delete those first."
        exec("DELETE FROM goals WHERE id = ?") { it.setLong(1, id) }
        null
    }

    @Synchronized
    fun saveSavings(goalId: Long?, amountMinor: Long?, withdrawal: Boolean, date: LocalDate, notes: String): String? = tx {
        val summary = savingsSummary(readSnapshot())
        val available = summary.byGoal.firstOrNull { it.goalId == goalId }?.balanceMinor ?: 0
        val error = Validation.savingsAmount(amountMinor, withdrawal, available)
        if (error != null) return@tx error
        val signed = if (withdrawal) -(amountMinor ?: 0) else (amountMinor ?: 0)
        insertSavings(SavingsRecord(0, goalId, signed, date, notes.trim(), false))
        null
    }

    @Synchronized
    fun deleteSavings(id: Long) = tx {
        exec("DELETE FROM savings WHERE id = ?") { it.setLong(1, id) }
    }

    @Synchronized
    fun removeSample() = tx { removeSampleBody() }

    @Synchronized
    fun deleteAllFinancialData() = tx {
        listOf("ledger", "bills", "incomes", "expenses", "debts", "savings", "goals", "series", "budgets").forEach { table ->
            exec("DELETE FROM $table")
        }
    }

    @Synchronized
    fun loadSample(today: LocalDate = LocalDate.now()) = tx {
        removeSampleBody()
        val before = readSnapshot()
        insertSample(today)
        markSampleAfter(before)
        writeSettings(loadSettings().copy(sampleSeeded = true))
    }

    override fun close() {
        connection.close()
    }

    private fun insertSample(today: LocalDate) {
        val note = "Sample data. Remove it from Settings when you add your own records."
        val start = today.withDayOfMonth(1)
        val previous = start.minusMonths(1)
        val lastYear = today.minusYears(1)
        check(saveIncomeBody(0, "Sample salary", 200_000, start, Frequency.MONTHLY, "Monthly salary", IncomeStatus.RECEIVED, note, start.plusMonths(3), false))
        check(saveIncomeBody(0, "Sample salary", 200_000, previous, Frequency.ONE_TIME, "Monthly salary", IncomeStatus.RECEIVED, note, null, false))
        check(saveIncomeBody(0, "Sample salary", 180_000, lastYear, Frequency.ONE_TIME, "Monthly salary", IncomeStatus.RECEIVED, note, null, false))
        check(saveIncomeBody(0, "Sample freelance", 35_000, start.plusDays(9).coerceAtMost(today), Frequency.ONE_TIME, "Freelance income", IncomeStatus.RECEIVED, note, null, false))
        val monthEnd = start.plusMonths(1).minusDays(1)
        if (!monthEnd.isBefore(today)) {
            check(saveIncomeBody(0, "Sample part-time", 15_000, monthEnd, Frequency.ONE_TIME, "Part-time job", IncomeStatus.EXPECTED, note, null, false))
        }
        check(saveExpenseBody(0, "Sample rent", 70_000, start, "Rent and housing", PaymentMethod.BANK_TRANSFER, Frequency.MONTHLY, ExpenseStatus.PAID, null, note, start.plusMonths(2), false))
        check(saveExpenseBody(0, "Sample groceries", 18_000, start.plusDays(3).coerceAtMost(today), "Groceries", PaymentMethod.DEBIT_CARD, Frequency.ONE_TIME, ExpenseStatus.PAID, null, note, null, false))
        check(saveExpenseBody(0, "Sample transport", 6_000, start.plusDays(4).coerceAtMost(today), "Transportation", PaymentMethod.DEBIT_CARD, Frequency.ONE_TIME, ExpenseStatus.PAID, null, note, null, false))
        check(saveExpenseBody(0, "Sample entertainment", 4_500, start.plusDays(6).coerceAtMost(today), "Entertainment", PaymentMethod.DEBIT_CARD, Frequency.ONE_TIME, ExpenseStatus.PAID, null, note, null, false))
        check(saveExpenseBody(0, "Sample groceries", 16_000, previous.plusDays(2), "Groceries", PaymentMethod.DEBIT_CARD, Frequency.ONE_TIME, ExpenseStatus.PAID, null, note, null, false))
        check(saveExpenseBody(0, "Sample living costs", 80_000, lastYear, "Other expenses", PaymentMethod.DEBIT_CARD, Frequency.ONE_TIME, ExpenseStatus.PAID, null, note, null, false))
        val family = saveDebtBody(
            DebtRecord(
                id = 0, name = "Sample family loan", creditor = "Sample family", type = DebtType.FAMILY,
                originalMinor = 50_000, openingMinor = 40_000, startDate = today.minusMonths(6),
                trackedFrom = today.minusMonths(6), dueDate = today.plusMonths(4), agreedMinor = 5_000,
                frequency = Frequency.MONTHLY, annualRateBps = 0, minimumMinor = 5_000, priority = Priority.HIGH,
                notes = note, isSample = false
            )
        )
        val card = saveDebtBody(
            DebtRecord(
                id = 0, name = "Sample credit card", creditor = "Sample card", type = DebtType.CREDIT_CARD,
                originalMinor = 120_000, openingMinor = 90_000, startDate = today.minusDays(30),
                trackedFrom = today.minusDays(30), dueDate = today.plusMonths(8), agreedMinor = 4_000,
                frequency = Frequency.MONTHLY, annualRateBps = 1999, minimumMinor = 4_000, priority = Priority.MEDIUM,
                notes = note, isSample = false
            )
        )
        checkRepayment(saveRepaymentBody(0, family, start.plusDays(2).coerceAtMost(today), 5_000, null, null, note, emptyMap()))
        checkRepayment(saveRepaymentBody(0, card, today, 4_000, null, null, note, emptyMap()))
        check(saveBillBody(0, "Sample electricity", 8_000, today.plusDays(5), Frequency.MONTHLY, null, "Electricity and utilities", PaymentMethod.BANK_TRANSFER, 2, note, null))
        check(saveBillBody(0, "Sample subscription", 999, today.plusDays(12), Frequency.MONTHLY, null, "Subscriptions", PaymentMethod.DEBIT_CARD, 2, note, null))
        check(
            saveBillBody(
                0, "Sample card payment", 4_000,
                today.plusMonths(1).withDayOfMonth(today.dayOfMonth.coerceAtMost(28)),
                Frequency.MONTHLY, card, null, PaymentMethod.BANK_TRANSFER, 3, note, null
            )
        )
        val goal = checkId(saveGoalBody(0, "Sample emergency fund", 100_000, true))
        check(saveSavingsBody(goal, 10_000, false, start, note))
        check(saveBudgetBody(today.year, today.monthValue, 20_000, "Groceries", false))
        check(saveBudgetBody(today.year, today.monthValue, 4_000, "Entertainment", false))
        check(saveBudgetBody(today.year, today.monthValue, 70_000, "Rent and housing", false))
        check(saveBudgetBody(today.year, today.monthValue, 15_000, null, true))
    }

    private fun saveIncomeBody(
        id: Long,
        source: String,
        amountMinor: Long?,
        date: LocalDate,
        frequency: Frequency,
        categoryName: String,
        status: IncomeStatus,
        notes: String,
        projectUntil: LocalDate?,
        updateFuture: Boolean
    ): String? {
        val error = Validation.income(source, amountMinor, categoryName, notes)
        if (error != null) return error
        val amount = amountMinor ?: return "Enter an amount greater than zero."
        val existing = readSnapshot().incomes.firstOrNull { it.id == id }
        var seriesId = existing?.seriesId
        if (projectUntil != null && frequency != Frequency.ONE_TIME && seriesId == null) {
            seriesId = insertSeries(
                SeriesRecord(
                    id = 0, kind = "INCOME", title = source.trim(), amountMinor = amount, frequency = frequency,
                    anchor = date, end = projectUntil, categoryName = categoryName, debtId = null, paymentMethod = null,
                    active = true, notes = notes.trim(), isSample = false
                )
            )
        }
        val record = IncomeRecord(
            id = id, source = source.trim(), amountMinor = amount, date = date, frequency = frequency,
            categoryName = categoryName, status = status, notes = notes.trim(), seriesId = seriesId,
            isSample = existing?.isSample ?: false
        )
        if (id == 0L) insertIncome(record) else updateIncome(record)
        if (seriesId != null && projectUntil != null && frequency != Frequency.ONE_TIME) {
            val taken = readSnapshot().incomes.filter { it.seriesId == seriesId }.map { it.date }.toSet()
            occurrenceDates(date, projectUntil, frequency)
                .filter { it.isAfter(date) && it !in taken }
                .forEach { day ->
                    insertIncome(record.copy(id = 0, date = day, status = IncomeStatus.EXPECTED, isSample = false))
                }
        }
        if (updateFuture && seriesId != null) {
            exec(
                """UPDATE incomes SET amount_minor = ?, source = ?, category_name = ?
                   WHERE series_id = ? AND epoch_day > ? AND status = 'EXPECTED'"""
            ) {
                it.setLong(1, amount)
                it.setString(2, source.trim())
                it.setString(3, categoryName)
                it.setLong(4, seriesId)
                it.setLong(5, date.toEpochDay())
            }
        }
        return null
    }

    private fun saveExpenseBody(
        id: Long,
        description: String,
        amountMinor: Long?,
        date: LocalDate,
        categoryName: String,
        paymentMethod: PaymentMethod,
        frequency: Frequency,
        status: ExpenseStatus,
        paidAmountMinor: Long?,
        notes: String,
        projectUntil: LocalDate?,
        updateFuture: Boolean
    ): String? {
        val category = readSnapshot().categories.firstOrNull { it.kind == CategoryKind.EXPENSE && it.name == categoryName }
            ?: return "Choose a category."
        if (category.debtRepayment) {
            return "Record this in Debts. Debt repayments are kept out of living expenses so they are not counted twice."
        }
        val error = Validation.expense(description, amountMinor, categoryName, notes, status, paidAmountMinor)
        if (error != null) return error
        val amount = amountMinor ?: return "Enter an amount greater than zero."
        val existing = readSnapshot().expenses.firstOrNull { it.id == id }
        if (existing?.billId != null) return "This expense came from a bill. Update the bill so the records stay linked."
        if (existing?.linkedRepaymentId != null) return "This row is linked to a debt repayment."
        val horizon = if (frequency == Frequency.MONTHLY) projectUntil ?: date.plusMonths(24) else projectUntil
        var seriesId = existing?.seriesId
        if (horizon != null && frequency != Frequency.ONE_TIME && seriesId == null) {
            seriesId = insertSeries(
                SeriesRecord(
                    id = 0, kind = "EXPENSE", title = description.trim(), amountMinor = amount, frequency = frequency,
                    anchor = date, end = horizon, categoryName = categoryName, debtId = null, paymentMethod = paymentMethod,
                    active = true, notes = notes.trim(), isSample = false
                )
            )
        } else if (seriesId != null && frequency == Frequency.MONTHLY && horizon != null) {
            updateSeriesPlan(seriesId, true, horizon, amount, description.trim(), frequency, categoryName, paymentMethod, notes.trim())
        } else if (seriesId != null && frequency == Frequency.ONE_TIME) {
            exec("DELETE FROM expenses WHERE series_id = ? AND epoch_day > ? AND status = 'UNPAID'") {
                it.setLong(1, seriesId)
                it.setLong(2, date.toEpochDay())
            }
            updateSeriesPlan(seriesId, false, date, amount, description.trim(), Frequency.ONE_TIME, categoryName, paymentMethod, notes.trim())
        }
        val record = ExpenseRecord(
            id = id,
            description = description.trim(),
            amountMinor = amount,
            paidAmountMinor = if (status == ExpenseStatus.PARTIAL) paidAmountMinor ?: 0 else amount,
            categoryName = categoryName,
            excludesFromLiving = category.savingsTransfer,
            date = date,
            paymentMethod = paymentMethod,
            frequency = frequency,
            status = status,
            notes = notes.trim(),
            seriesId = seriesId,
            billId = null,
            linkedRepaymentId = null,
            isSample = existing?.isSample ?: false
        )
        if (id == 0L) insertExpense(record) else updateExpense(record)
        if (seriesId != null && horizon != null && frequency != Frequency.ONE_TIME) {
            val taken = query("SELECT epoch_day FROM expenses WHERE series_id = ?", { it.setLong(1, seriesId) }) { rs ->
                LocalDate.ofEpochDay(rs.getLong(1))
            }.toSet()
            occurrenceDates(date, horizon, frequency)
                .filter { it.isAfter(date) && it !in taken }
                .forEach { day ->
                    insertExpense(
                        record.copy(
                            id = 0, date = day, status = ExpenseStatus.UNPAID, paidAmountMinor = 0,
                            seriesId = seriesId, isSample = false
                        )
                    )
                }
        }
        if ((updateFuture || frequency == Frequency.MONTHLY) && seriesId != null && frequency != Frequency.ONE_TIME) {
            exec(
                """UPDATE expenses SET amount_minor = ?, description = ?, category_name = ?, excludes_from_living = ?
                   WHERE series_id = ? AND epoch_day > ? AND status = 'UNPAID'"""
            ) {
                it.setLong(1, amount)
                it.setString(2, description.trim())
                it.setString(3, categoryName)
                it.bool(4, category.savingsTransfer)
                it.setLong(5, seriesId)
                it.setLong(6, date.toEpochDay())
            }
        }
        return null
    }

    private fun saveDebtBody(record: DebtRecord): Long {
        val saved = writeDebt(record)
        if (saved.error != null || saved.id == null) error(saved.error ?: "The debt could not be saved.")
        return saved.id
    }

    private fun saveRepaymentBody(
        id: Long,
        debtId: Long,
        date: LocalDate,
        cashMinor: Long?,
        explicitPrincipal: Long?,
        explicitInterest: Long?,
        notes: String,
        policies: Map<Long, ExcessPolicy>
    ): RepaymentResult {
        val data = readSnapshot()
        val debt = data.debts.firstOrNull { it.id == debtId } ?: return RepaymentResult.Failed("Choose a debt.")
        val error = Validation.payment(cashMinor, explicitPrincipal, explicitInterest, notes)
        if (error != null) return RepaymentResult.Failed(error)
        val existing = data.ledger.firstOrNull { it.id == id }
        val explicit = explicitPrincipal != null && explicitInterest != null
        val eventId = if (id == 0L) (data.ledger.maxOfOrNull { it.id } ?: 0L) + 1L else id
        val event = blankPayment(
            id = eventId,
            debtId = debtId,
            date = date,
            cashMinor = cashMinor ?: 0,
            splitMode = if (explicit) SplitMode.EXPLICIT else SplitMode.AUTO,
            explicitPrincipal = explicitPrincipal,
            explicitInterest = explicitInterest,
            excessPolicy = policies[eventId] ?: existing?.excessPolicy,
            billId = existing?.billId,
            notes = notes.trim(),
            isSample = existing?.isSample ?: false
        )
        val merged = data.ledger.filter { it.debtId == debtId && it.id != eventId } + event
        return when (val replay = replayDebt(debt, merged, policies)) {
            is ReplayOutcome.NeedsExcessDecision ->
                RepaymentResult.NeedsExcess(replay.eventId, replay.payoffCashMinor, replay.excessMinor)
            is ReplayOutcome.Invalid -> RepaymentResult.Failed(replay.message)
            is ReplayOutcome.Ok -> {
                replaceLedger(debtId, replay.rows)
                syncBillFromLedger(replay.rows.firstOrNull { it.id == eventId })
                RepaymentResult.Saved
            }
        }
    }

    private fun saveBillBody(
        id: Long,
        title: String,
        amountMinor: Long?,
        dueDate: LocalDate,
        frequency: Frequency,
        debtId: Long?,
        categoryName: String?,
        paymentMethod: PaymentMethod,
        reminderDays: Int,
        notes: String,
        projectUntil: LocalDate?
    ): String? {
        if (title.isBlank()) return "Enter a name."
        if (amountMinor == null || amountMinor <= 0L) return "Enter an amount greater than zero."
        if (debtId == null && categoryName.isNullOrBlank()) return "Choose a category or a debt."
        val data = readSnapshot()
        val existing = data.bills.firstOrNull { it.id == id }
        if (existing != null && existing.status == BillStatus.PAID) {
            return "This bill is already paid. Postpone, cancel, or edit the linked payment instead."
        }
        val categoryIsDebt = debtId != null || data.categories.any { it.name == categoryName && it.debtRepayment }
        if (categoryIsDebt && debtId == null) return "Choose the debt this bill repays."
        var seriesId = existing?.seriesId
        if (projectUntil != null && frequency != Frequency.ONE_TIME && seriesId == null) {
            seriesId = insertSeries(
                SeriesRecord(
                    id = 0, kind = "BILL", title = title.trim(), amountMinor = amountMinor, frequency = frequency,
                    anchor = dueDate, end = projectUntil, categoryName = categoryName, debtId = debtId,
                    paymentMethod = paymentMethod, active = true, notes = notes.trim(), isSample = false
                )
            )
        }
        val record = BillRecord(
            id = id,
            title = title.trim(),
            amountMinor = amountMinor,
            paidAmountMinor = existing?.paidAmountMinor ?: 0,
            dueDate = dueDate,
            frequency = frequency,
            status = existing?.status ?: BillStatus.UPCOMING,
            debtId = debtId,
            categoryName = categoryName,
            categoryIsDebt = categoryIsDebt,
            paymentMethod = paymentMethod,
            seriesId = seriesId,
            reminderDays = reminderDays.coerceIn(0, 30),
            linkedExpenseId = existing?.linkedExpenseId,
            linkedRepaymentId = existing?.linkedRepaymentId,
            notes = notes.trim(),
            isSample = existing?.isSample ?: false
        )
        if (id == 0L) insertBill(record) else updateBill(record)
        if (seriesId != null && projectUntil != null && frequency != Frequency.ONE_TIME) {
            val taken = readSnapshot().bills.filter { it.seriesId == seriesId }.map { it.dueDate }.toSet()
            occurrenceDates(dueDate, projectUntil, frequency)
                .filter { it.isAfter(dueDate) && it !in taken }
                .forEach { day ->
                    insertBill(
                        record.copy(
                            id = 0,
                            dueDate = day,
                            status = BillStatus.UPCOMING,
                            paidAmountMinor = 0,
                            linkedExpenseId = null,
                            linkedRepaymentId = null,
                            isSample = false
                        )
                    )
                }
        }
        return null
    }

    private fun saveGoalBody(id: Long, name: String, targetMinor: Long?, emergency: Boolean): SavedId {
        if (name.isBlank()) return SavedId(null, "Enter a name.")
        if (targetMinor == null || targetMinor < 0) return SavedId(null, "Enter a target of zero or more.")
        if (emergency) exec("UPDATE goals SET emergency = 0")
        val existing = readSnapshot().goals.firstOrNull { it.id == id }
        val record = SavingsGoalRecord(id, name.trim(), targetMinor, emergency, existing?.isSample ?: false)
        val saved = if (id == 0L) insertGoal(record) else {
            updateGoal(record)
            id
        }
        return SavedId(saved, null)
    }

    private fun saveSavingsBody(goalId: Long?, amountMinor: Long?, withdrawal: Boolean, date: LocalDate, notes: String): String? {
        val summary = savingsSummary(readSnapshot())
        val available = summary.byGoal.firstOrNull { it.goalId == goalId }?.balanceMinor ?: 0
        val error = Validation.savingsAmount(amountMinor, withdrawal, available)
        if (error != null) return error
        insertSavings(SavingsRecord(0, goalId, if (withdrawal) -(amountMinor ?: 0) else (amountMinor ?: 0), date, notes.trim(), false))
        return null
    }

    private fun saveBudgetBody(year: Int, month: Int, limitMinor: Long?, categoryName: String?, debt: Boolean): String? {
        val error = Validation.budgetLimit(limitMinor)
        if (error != null) return error
        val name = if (debt) null else categoryName
        if (!debt && name.isNullOrBlank()) return "Choose a category."
        val existing = readSnapshot().budgets.firstOrNull {
            it.year == year && it.month == month && it.isDebtBudget == debt && it.categoryName == name
        }
        val record = BudgetRecord(existing?.id ?: 0, year, month, limitMinor ?: 0, name, debt, existing?.isSample ?: false)
        if (existing == null) insertBudget(record) else updateBudget(record)
        return null
    }

    private fun applyBilling(outcome: BillingOutcome): RepaymentResult = when (outcome) {
        is BillingOutcome.Rejected -> RepaymentResult.Failed(outcome.message)
        is BillingOutcome.NeedsExcess ->
            RepaymentResult.NeedsExcess(outcome.prompt.eventId, outcome.prompt.payoffCashMinor, outcome.prompt.excessMinor)
        is BillingOutcome.Ready -> {
            outcome.operations.forEach { op ->
                when (op) {
                    is BookOp.DeleteExpense -> exec("DELETE FROM expenses WHERE id = ?") { it.setLong(1, op.id) }
                    is BookOp.UpsertExpense -> upsertExpense(op.expense)
                    is BookOp.ReplaceDebtLedger -> replaceLedger(op.debtId, op.rows)
                    is BookOp.UpdateBill -> updateBill(op.bill)
                }
            }
            RepaymentResult.Saved
        }
    }

    private fun syncBillFromLedger(row: LedgerRecord?) {
        val billId = row?.billId ?: return
        val bill = readSnapshot().bills.firstOrNull { it.id == billId } ?: return
        updateBill(
            bill.copy(
                status = if (row.cashMinor >= bill.amountMinor) BillStatus.PAID else BillStatus.PARTIAL,
                paidAmountMinor = row.cashMinor.coerceAtMost(bill.amountMinor),
                linkedRepaymentId = row.id
            )
        )
    }

    private fun removeSampleBody() {
        val data = readSnapshot()
        data.debts.filter { it.isSample }.forEach { debt ->
            exec("DELETE FROM ledger WHERE debt_id = ?") { it.setLong(1, debt.id) }
        }
        exec("DELETE FROM ledger WHERE is_sample = 1")
        data.bills.filter { it.isSample }.forEach { bill ->
            bill.linkedExpenseId?.let { expenseId -> exec("DELETE FROM expenses WHERE id = ?") { it.setLong(1, expenseId) } }
        }
        listOf("bills", "incomes", "expenses", "debts", "savings", "goals", "series", "budgets").forEach { table ->
            exec("DELETE FROM $table WHERE is_sample = 1")
        }
    }

    private fun markSampleAfter(before: FinanceSnapshot) {
        fun mark(table: String, previousMax: Long) {
            exec("UPDATE $table SET is_sample = 1 WHERE id > ?") { it.setLong(1, previousMax) }
        }
        fun maxId(ids: List<Long>) = ids.maxOrNull() ?: 0L
        mark("incomes", maxId(before.incomes.map { it.id }))
        mark("expenses", maxId(before.expenses.map { it.id }))
        mark("debts", maxId(before.debts.map { it.id }))
        mark("ledger", maxId(before.ledger.map { it.id }))
        mark("bills", maxId(before.bills.map { it.id }))
        mark("goals", maxId(before.goals.map { it.id }))
        mark("savings", maxId(before.savings.map { it.id }))
        mark("series", maxId(before.series.map { it.id }))
        mark("budgets", maxId(before.budgets.map { it.id }))
    }

    private fun writeDebt(record: DebtRecord): SavedId {
        val error = Validation.debt(
            record.name, record.creditor, record.originalMinor, record.openingMinor, record.startDate,
            record.trackedFrom, record.dueDate, record.annualRateBps, record.minimumMinor, record.agreedMinor, record.notes
        )
        if (error != null) return SavedId(null, error)
        if (record.id != 0L) {
            val events = readSnapshot().ledger.filter { it.debtId == record.id }
            return when (val replay = replayDebt(record, events)) {
                is ReplayOutcome.Invalid -> SavedId(null, replay.message)
                is ReplayOutcome.NeedsExcessDecision ->
                    SavedId(null, "A later repayment is larger than the new balance. Adjust that repayment first.")
                is ReplayOutcome.Ok -> {
                    updateDebt(record)
                    replaceLedger(record.id, replay.rows)
                    SavedId(record.id, null)
                }
            }
        }
        return SavedId(insertDebt(record.copy(id = 0)), null)
    }

    private fun replaceLedger(debtId: Long, rows: List<LedgerRecord>) {
        exec("DELETE FROM ledger WHERE debt_id = ?") { it.setLong(1, debtId) }
        rows.forEach { insertLedger(it) }
    }

    private fun updateSeriesPlan(
        seriesId: Long,
        active: Boolean,
        end: LocalDate,
        amount: Long,
        title: String,
        frequency: Frequency,
        categoryName: String,
        paymentMethod: PaymentMethod,
        notes: String
    ) {
        exec(
            """UPDATE series SET active = ?, end_epoch = ?, amount_minor = ?, title = ?, frequency = ?,
               category_name = ?, payment_method = ?, notes = ? WHERE id = ?"""
        ) {
            it.bool(1, active)
            it.setLong(2, end.toEpochDay())
            it.setLong(3, amount)
            it.setString(4, title)
            it.setString(5, frequency.name)
            it.setString(6, categoryName)
            it.setString(7, paymentMethod.name)
            it.setString(8, notes)
            it.setLong(9, seriesId)
        }
    }

    private fun migrate() {
        connection.createStatement().use { statement ->
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS settings (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS categories (
                    id INTEGER PRIMARY KEY,
                    name TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    system INTEGER NOT NULL,
                    debt_repayment INTEGER NOT NULL,
                    savings_transfer INTEGER NOT NULL,
                    archived INTEGER NOT NULL,
                    UNIQUE(kind, name)
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS incomes (
                    id INTEGER PRIMARY KEY,
                    source TEXT NOT NULL,
                    amount_minor INTEGER NOT NULL,
                    epoch_day INTEGER NOT NULL,
                    frequency TEXT NOT NULL,
                    category_name TEXT NOT NULL,
                    status TEXT NOT NULL,
                    notes TEXT NOT NULL,
                    series_id INTEGER,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS expenses (
                    id INTEGER PRIMARY KEY,
                    description TEXT NOT NULL,
                    amount_minor INTEGER NOT NULL,
                    paid_amount_minor INTEGER NOT NULL,
                    category_name TEXT NOT NULL,
                    excludes_from_living INTEGER NOT NULL,
                    epoch_day INTEGER NOT NULL,
                    payment_method TEXT NOT NULL,
                    frequency TEXT NOT NULL,
                    status TEXT NOT NULL,
                    notes TEXT NOT NULL,
                    series_id INTEGER,
                    bill_id INTEGER,
                    linked_repayment_id INTEGER,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS debts (
                    id INTEGER PRIMARY KEY,
                    name TEXT NOT NULL,
                    creditor TEXT NOT NULL,
                    type TEXT NOT NULL,
                    original_minor INTEGER NOT NULL,
                    opening_minor INTEGER NOT NULL,
                    start_epoch INTEGER NOT NULL,
                    tracked_epoch INTEGER NOT NULL,
                    due_epoch INTEGER,
                    agreed_minor INTEGER NOT NULL,
                    frequency TEXT NOT NULL,
                    annual_rate_bps INTEGER NOT NULL,
                    minimum_minor INTEGER NOT NULL,
                    priority TEXT NOT NULL,
                    notes TEXT NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS ledger (
                    id INTEGER PRIMARY KEY,
                    debt_id INTEGER NOT NULL,
                    epoch_day INTEGER NOT NULL,
                    kind TEXT NOT NULL,
                    cash_minor INTEGER NOT NULL,
                    split_mode TEXT NOT NULL,
                    explicit_principal INTEGER,
                    explicit_interest INTEGER,
                    excess_policy TEXT,
                    adjustment_to_minor INTEGER,
                    principal_minor INTEGER NOT NULL,
                    interest_minor INTEGER NOT NULL,
                    capitalized_minor INTEGER NOT NULL,
                    excess_minor INTEGER NOT NULL,
                    balance_after_minor INTEGER NOT NULL,
                    bill_id INTEGER,
                    notes TEXT NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS bills (
                    id INTEGER PRIMARY KEY,
                    title TEXT NOT NULL,
                    amount_minor INTEGER NOT NULL,
                    paid_amount_minor INTEGER NOT NULL,
                    due_epoch INTEGER NOT NULL,
                    frequency TEXT NOT NULL,
                    status TEXT NOT NULL,
                    debt_id INTEGER,
                    category_name TEXT,
                    category_is_debt INTEGER NOT NULL,
                    payment_method TEXT NOT NULL,
                    series_id INTEGER,
                    reminder_days INTEGER NOT NULL,
                    linked_expense_id INTEGER,
                    linked_repayment_id INTEGER,
                    notes TEXT NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS budgets (
                    id INTEGER PRIMARY KEY,
                    year INTEGER NOT NULL,
                    month INTEGER NOT NULL,
                    limit_minor INTEGER NOT NULL,
                    category_name TEXT,
                    is_debt INTEGER NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS goals (
                    id INTEGER PRIMARY KEY,
                    name TEXT NOT NULL,
                    target_minor INTEGER NOT NULL,
                    emergency INTEGER NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS savings (
                    id INTEGER PRIMARY KEY,
                    goal_id INTEGER,
                    amount_minor INTEGER NOT NULL,
                    epoch_day INTEGER NOT NULL,
                    notes TEXT NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
            statement.executeUpdate(
                """CREATE TABLE IF NOT EXISTS series (
                    id INTEGER PRIMARY KEY,
                    kind TEXT NOT NULL,
                    title TEXT NOT NULL,
                    amount_minor INTEGER NOT NULL,
                    frequency TEXT NOT NULL,
                    anchor_epoch INTEGER NOT NULL,
                    end_epoch INTEGER,
                    category_name TEXT,
                    debt_id INTEGER,
                    payment_method TEXT,
                    active INTEGER NOT NULL,
                    notes TEXT NOT NULL,
                    is_sample INTEGER NOT NULL
                )"""
            )
        }
    }

    private fun ensureCategories() {
        if (query("SELECT COUNT(*) FROM categories") { it.getInt(1) }.first() > 0) return
        DefaultCategories.income.forEach { name ->
            exec(
                """INSERT INTO categories(name, kind, system, debt_repayment, savings_transfer, archived)
                   VALUES(?, 'INCOME', 1, 0, 0, 0)"""
            ) { it.setString(1, name) }
        }
        DefaultCategories.expense.forEach { (name, debt) ->
            exec(
                """INSERT INTO categories(name, kind, system, debt_repayment, savings_transfer, archived)
                   VALUES(?, 'EXPENSE', 1, ?, 0, 0)"""
            ) {
                it.setString(1, name)
                it.bool(2, debt)
            }
        }
    }

    private fun readSnapshot(): FinanceSnapshot = FinanceSnapshot(
        incomes = query("SELECT * FROM incomes ORDER BY epoch_day, id", map = ::incomeOf),
        expenses = query("SELECT * FROM expenses ORDER BY epoch_day, id", map = ::expenseOf),
        categories = query("SELECT * FROM categories ORDER BY kind, name", map = ::categoryOf),
        debts = query("SELECT * FROM debts ORDER BY name, id", map = ::debtOf),
        ledger = query("SELECT * FROM ledger ORDER BY epoch_day, id", map = ::ledgerOf),
        bills = query("SELECT * FROM bills ORDER BY due_epoch, id", map = ::billOf),
        budgets = query("SELECT * FROM budgets ORDER BY year, month, id", map = ::budgetOf),
        goals = query("SELECT * FROM goals ORDER BY name, id", map = ::goalOf),
        savings = query("SELECT * FROM savings ORDER BY epoch_day, id", map = ::savingsOf),
        series = query("SELECT * FROM series ORDER BY id", map = ::seriesOf)
    )

    private fun loadSettings(): DesktopSettings {
        val values = query("SELECT key, value FROM settings") { it.getString("key") to it.getString("value") }.toMap()
        val currency = values["currency"]?.takeIf { it == "GBP" || it == "USD" || it == "EUR" } ?: "GBP"
        val theme = values["theme"]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM
        return DesktopSettings(
            currencyCode = currency,
            theme = theme,
            sampleSeeded = values["sample_seeded"] == "true",
            unallocatedCashMinor = values["unallocated"]?.toLongOrNull(),
            monthlyDebtBudgetMinor = values["debt_budget"]?.toLongOrNull(),
            planTieBreak = values["tie_break"] ?: "DUE_DATE"
        )
    }

    private fun writeSettings(settings: DesktopSettings) {
        fun put(key: String, value: String?) {
            if (value == null) {
                exec("DELETE FROM settings WHERE key = ?") { it.setString(1, key) }
            } else {
                exec(
                    """INSERT INTO settings(key, value) VALUES(?, ?)
                       ON CONFLICT(key) DO UPDATE SET value = excluded.value"""
                ) {
                    it.setString(1, key)
                    it.setString(2, value)
                }
            }
        }
        put("currency", settings.currencyCode)
        put("theme", settings.theme.name)
        put("sample_seeded", settings.sampleSeeded.toString())
        put("unallocated", settings.unallocatedCashMinor?.toString())
        put("debt_budget", settings.monthlyDebtBudgetMinor?.toString())
        put("tie_break", settings.planTieBreak)
    }

    private fun <T> tx(block: () -> T): T {
        if (inTransaction) return block()
        inTransaction = true
        connection.autoCommit = false
        return try {
            val value = block()
            connection.commit()
            value
        } catch (error: Throwable) {
            connection.rollback()
            throw error
        } finally {
            inTransaction = false
            connection.autoCommit = true
        }
    }

    private fun <T> query(sql: String, bind: (PreparedStatement) -> Unit = {}, map: (ResultSet) -> T): List<T> {
        connection.prepareStatement(sql).use { statement ->
            bind(statement)
            statement.executeQuery().use { rs ->
                val rows = mutableListOf<T>()
                while (rs.next()) rows += map(rs)
                return rows
            }
        }
    }

    private fun exec(sql: String, bind: (PreparedStatement) -> Unit = {}) {
        connection.prepareStatement(sql).use { statement ->
            bind(statement)
            statement.executeUpdate()
        }
    }

    private fun insert(sql: String, bind: (PreparedStatement) -> Unit): Long {
        connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { statement ->
            bind(statement)
            statement.executeUpdate()
            statement.generatedKeys.use { keys ->
                if (!keys.next()) error("The database did not return an id.")
                return keys.getLong(1)
            }
        }
    }

    private fun insertIncome(record: IncomeRecord): Long = insert(
        """INSERT INTO incomes(source, amount_minor, epoch_day, frequency, category_name, status, notes, series_id, is_sample)
           VALUES(?,?,?,?,?,?,?,?,?)"""
    ) { bindIncome(it, record) }

    private fun updateIncome(record: IncomeRecord) {
        exec(
            """UPDATE incomes SET source=?, amount_minor=?, epoch_day=?, frequency=?, category_name=?, status=?, notes=?, series_id=?, is_sample=?
               WHERE id=?"""
        ) {
            bindIncome(it, record)
            it.setLong(10, record.id)
        }
    }

    private fun bindIncome(statement: PreparedStatement, record: IncomeRecord) {
        statement.setString(1, record.source)
        statement.setLong(2, record.amountMinor)
        statement.setLong(3, record.date.toEpochDay())
        statement.setString(4, record.frequency.name)
        statement.setString(5, record.categoryName)
        statement.setString(6, record.status.name)
        statement.setString(7, record.notes)
        statement.longOrNull(8, record.seriesId)
        statement.bool(9, record.isSample)
    }

    private fun upsertExpense(record: ExpenseRecord) {
        val exists = record.id != 0L && query("SELECT id FROM expenses WHERE id = ?", { it.setLong(1, record.id) }) { it.getLong(1) }.isNotEmpty()
        if (exists) updateExpense(record) else insertExpense(record)
    }

    private fun insertExpense(record: ExpenseRecord): Long {
        if (record.id != 0L) {
            exec(
                """INSERT INTO expenses(id, description, amount_minor, paid_amount_minor, category_name, excludes_from_living, epoch_day,
                   payment_method, frequency, status, notes, series_id, bill_id, linked_repayment_id, is_sample)
                   VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
            ) {
                it.setLong(1, record.id)
                bindExpense(it, record, 2)
            }
            return record.id
        }
        return insert(
            """INSERT INTO expenses(description, amount_minor, paid_amount_minor, category_name, excludes_from_living, epoch_day,
               payment_method, frequency, status, notes, series_id, bill_id, linked_repayment_id, is_sample)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
        ) { bindExpense(it, record, 1) }
    }

    private fun updateExpense(record: ExpenseRecord) {
        exec(
            """UPDATE expenses SET description=?, amount_minor=?, paid_amount_minor=?, category_name=?, excludes_from_living=?, epoch_day=?,
               payment_method=?, frequency=?, status=?, notes=?, series_id=?, bill_id=?, linked_repayment_id=?, is_sample=? WHERE id=?"""
        ) {
            bindExpense(it, record, 1)
            it.setLong(15, record.id)
        }
    }

    private fun bindExpense(statement: PreparedStatement, record: ExpenseRecord, start: Int) {
        var index = start
        statement.setString(index++, record.description)
        statement.setLong(index++, record.amountMinor)
        statement.setLong(index++, record.paidAmountMinor)
        statement.setString(index++, record.categoryName)
        statement.bool(index++, record.excludesFromLiving)
        statement.setLong(index++, record.date.toEpochDay())
        statement.setString(index++, record.paymentMethod.name)
        statement.setString(index++, record.frequency.name)
        statement.setString(index++, record.status.name)
        statement.setString(index++, record.notes)
        statement.longOrNull(index++, record.seriesId)
        statement.longOrNull(index++, record.billId)
        statement.longOrNull(index++, record.linkedRepaymentId)
        statement.bool(index, record.isSample)
    }

    private fun insertDebt(record: DebtRecord): Long = insert(
        """INSERT INTO debts(name, creditor, type, original_minor, opening_minor, start_epoch, tracked_epoch, due_epoch,
           agreed_minor, frequency, annual_rate_bps, minimum_minor, priority, notes, is_sample)
           VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
    ) { bindDebt(it, record) }

    private fun updateDebt(record: DebtRecord) {
        exec(
            """UPDATE debts SET name=?, creditor=?, type=?, original_minor=?, opening_minor=?, start_epoch=?, tracked_epoch=?, due_epoch=?,
               agreed_minor=?, frequency=?, annual_rate_bps=?, minimum_minor=?, priority=?, notes=?, is_sample=? WHERE id=?"""
        ) {
            bindDebt(it, record)
            it.setLong(16, record.id)
        }
    }

    private fun bindDebt(statement: PreparedStatement, record: DebtRecord) {
        statement.setString(1, record.name)
        statement.setString(2, record.creditor)
        statement.setString(3, record.type.name)
        statement.setLong(4, record.originalMinor)
        statement.setLong(5, record.openingMinor)
        statement.setLong(6, record.startDate.toEpochDay())
        statement.setLong(7, record.trackedFrom.toEpochDay())
        statement.longOrNull(8, record.dueDate?.toEpochDay())
        statement.setLong(9, record.agreedMinor)
        statement.setString(10, record.frequency.name)
        statement.setInt(11, record.annualRateBps)
        statement.setLong(12, record.minimumMinor)
        statement.setString(13, record.priority.name)
        statement.setString(14, record.notes)
        statement.bool(15, record.isSample)
    }

    private fun insertLedger(record: LedgerRecord) {
        exec(
            """INSERT INTO ledger(id, debt_id, epoch_day, kind, cash_minor, split_mode, explicit_principal, explicit_interest,
               excess_policy, adjustment_to_minor, principal_minor, interest_minor, capitalized_minor, excess_minor,
               balance_after_minor, bill_id, notes, is_sample)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
        ) {
            it.setLong(1, record.id)
            it.setLong(2, record.debtId)
            it.setLong(3, record.date.toEpochDay())
            it.setString(4, record.kind.name)
            it.setLong(5, record.cashMinor)
            it.setString(6, record.splitMode.name)
            it.longOrNull(7, record.explicitPrincipal)
            it.longOrNull(8, record.explicitInterest)
            it.setString(9, record.excessPolicy?.name)
            it.longOrNull(10, record.adjustmentToMinor)
            it.setLong(11, record.principalMinor)
            it.setLong(12, record.interestMinor)
            it.setLong(13, record.capitalizedMinor)
            it.setLong(14, record.excessMinor)
            it.setLong(15, record.balanceAfterMinor)
            it.longOrNull(16, record.billId)
            it.setString(17, record.notes)
            it.bool(18, record.isSample)
        }
    }

    private fun insertBill(record: BillRecord): Long = insert(
        """INSERT INTO bills(title, amount_minor, paid_amount_minor, due_epoch, frequency, status, debt_id, category_name,
           category_is_debt, payment_method, series_id, reminder_days, linked_expense_id, linked_repayment_id, notes, is_sample)
           VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
    ) { bindBill(it, record) }

    private fun updateBill(record: BillRecord) {
        exec(
            """UPDATE bills SET title=?, amount_minor=?, paid_amount_minor=?, due_epoch=?, frequency=?, status=?, debt_id=?,
               category_name=?, category_is_debt=?, payment_method=?, series_id=?, reminder_days=?, linked_expense_id=?,
               linked_repayment_id=?, notes=?, is_sample=? WHERE id=?"""
        ) {
            bindBill(it, record)
            it.setLong(17, record.id)
        }
    }

    private fun bindBill(statement: PreparedStatement, record: BillRecord) {
        statement.setString(1, record.title)
        statement.setLong(2, record.amountMinor)
        statement.setLong(3, record.paidAmountMinor)
        statement.setLong(4, record.dueDate.toEpochDay())
        statement.setString(5, record.frequency.name)
        statement.setString(6, record.status.name)
        statement.longOrNull(7, record.debtId)
        statement.setString(8, record.categoryName)
        statement.bool(9, record.categoryIsDebt)
        statement.setString(10, record.paymentMethod.name)
        statement.longOrNull(11, record.seriesId)
        statement.setInt(12, record.reminderDays)
        statement.longOrNull(13, record.linkedExpenseId)
        statement.longOrNull(14, record.linkedRepaymentId)
        statement.setString(15, record.notes)
        statement.bool(16, record.isSample)
    }

    private fun insertBudget(record: BudgetRecord): Long = insert(
        "INSERT INTO budgets(year, month, limit_minor, category_name, is_debt, is_sample) VALUES(?,?,?,?,?,?)"
    ) { bindBudget(it, record) }

    private fun updateBudget(record: BudgetRecord) {
        exec("UPDATE budgets SET year=?, month=?, limit_minor=?, category_name=?, is_debt=?, is_sample=? WHERE id=?") {
            bindBudget(it, record)
            it.setLong(7, record.id)
        }
    }

    private fun bindBudget(statement: PreparedStatement, record: BudgetRecord) {
        statement.setInt(1, record.year)
        statement.setInt(2, record.month)
        statement.setLong(3, record.limitMinor)
        statement.setString(4, record.categoryName)
        statement.bool(5, record.isDebtBudget)
        statement.bool(6, record.isSample)
    }

    private fun insertGoal(record: SavingsGoalRecord): Long = insert(
        "INSERT INTO goals(name, target_minor, emergency, is_sample) VALUES(?,?,?,?)"
    ) {
        it.setString(1, record.name)
        it.setLong(2, record.targetMinor)
        it.bool(3, record.emergency)
        it.bool(4, record.isSample)
    }

    private fun updateGoal(record: SavingsGoalRecord) {
        exec("UPDATE goals SET name=?, target_minor=?, emergency=?, is_sample=? WHERE id=?") {
            it.setString(1, record.name)
            it.setLong(2, record.targetMinor)
            it.bool(3, record.emergency)
            it.bool(4, record.isSample)
            it.setLong(5, record.id)
        }
    }

    private fun insertSavings(record: SavingsRecord): Long = insert(
        "INSERT INTO savings(goal_id, amount_minor, epoch_day, notes, is_sample) VALUES(?,?,?,?,?)"
    ) {
        it.longOrNull(1, record.goalId)
        it.setLong(2, record.amountMinor)
        it.setLong(3, record.date.toEpochDay())
        it.setString(4, record.notes)
        it.bool(5, record.isSample)
    }

    private fun insertSeries(record: SeriesRecord): Long = insert(
        """INSERT INTO series(kind, title, amount_minor, frequency, anchor_epoch, end_epoch, category_name, debt_id,
           payment_method, active, notes, is_sample) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)"""
    ) {
        it.setString(1, record.kind)
        it.setString(2, record.title)
        it.setLong(3, record.amountMinor)
        it.setString(4, record.frequency.name)
        it.setLong(5, record.anchor.toEpochDay())
        it.longOrNull(6, record.end?.toEpochDay())
        it.setString(7, record.categoryName)
        it.longOrNull(8, record.debtId)
        it.setString(9, record.paymentMethod?.name)
        it.bool(10, record.active)
        it.setString(11, record.notes)
        it.bool(12, record.isSample)
    }

    private fun categoryOf(rs: ResultSet) = CategoryRecord(
        rs.getLong("id"), rs.getString("name"), enumValueOf(rs.getString("kind")), rs.bool("system"),
        rs.bool("debt_repayment"), rs.bool("savings_transfer"), rs.bool("archived")
    )

    private fun incomeOf(rs: ResultSet) = IncomeRecord(
        rs.getLong("id"), rs.getString("source"), rs.getLong("amount_minor"), rs.date("epoch_day"),
        enumValueOf(rs.getString("frequency")), rs.getString("category_name"), enumValueOf(rs.getString("status")),
        rs.getString("notes").orEmpty(), rs.longOrNull("series_id"), rs.bool("is_sample")
    )

    private fun expenseOf(rs: ResultSet) = ExpenseRecord(
        rs.getLong("id"), rs.getString("description"), rs.getLong("amount_minor"), rs.getLong("paid_amount_minor"),
        rs.getString("category_name"), rs.bool("excludes_from_living"), rs.date("epoch_day"),
        enumValueOf(rs.getString("payment_method")), enumValueOf(rs.getString("frequency")),
        enumValueOf(rs.getString("status")), rs.getString("notes").orEmpty(), rs.longOrNull("series_id"),
        rs.longOrNull("bill_id"), rs.longOrNull("linked_repayment_id"), rs.bool("is_sample")
    )

    private fun debtOf(rs: ResultSet) = DebtRecord(
        rs.getLong("id"), rs.getString("name"), rs.getString("creditor"), enumValueOf<DebtType>(rs.getString("type")),
        rs.getLong("original_minor"), rs.getLong("opening_minor"), rs.date("start_epoch"), rs.date("tracked_epoch"),
        rs.dateOrNull("due_epoch"), rs.getLong("agreed_minor"), enumValueOf(rs.getString("frequency")),
        rs.getInt("annual_rate_bps"), rs.getLong("minimum_minor"), enumValueOf<Priority>(rs.getString("priority")),
        rs.getString("notes").orEmpty(), rs.bool("is_sample")
    )

    private fun ledgerOf(rs: ResultSet) = LedgerRecord(
        rs.getLong("id"), rs.getLong("debt_id"), rs.date("epoch_day"), enumValueOf<LedgerKind>(rs.getString("kind")),
        rs.getLong("cash_minor"), enumValueOf<SplitMode>(rs.getString("split_mode")), rs.longOrNull("explicit_principal"),
        rs.longOrNull("explicit_interest"), rs.getString("excess_policy")?.let { enumValueOf<ExcessPolicy>(it) },
        rs.longOrNull("adjustment_to_minor"), rs.getLong("principal_minor"), rs.getLong("interest_minor"),
        rs.getLong("capitalized_minor"), rs.getLong("excess_minor"), rs.getLong("balance_after_minor"),
        rs.longOrNull("bill_id"), rs.getString("notes").orEmpty(), rs.bool("is_sample")
    )

    private fun billOf(rs: ResultSet) = BillRecord(
        rs.getLong("id"), rs.getString("title"), rs.getLong("amount_minor"), rs.getLong("paid_amount_minor"),
        rs.date("due_epoch"), enumValueOf(rs.getString("frequency")), enumValueOf<BillStatus>(rs.getString("status")),
        rs.longOrNull("debt_id"), rs.getString("category_name"), rs.bool("category_is_debt"),
        enumValueOf(rs.getString("payment_method")), rs.longOrNull("series_id"), rs.getInt("reminder_days"),
        rs.longOrNull("linked_expense_id"), rs.longOrNull("linked_repayment_id"), rs.getString("notes").orEmpty(),
        rs.bool("is_sample")
    )

    private fun budgetOf(rs: ResultSet) = BudgetRecord(
        rs.getLong("id"), rs.getInt("year"), rs.getInt("month"), rs.getLong("limit_minor"),
        rs.getString("category_name"), rs.bool("is_debt"), rs.bool("is_sample")
    )

    private fun goalOf(rs: ResultSet) = SavingsGoalRecord(
        rs.getLong("id"), rs.getString("name"), rs.getLong("target_minor"), rs.bool("emergency"), rs.bool("is_sample")
    )

    private fun savingsOf(rs: ResultSet) = SavingsRecord(
        rs.getLong("id"), rs.longOrNull("goal_id"), rs.getLong("amount_minor"), rs.date("epoch_day"),
        rs.getString("notes").orEmpty(), rs.bool("is_sample")
    )

    private fun seriesOf(rs: ResultSet) = SeriesRecord(
        rs.getLong("id"), rs.getString("kind"), rs.getString("title"), rs.getLong("amount_minor"),
        enumValueOf(rs.getString("frequency")), rs.date("anchor_epoch"), rs.dateOrNull("end_epoch"),
        rs.getString("category_name"), rs.longOrNull("debt_id"),
        rs.getString("payment_method")?.let { enumValueOf<PaymentMethod>(it) }, rs.bool("active"),
        rs.getString("notes").orEmpty(), rs.bool("is_sample")
    )

    companion object {
        fun open(file: File = defaultDatabaseFile()): DesktopStore = DesktopStore(file)

        fun defaultDatabaseFile(): File {
            val base = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(System.getProperty("user.home"), "AppData${File.separator}Roaming")
            return File(File(base, "MyFinance").apply { mkdirs() }, "myfinance.db")
        }
    }
}

private fun PreparedStatement.bool(index: Int, value: Boolean) = setInt(index, if (value) 1 else 0)

private fun PreparedStatement.longOrNull(index: Int, value: Long?) {
    if (value == null) setNull(index, Types.INTEGER) else setLong(index, value)
}

private fun ResultSet.bool(column: String) = getInt(column) != 0

private fun ResultSet.date(column: String) = LocalDate.ofEpochDay(getLong(column))

private fun ResultSet.dateOrNull(column: String): LocalDate? {
    val value = getLong(column)
    return if (wasNull()) null else LocalDate.ofEpochDay(value)
}

private fun ResultSet.longOrNull(column: String): Long? {
    val value = getLong(column)
    return if (wasNull()) null else value
}

private fun check(error: String?) {
    if (error != null) error(error)
}

private fun checkId(saved: SavedId): Long {
    if (saved.error != null || saved.id == null) error(saved.error ?: "The record could not be saved.")
    return saved.id
}

private fun checkRepayment(result: RepaymentResult) {
    when (result) {
        RepaymentResult.Saved -> Unit
        is RepaymentResult.Failed -> error(result.message)
        is RepaymentResult.NeedsExcess -> error("Sample repayment needs an excess decision.")
    }
}

private fun LocalDate.coerceAtMost(max: LocalDate): LocalDate = if (isAfter(max)) max else this
