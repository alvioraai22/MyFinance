package com.myfinance.data

import androidx.room.withTransaction
import com.myfinance.core.BillRecord
import com.myfinance.core.BillStatus
import com.myfinance.core.BillingOutcome
import com.myfinance.core.BillingState
import com.myfinance.core.BookOp
import com.myfinance.core.BudgetRecord
import com.myfinance.core.CategoryKind
import com.myfinance.core.CategoryRecord
import com.myfinance.core.DebtRecord
import com.myfinance.core.DefaultCategories
import com.myfinance.core.ExcessPolicy
import com.myfinance.core.ExpenseRecord
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.FinanceSnapshot
import com.myfinance.core.Frequency
import com.myfinance.core.IncomeRecord
import com.myfinance.core.IncomeStatus
import com.myfinance.core.LedgerKind
import com.myfinance.core.PaymentMethod
import com.myfinance.core.ReplayOutcome
import com.myfinance.core.SavingsGoalRecord
import com.myfinance.core.SavingsRecord
import com.myfinance.core.SplitMode
import com.myfinance.core.Validation
import com.myfinance.core.blankAdjustment
import com.myfinance.core.blankPayment
import com.myfinance.core.occurrenceDates
import com.myfinance.core.planBillChange
import com.myfinance.core.replayDebt
import com.myfinance.core.savingsSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

class FinanceRepository(private val db: AppDatabase) {
    fun observe(): Flow<FinanceSnapshot> {
        val first = combine(
            db.categories().observe(),
            db.incomes().observe(),
            db.expenses().observe(),
            db.debts().observe(),
            db.ledger().observe()
        ) { categories, incomes, expenses, debts, ledger ->
            listOf(categories, incomes, expenses, debts, ledger)
        }
        val second = combine(
            db.bills().observe(),
            db.budgets().observe(),
            db.goals().observe(),
            db.savings().observe(),
            db.series().observe()
        ) { bills, budgets, goals, savings, series ->
            listOf(bills, budgets, goals, savings, series)
        }
        return combine(first, second) { a, b ->
            @Suppress("UNCHECKED_CAST")
            snapshotOf(
                categories = a[0] as List<CategoryEntity>,
                incomes = a[1] as List<IncomeEntity>,
                expenses = a[2] as List<ExpenseEntity>,
                debts = a[3] as List<DebtEntity>,
                ledger = a[4] as List<LedgerEntity>,
                bills = b[0] as List<BillEntity>,
                budgets = b[1] as List<BudgetEntity>,
                goals = b[2] as List<GoalEntity>,
                savings = b[3] as List<SavingsEntity>,
                series = b[4] as List<SeriesEntity>
            )
        }
    }

    suspend fun current(): FinanceSnapshot = observe().first()

    suspend fun ensureCategories() {
        if (db.categories().count() > 0) return
        DefaultCategories.income.forEach { name ->
            db.categories().insert(
                CategoryEntity(
                    name = name,
                    kind = CategoryKind.INCOME.name,
                    system = true,
                    debtRepayment = false,
                    savingsTransfer = false,
                    archived = false
                )
            )
        }
        DefaultCategories.expense.forEach { (name, debt) ->
            db.categories().insert(
                CategoryEntity(
                    name = name,
                    kind = CategoryKind.EXPENSE.name,
                    system = true,
                    debtRepayment = debt,
                    savingsTransfer = false,
                    archived = false
                )
            )
        }
    }

    suspend fun saveCategory(name: String, kind: CategoryKind, savingsTransfer: Boolean): String? {
        val error = Validation.categoryName(name)
        if (error != null) return error
        val trimmed = name.trim()
        val existing = current().categories.any { it.kind == kind && it.name.equals(trimmed, ignoreCase = true) }
        if (existing) return "That category already exists."
        if (kind == CategoryKind.INCOME && savingsTransfer) return "Income categories cannot be savings transfers."
        db.categories().insert(
            CategoryEntity(
                name = trimmed,
                kind = kind.name,
                system = false,
                debtRepayment = false,
                savingsTransfer = savingsTransfer,
                archived = false
            )
        )
        return null
    }

