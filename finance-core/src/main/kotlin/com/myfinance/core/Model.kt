package com.myfinance.core

import java.time.LocalDate
import java.time.YearMonth

enum class Frequency { ONE_TIME, WEEKLY, MONTHLY, YEARLY }

enum class IncomeStatus { EXPECTED, RECEIVED }

enum class ExpenseStatus { PAID, UNPAID, PARTIAL, POSTPONED, CANCELLED }

enum class PaymentMethod { CASH, DEBIT_CARD, CREDIT_CARD, BANK_TRANSFER, OTHER }

enum class DebtType { FRIEND, FAMILY, PERSONAL_LOAN, CREDIT_CARD, EDUCATION, BNPL, OTHER }

enum class Priority { URGENT, HIGH, MEDIUM, LOW }

enum class BillStatus { UPCOMING, PAID, PARTIAL, POSTPONED, CANCELLED }

enum class CategoryKind { INCOME, EXPENSE }

enum class LedgerKind { PAYMENT, ADJUSTMENT }

enum class SplitMode { AUTO, EXPLICIT }

enum class ExcessPolicy { RECORD_EXCESS, REDUCE_TO_PAYOFF }

enum class RepaymentStrategy { AVALANCHE, SNOWBALL, DUE_DATE, PRIORITY, SMALLEST_BALANCE }

enum class BudgetAlert { OK, NEAR, OVER }

data class CategoryRecord(
    val id: Long,
    val name: String,
    val kind: CategoryKind,
    val system: Boolean,
    val debtRepayment: Boolean,
    val savingsTransfer: Boolean,
    val archived: Boolean
)

data class IncomeRecord(
    val id: Long,
    val source: String,
    val amountMinor: Long,
    val date: LocalDate,
    val frequency: Frequency,
    val categoryName: String,
    val status: IncomeStatus,
    val notes: String,
    val seriesId: Long?,
    val isSample: Boolean
)

data class ExpenseRecord(
    val id: Long,
    val description: String,
    val amountMinor: Long,
    val paidAmountMinor: Long,
    val categoryName: String,
    val excludesFromLiving: Boolean,
    val date: LocalDate,
    val paymentMethod: PaymentMethod,
    val frequency: Frequency,
    val status: ExpenseStatus,
    val notes: String,
    val seriesId: Long?,
    val billId: Long?,
    val linkedRepaymentId: Long?,
    val isSample: Boolean
) {
    /** Cash that has actually left for this expense. Unpaid and cancelled rows contribute nothing. */
    val countedMinor: Long
        get() = when (status) {
            ExpenseStatus.PAID -> amountMinor
            ExpenseStatus.PARTIAL -> paidAmountMinor.coerceIn(0, amountMinor)
            else -> 0L
        }
}

data class DebtRecord(
    val id: Long,
    val name: String,
    val creditor: String,
    val type: DebtType,
    val originalMinor: Long,
    val openingMinor: Long,
    val startDate: LocalDate,
    val trackedFrom: LocalDate,
    val dueDate: LocalDate?,
    val agreedMinor: Long,
    val frequency: Frequency,
    val annualRateBps: Int,
    val minimumMinor: Long,
    val priority: Priority,
    val notes: String,
    val isSample: Boolean
)

data class LedgerRecord(
    val id: Long,
    val debtId: Long,
    val date: LocalDate,
    val kind: LedgerKind,
    val cashMinor: Long,
    val splitMode: SplitMode,
    val explicitPrincipal: Long?,
    val explicitInterest: Long?,
    val excessPolicy: ExcessPolicy?,
    val adjustmentToMinor: Long?,
    val principalMinor: Long,
    val interestMinor: Long,
    val capitalizedMinor: Long,
    val excessMinor: Long,
    val balanceAfterMinor: Long,
    val billId: Long?,
    val notes: String,
    val isSample: Boolean
)