    suspend fun deleteCategory(id: Long): String? {
        val snapshot = current()
        val category = snapshot.categories.firstOrNull { it.id == id } ?: return "Category not found."
        if (category.system) return "Built-in categories stay in the list so older records remain readable."
        val used = snapshot.incomes.any { it.categoryName == category.name } ||
            snapshot.expenses.any { it.categoryName == category.name }
        if (used) return "This category is used by existing records."
        db.categories().deleteCustom(id)
        return null
    }

    suspend fun saveIncome(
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
        val existing = current().incomes.firstOrNull { it.id == id }
        var seriesId = existing?.seriesId
        if (projectUntil != null && frequency != Frequency.ONE_TIME && seriesId == null) {
            seriesId = db.series().insert(
                SeriesEntity(
                    kind = "INCOME",
                    title = source.trim(),
                    amountMinor = amount,
                    frequency = frequency.name,
                    anchorEpochDay = date.toEpochDay(),
                    endEpochDay = projectUntil.toEpochDay(),
                    categoryName = categoryName,
                    debtId = null,
                    paymentMethod = null,
                    active = true,
                    notes = notes.trim(),
                    isSample = false
                )
            )
        }
        val record = IncomeRecord(
            id = id,
            source = source.trim(),
            amountMinor = amount,
            date = date,
            frequency = frequency,
            categoryName = categoryName,
            status = status,
            notes = notes.trim(),
            seriesId = seriesId,
            isSample = existing?.isSample ?: false
        )
        if (id == 0L) db.incomes().insert(record.toEntity().copy(id = 0))
        else db.incomes().update(record.toEntity())
        if (seriesId != null && projectUntil != null && frequency != Frequency.ONE_TIME) {
            val taken = current().incomes.filter { it.seriesId == seriesId }.map { it.date }.toSet()
            occurrenceDates(date, projectUntil, frequency)
                .filter { it.isAfter(date) && it !in taken }
                .forEach { day ->
                    db.incomes().insert(
                        record.copy(id = 0, date = day, status = IncomeStatus.EXPECTED, isSample = false).toEntity()
                    )
                }
        }
        val linkedSeries = seriesId
        if (updateFuture && linkedSeries != null) {
            db.incomes().updateFutureExpected(linkedSeries, date.toEpochDay(), amount, source.trim(), categoryName)
        }
        return null
    }

    suspend fun deleteIncome(id: Long, futureInSeries: Boolean) {
        val income = current().incomes.firstOrNull { it.id == id } ?: return
        db.incomes().delete(id)
        val linkedSeries = income.seriesId
        if (futureInSeries && linkedSeries != null) {
            db.incomes().deleteFutureExpected(linkedSeries, income.date.toEpochDay())
        }
    }

    suspend fun saveExpense(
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
        val category = current().categories.firstOrNull { it.kind == CategoryKind.EXPENSE && it.name == categoryName }
            ?: return "Choose a category."
        if (category.debtRepayment) {
            return "Record this in Debts. Debt repayments are kept out of living expenses so they are not counted twice."
        }
        val error = Validation.expense(description, amountMinor, categoryName, notes, status, paidAmountMinor)
        if (error != null) return error
        val amount = amountMinor ?: return "Enter an amount greater than zero."
        val existing = current().expenses.firstOrNull { it.id == id }
        if (existing?.billId != null) return "This expense came from a bill. Update the bill so the records stay linked."
        if (existing?.linkedRepaymentId != null) return "This row is linked to a debt repayment."
        val horizon = if (frequency == Frequency.MONTHLY) projectUntil ?: date.plusMonths(24) else projectUntil
        var seriesId = existing?.seriesId
        if (horizon != null && frequency != Frequency.ONE_TIME && seriesId == null) {
            seriesId = db.series().insert(
                SeriesEntity(
                    kind = "EXPENSE",
                    title = description.trim(),
                    amountMinor = amount,
                    frequency = frequency.name,
                    anchorEpochDay = date.toEpochDay(),
                    endEpochDay = horizon.toEpochDay(),
                    categoryName = categoryName,
                    debtId = null,
                    paymentMethod = paymentMethod.name,
                    active = true,
                    notes = notes.trim(),
                    isSample = false
                )
            )
        } else if (seriesId != null && frequency == Frequency.MONTHLY && horizon != null) {
            db.series().updatePlan(
                seriesId, true, horizon.toEpochDay(), amount, description.trim(), frequency.name,
                categoryName, paymentMethod.name, notes.trim()
            )
        } else if (seriesId != null && frequency == Frequency.ONE_TIME) {
            db.expenses().deleteFutureUnpaid(seriesId, date.toEpochDay())
            db.series().updatePlan(
                seriesId, false, date.toEpochDay(), amount, description.trim(), Frequency.ONE_TIME.name,
                categoryName, paymentMethod.name, notes.trim()
            )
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
        if (id == 0L) db.expenses().upsert(record.toEntity().copy(id = 0))
        else db.expenses().update(record.toEntity())
        val linkedSeries = seriesId
        if (linkedSeries != null && horizon != null && frequency != Frequency.ONE_TIME) {
            val taken = db.expenses().datesForSeries(linkedSeries).map { LocalDate.ofEpochDay(it) }.toSet()
            val fresh = occurrenceDates(date, horizon, frequency)
                .filter { it.isAfter(date) && it !in taken }
                .map { day ->
                    record.copy(id = 0, date = day, status = ExpenseStatus.UNPAID, paidAmountMinor = 0, seriesId = linkedSeries, isSample = false).toEntity()
                }
            if (fresh.isNotEmpty()) db.expenses().upsertAll(fresh)
        }
        if ((updateFuture || frequency == Frequency.MONTHLY) && linkedSeries != null && frequency != Frequency.ONE_TIME) {
            db.expenses().updateFutureUnpaid(
                linkedSeries, date.toEpochDay(), amount, description.trim(), categoryName, category.savingsTransfer
            )
        }
        return null
    }

    suspend fun extendMonthlyExpenses(today: LocalDate) {
        val snapshot = current()
        val horizon = today.plusMonths(12)
        snapshot.series
            .filter { it.kind == "EXPENSE" && it.active && !it.isSample && it.frequency == Frequency.MONTHLY }
            .forEach { series ->
                val categoryName = series.categoryName ?: return@forEach
                val category = snapshot.categories.firstOrNull { it.kind == CategoryKind.EXPENSE && it.name == categoryName }
                    ?: return@forEach
                val method = series.paymentMethod ?: PaymentMethod.OTHER
                val taken = snapshot.expenses.filter { it.seriesId == series.id }.map { it.date }.toSet()
                occurrenceDates(series.anchor, horizon, Frequency.MONTHLY)
                    .filter { it !in taken }
                    .forEach { day ->
                        db.expenses().upsert(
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
                            ).toEntity()
                        )
                    }
                val seriesEnd = series.end
                if (seriesEnd == null || seriesEnd.isBefore(horizon)) {
                    db.series().updatePlan(
                        series.id, true, horizon.toEpochDay(), series.amountMinor, series.title,
                        Frequency.MONTHLY.name, categoryName, method.name, series.notes
                    )
                }
            }
    }

    suspend fun stopFutureExpenses(id: Long) {
        val expense = current().expenses.firstOrNull { it.id == id } ?: return
        val linked = expense.seriesId ?: return
        db.expenses().deleteFutureUnpaid(linked, expense.date.toEpochDay())
        db.series().updatePlan(
            linked, false, expense.date.toEpochDay(), expense.amountMinor, expense.description,
            Frequency.ONE_TIME.name, expense.categoryName, expense.paymentMethod.name, expense.notes
        )
    }

    suspend fun deleteExpense(id: Long): String? {
        val expense = current().expenses.firstOrNull { it.id == id } ?: return null
        if (expense.billId != null || expense.linkedRepaymentId != null) {
            return "Change the linked bill instead of deleting this row."
        }
        db.expenses().delete(id)
        return null
    }