data class BillRecord(
    val id: Long,
    val title: String,
    val amountMinor: Long,
    val paidAmountMinor: Long,
    val dueDate: LocalDate,
    val frequency: Frequency,
    val status: BillStatus,
    val debtId: Long?,
    val categoryName: String?,
    val categoryIsDebt: Boolean,
    val paymentMethod: PaymentMethod,
    val seriesId: Long?,
    val reminderDays: Int,
    val linkedExpenseId: Long?,
    val linkedRepaymentId: Long?,
    val notes: String,
    val isSample: Boolean
) {
    fun isOverdue(today: LocalDate): Boolean {
        if (status == BillStatus.PAID || status == BillStatus.CANCELLED) return false
        return dueDate < today
    }

    fun remainingMinor(): Long = (amountMinor - paidAmountMinor).coerceAtLeast(0)
}

data class BudgetRecord(
    val id: Long,
    val year: Int,
    val month: Int,
    val limitMinor: Long,
    val categoryName: String?,
    val isDebtBudget: Boolean,
    val isSample: Boolean = false
)

data class SavingsGoalRecord(
    val id: Long,
    val name: String,
    val targetMinor: Long,
    val emergency: Boolean,
    val isSample: Boolean
)

data class SavingsRecord(
    val id: Long,
    val goalId: Long?,
    val amountMinor: Long,
    val date: LocalDate,
    val notes: String,
    val isSample: Boolean
)

data class SeriesRecord(
    val id: Long,
    val kind: String,
    val title: String,
    val amountMinor: Long,
    val frequency: Frequency,
    val anchor: LocalDate,
    val end: LocalDate?,
    val categoryName: String?,
    val debtId: Long?,
    val paymentMethod: PaymentMethod?,
    val active: Boolean,
    val notes: String,
    val isSample: Boolean
)

data class FinanceSnapshot(
    val incomes: List<IncomeRecord> = emptyList(),
    val expenses: List<ExpenseRecord> = emptyList(),
    val categories: List<CategoryRecord> = emptyList(),
    val debts: List<DebtRecord> = emptyList(),
    val ledger: List<LedgerRecord> = emptyList(),
    val bills: List<BillRecord> = emptyList(),
    val budgets: List<BudgetRecord> = emptyList(),
    val goals: List<SavingsGoalRecord> = emptyList(),
    val savings: List<SavingsRecord> = emptyList(),
    val series: List<SeriesRecord> = emptyList()
) {
    fun hasSampleData(): Boolean =
        incomes.any { it.isSample } || expenses.any { it.isSample } || debts.any { it.isSample } ||
            bills.any { it.isSample } || savings.any { it.isSample } || goals.any { it.isSample }
}

object DefaultCategories {
    val income: List<String> = listOf(
        "Monthly salary",
        "Part-time job",
        "Freelance income",
        "Business income",
        "Annual income",
        "Bonuses",
        "Other income"
    )

    val expense: List<Pair<String, Boolean>> = listOf(
        "Rent and housing" to false,
        "Groceries" to false,
        "Food and restaurants" to false,
        "Transportation" to false,
        "Electricity and utilities" to false,
        "Phone and internet" to false,
        "Education" to false,
        "Shopping" to false,
        "Healthcare" to false,
        "Entertainment" to false,
        "Subscriptions" to false,
        "Family expenses" to false,
        "Debt repayments" to true,
        "Other expenses" to false
    )

    val essential: Set<String> = setOf(
        "Rent and housing",
        "Groceries",
        "Transportation",
        "Electricity and utilities",
        "Phone and internet",
        "Education",
        "Healthcare",
        "Family expenses"
    )

    val discretionary: Set<String> = setOf(
        "Food and restaurants",
        "Shopping",
        "Entertainment",
        "Subscriptions",
        "Other expenses"
    )
}

fun YearMonth.contains(date: LocalDate): Boolean = YearMonth.from(date) == this

fun inRange(date: LocalDate, start: LocalDate, end: LocalDate): Boolean =
    !date.isBefore(start) && !date.isAfter(end)