    suspend fun saveDebt(record: DebtRecord): IdResult {
        val error = Validation.debt(
            record.name, record.creditor, record.originalMinor, record.openingMinor, record.startDate,
            record.trackedFrom, record.dueDate, record.annualRateBps, record.minimumMinor, record.agreedMinor, record.notes
        )
        if (error != null) return IdResult(null, error)
        val snapshot = current()
        val events = snapshot.ledger.filter { it.debtId == record.id && record.id != 0L }
        if (record.id != 0L) {
            when (val replay = replayDebt(record, events)) {
                is ReplayOutcome.Invalid -> return IdResult(null, replay.message)
                is ReplayOutcome.NeedsExcessDecision -> return IdResult(null, "A later repayment is larger than the new balance. Adjust that repayment first.")
                is ReplayOutcome.Ok -> {
                    db.withTransaction {
                        db.debts().update(record.toEntity())
                        db.ledger().deleteForDebt(record.id)
                        if (replay.rows.isNotEmpty()) db.ledger().insertAll(replay.rows.map { it.toEntity() })
                    }
                    return IdResult(record.id, null)
                }
            }
        }
        val id = db.debts().insert(record.copy(id = 0).toEntity())
        return IdResult(id, null)
    }

    suspend fun deleteDebt(id: Long) {
        db.withTransaction {
            val bills = db.bills().all().filter { it.debtId == id }
            bills.forEach { bill ->
                bill.linkedExpenseId?.let { db.expenses().delete(it) }
            }
            db.bills().all().filter { it.debtId == id }.forEach { db.bills().delete(it.id) }
            db.ledger().deleteForDebt(id)
            db.debts().delete(id)
        }
    }

    suspend fun saveRepayment(
        id: Long,
        debtId: Long,
        date: LocalDate,
        cashMinor: Long?,
        explicitPrincipal: Long?,
        explicitInterest: Long?,
        notes: String,
        policies: Map<Long, ExcessPolicy>
    ): RepaymentSave {
        val snapshot = current()
        val debt = snapshot.debts.firstOrNull { it.id == debtId } ?: return RepaymentSave.Message("Choose a debt.")
        val error = Validation.payment(cashMinor, explicitPrincipal, explicitInterest, notes)
        if (error != null) return RepaymentSave.Message(error)
        val existing = snapshot.ledger.firstOrNull { it.id == id }
        val explicit = explicitPrincipal != null && explicitInterest != null
        val eventId = if (id == 0L) (snapshot.ledger.maxOfOrNull { it.id } ?: 0L) + 1L else id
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
        val merged = snapshot.ledger.filter { it.debtId == debtId && it.id != eventId } + event
        return when (val replay = replayDebt(debt, merged, policies)) {
            is ReplayOutcome.NeedsExcessDecision -> RepaymentSave.NeedsExcess(
                eventId = replay.eventId,
                payoffCashMinor = replay.payoffCashMinor,
                excessMinor = replay.excessMinor
            )
            is ReplayOutcome.Invalid -> RepaymentSave.Message(replay.message)
            is ReplayOutcome.Ok -> {
                db.withTransaction {
                    db.ledger().deleteForDebt(debtId)
                    if (replay.rows.isNotEmpty()) db.ledger().insertAll(replay.rows.map { it.toEntity() })
                    syncBillFromLedger(replay.rows.firstOrNull { it.id == eventId })
                }
                RepaymentSave.Saved
            }
        }
    }

    suspend fun deleteRepayment(id: Long): String? {
        val snapshot = current()
        val event = snapshot.ledger.firstOrNull { it.id == id } ?: return null
        if (event.kind != LedgerKind.PAYMENT && event.kind != LedgerKind.ADJUSTMENT) return null
        val debt = snapshot.debts.first { it.id == event.debtId }
        val remaining = snapshot.ledger.filter { it.debtId == debt.id && it.id != id }
        when (val replay = replayDebt(debt, remaining)) {
            is ReplayOutcome.Invalid -> return replay.message
            is ReplayOutcome.NeedsExcessDecision -> return "Another repayment needs a decision before this one can be deleted."
            is ReplayOutcome.Ok -> {
                db.withTransaction {
                    db.ledger().deleteForDebt(debt.id)
                    if (replay.rows.isNotEmpty()) db.ledger().insertAll(replay.rows.map { it.toEntity() })
                    val bill = snapshot.bills.firstOrNull { it.linkedRepaymentId == id }
                    if (bill != null) {
                        db.bills().update(
                            bill.copy(status = BillStatus.UPCOMING, paidAmountMinor = 0, linkedRepaymentId = null).toEntity()
                        )
                    }
                }
            }
        }
        return null
    }

    suspend fun correctBalance(debtId: Long, date: LocalDate, newBalanceMinor: Long?, notes: String): String? {
        if (newBalanceMinor == null || newBalanceMinor < 0) return "Enter a balance of zero or more."
        val snapshot = current()
        val debt = snapshot.debts.firstOrNull { it.id == debtId } ?: return "Debt not found."
        if (date.isBefore(debt.trackedFrom)) return "The correction cannot be before tracking started."
        val eventId = (snapshot.ledger.maxOfOrNull { it.id } ?: 0L) + 1L
        val event = blankAdjustment(eventId, debtId, date, newBalanceMinor, notes.trim())
        val merged = snapshot.ledger.filter { it.debtId == debtId } + event
        return when (val replay = replayDebt(debt, merged)) {
            is ReplayOutcome.Ok -> {
                db.withTransaction {
                    db.ledger().deleteForDebt(debtId)
                    db.ledger().insertAll(replay.rows.map { it.toEntity() })
                }
                null
            }
            is ReplayOutcome.Invalid -> replay.message
            is ReplayOutcome.NeedsExcessDecision -> "A repayment needs a decision before the balance can be corrected."
        }
    }

    suspend fun saveBill(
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
        val snapshot = current()
        val existing = snapshot.bills.firstOrNull { it.id == id }
        if (existing != null && existing.status == BillStatus.PAID) {
            return "This bill is already paid. Postpone, cancel, or edit the linked payment instead."
        }
        val categoryIsDebt = debtId != null || snapshot.categories.any { it.name == categoryName && it.debtRepayment }
        if (categoryIsDebt && debtId == null) return "Choose the debt this bill repays."
        var seriesId = existing?.seriesId
        if (projectUntil != null && frequency != Frequency.ONE_TIME && seriesId == null) {
            seriesId = db.series().insert(
                SeriesEntity(
                    kind = "BILL",
                    title = title.trim(),
                    amountMinor = amountMinor,
                    frequency = frequency.name,
                    anchorEpochDay = dueDate.toEpochDay(),
                    endEpochDay = projectUntil.toEpochDay(),
                    categoryName = categoryName,
                    debtId = debtId,
                    paymentMethod = paymentMethod.name,
                    active = true,
                    notes = notes.trim(),
                    isSample = false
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
        if (id == 0L) db.bills().insert(record.toEntity().copy(id = 0))
        else db.bills().update(record.toEntity())
        if (seriesId != null && projectUntil != null && frequency != Frequency.ONE_TIME) {
            val taken = current().bills.filter { it.seriesId == seriesId }.map { it.dueDate }.toSet()
            occurrenceDates(dueDate, projectUntil, frequency)
                .filter { it.isAfter(dueDate) && it !in taken }
                .forEach { day ->
                    db.bills().insert(record.copy(id = 0, dueDate = day, status = BillStatus.UPCOMING, paidAmountMinor = 0).toEntity())
                }
        }
        return null
    }

    suspend fun updateBillStatus(
        billId: Long,
        status: BillStatus,
        paidAmountMinor: Long?,
        payDate: LocalDate,
        newDueDate: LocalDate?,
        policies: Map<Long, ExcessPolicy>
    ): RepaymentSave {
        val snapshot = current()
        val bill = snapshot.bills.firstOrNull { it.id == billId } ?: return RepaymentSave.Message("Bill not found.")
        val debt = bill.debtId?.let { id -> snapshot.debts.firstOrNull { it.id == id } }
        val outcome = planBillChange(
            BillingState(bill, snapshot.expenses, debt, snapshot.ledger),
            status,
            paidAmountMinor,
            payDate,
            newDueDate,
            policies
        )
        return applyBilling(outcome, snapshot)
    }

    private suspend fun applyBilling(outcome: BillingOutcome, snapshot: FinanceSnapshot): RepaymentSave {
        return when (outcome) {
            is BillingOutcome.Rejected -> RepaymentSave.Message(outcome.message)
            is BillingOutcome.NeedsExcess -> RepaymentSave.NeedsExcess(
                outcome.prompt.eventId, outcome.prompt.payoffCashMinor, outcome.prompt.excessMinor
            )
            is BillingOutcome.Ready -> {
                db.withTransaction {
                    outcome.operations.forEach { op ->
                        when (op) {
                            is BookOp.DeleteExpense -> db.expenses().delete(op.id)
                            is BookOp.UpsertExpense -> db.expenses().upsert(op.expense.toEntity())
                            is BookOp.ReplaceDebtLedger -> {
                                db.ledger().deleteForDebt(op.debtId)
                                if (op.rows.isNotEmpty()) db.ledger().insertAll(op.rows.map { it.toEntity() })
                            }
                            is BookOp.UpdateBill -> db.bills().update(op.bill.toEntity())
                        }
                    }
                }
                RepaymentSave.Saved
            }
        }
    }

    private suspend fun syncBillFromLedger(row: com.myfinance.core.LedgerRecord?) {
        if (row?.billId == null) return
        val bill = db.bills().all().firstOrNull { it.id == row.billId } ?: return
        val record = bill.toRecord()
        val paidOff = row.cashMinor >= record.amountMinor
        db.bills().update(
            record.copy(
                status = if (paidOff) BillStatus.PAID else BillStatus.PARTIAL,
                paidAmountMinor = row.cashMinor.coerceAtMost(record.amountMinor),
                linkedRepaymentId = row.id
            ).toEntity()
        )
    }

    suspend fun deleteBill(id: Long): String? {
        val bill = current().bills.firstOrNull { it.id == id } ?: return null
        if (bill.linkedExpenseId != null || bill.linkedRepaymentId != null) {
            return "Cancel the bill first so the linked payment is removed."
        }
        db.bills().delete(id)
        return null
    }

    suspend fun saveBudget(year: Int, month: Int, limitMinor: Long?, categoryName: String?, debt: Boolean): String? {
        val error = Validation.budgetLimit(limitMinor)
        if (error != null) return error
        val existing = current().budgets.firstOrNull {
            it.year == year && it.month == month && it.isDebtBudget == debt && it.categoryName == categoryName
        }
        db.budgets().upsert(
            BudgetRecord(
                id = existing?.id ?: 0,
                year = year,
                month = month,
                limitMinor = limitMinor ?: 0,
                categoryName = if (debt) null else categoryName,
                isDebtBudget = debt,
                isSample = existing?.isSample ?: false
            ).toEntity()
        )
        return null
    }

    suspend fun copyBudgetsToYear(fromYear: Int, fromMonth: Int, toYear: Int): String? {
        val rows = current().budgets.filter { it.year == fromYear && it.month == fromMonth }
        if (rows.isEmpty()) return "Set at least one budget for this month first."
        val existing = current().budgets
        db.withTransaction {
            for (month in 1..12) {
                rows.forEach { source ->
                    val match = existing.firstOrNull {
                        it.year == toYear && it.month == month && it.isDebtBudget == source.isDebtBudget &&
                            it.categoryName == source.categoryName
                    }
                    db.budgets().upsert(
                        source.copy(id = match?.id ?: 0, year = toYear, month = month).toEntity()
                    )
                }
            }
        }
        return null
    }

    suspend fun saveGoal(id: Long, name: String, targetMinor: Long?, emergency: Boolean): IdResult {
        if (name.isBlank()) return IdResult(null, "Enter a name.")
        if (targetMinor == null || targetMinor < 0) return IdResult(null, "Enter a target of zero or more.")
        if (emergency) db.goals().clearEmergency()
        val existing = current().goals.firstOrNull { it.id == id }
        val record = SavingsGoalRecord(id, name.trim(), targetMinor, emergency, existing?.isSample ?: false)
        val saved = if (id == 0L) db.goals().insert(record.toEntity().copy(id = 0)) else {
            db.goals().update(record.toEntity())
            id
        }
        return IdResult(saved, null)
    }

    suspend fun deleteGoal(id: Long): String? {
        val used = current().savings.any { it.goalId == id }
        if (used) return "This goal has transactions. Delete those first."
        db.goals().delete(id)
        return null
    }

    suspend fun saveSavings(goalId: Long?, amountMinor: Long?, withdrawal: Boolean, date: LocalDate, notes: String): String? {
        val summary = savingsSummary(current())
        val available = if (goalId == null) {
            summary.byGoal.firstOrNull { it.goalId == null }?.balanceMinor ?: 0
        } else {
            summary.byGoal.firstOrNull { it.goalId == goalId }?.balanceMinor ?: 0
        }
        val error = Validation.savingsAmount(amountMinor, withdrawal, available)
        if (error != null) return error
        val signed = if (withdrawal) -(amountMinor ?: 0) else (amountMinor ?: 0)
        db.savings().insert(
            SavingsRecord(0, goalId, signed, date, notes.trim(), false).toEntity()
        )
        return null
    }

    suspend fun deleteSavings(id: Long) {
        db.savings().delete(id)
    }

    suspend fun removeSample() {
        val snapshot = current()
        db.withTransaction {
            snapshot.debts.filter { it.isSample }.forEach { db.ledger().deleteForDebt(it.id) }
            db.ledger().deleteSample()
            snapshot.bills.filter { it.isSample }.forEach { bill ->
                bill.linkedExpenseId?.let { db.expenses().delete(it) }
            }
            db.bills().deleteSample()
            db.incomes().deleteSample()
            db.expenses().deleteSample()
            db.debts().deleteSample()
            db.savings().deleteSample()
            db.goals().deleteSample()
            db.series().deleteSample()
            db.budgets().deleteSample()
        }
    }

    suspend fun markInsertedSample(before: FinanceSnapshot) {
        fun maxId(ids: List<Long>) = ids.maxOrNull() ?: 0L
        db.incomes().markSampleAfter(maxId(before.incomes.map { it.id }))
        db.expenses().markSampleAfter(maxId(before.expenses.map { it.id }))
        db.debts().markSampleAfter(maxId(before.debts.map { it.id }))
        db.ledger().markSampleAfter(maxId(before.ledger.map { it.id }))
        db.bills().markSampleAfter(maxId(before.bills.map { it.id }))
        db.goals().markSampleAfter(maxId(before.goals.map { it.id }))
        db.savings().markSampleAfter(maxId(before.savings.map { it.id }))
        db.series().markSampleAfter(maxId(before.series.map { it.id }))
        db.budgets().markSampleAfter(maxId(before.budgets.map { it.id }))
    }

    suspend fun deleteAllFinancialData() {
        db.withTransaction {
            db.ledger().deleteAll()
            db.bills().deleteAll()
            db.incomes().deleteAll()
            db.expenses().deleteAll()
            db.debts().deleteAll()
            db.savings().deleteAll()
            db.goals().deleteAll()
            db.series().deleteAll()
            db.budgets().deleteAll()
        }
    }

    fun reminders(today: LocalDate, defaultLeadDays: Int): Flow<List<BillRecord>> {
        return db.bills().observe().map { rows ->
            rows.map { it.toRecord() }.filter { bill ->
                val lead = if (bill.reminderDays > 0) bill.reminderDays else defaultLeadDays
                bill.status != BillStatus.PAID && bill.status != BillStatus.CANCELLED &&
                    !bill.dueDate.isAfter(today.plusDays(lead.toLong()))
            }
        }
    }
}

data class IdResult(val id: Long?, val error: String?)

sealed interface RepaymentSave {
    data object Saved : RepaymentSave
    data class Message(val text: String) : RepaymentSave
    data class NeedsExcess(val eventId: Long, val payoffCashMinor: Long, val excessMinor: Long) : RepaymentSave
}
