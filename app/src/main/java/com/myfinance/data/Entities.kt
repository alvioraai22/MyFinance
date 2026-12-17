package com.myfinance.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "categories", indices = [Index(value = ["kind", "name"], unique = true)])
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: String,
    val system: Boolean,
    val debtRepayment: Boolean,
    val savingsTransfer: Boolean,
    val archived: Boolean
)

@Entity(tableName = "incomes", indices = [Index("epochDay"), Index("seriesId")])
data class IncomeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val amountMinor: Long,
    val epochDay: Long,
    val frequency: String,
    val categoryName: String,
    val status: String,
    val notes: String,
    val seriesId: Long?,
    val isSample: Boolean
)

@Entity(tableName = "expenses", indices = [Index("epochDay"), Index("billId"), Index("seriesId")])
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val description: String,
    val amountMinor: Long,
    val paidAmountMinor: Long,
    val categoryName: String,
    val excludesFromLiving: Boolean,
    val epochDay: Long,
    val paymentMethod: String,
    val frequency: String,
    val status: String,
    val notes: String,
    val seriesId: Long?,
    val billId: Long?,
    val linkedRepaymentId: Long?,
    val isSample: Boolean
)

@Entity(tableName = "debts")
data class DebtEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val creditor: String,
    val type: String,
    val originalMinor: Long,
    val openingMinor: Long,
    val startEpochDay: Long,
    val trackedFromEpochDay: Long,
    val dueEpochDay: Long?,
    val agreedMinor: Long,
    val frequency: String,
    val annualRateBps: Int,
    val minimumMinor: Long,
    val priority: String,
    val notes: String,
    val isSample: Boolean
)

@Entity(tableName = "ledger", indices = [Index("debtId"), Index("epochDay"), Index("billId")])
data class LedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val debtId: Long,
    val epochDay: Long,
    val kind: String,
    val cashMinor: Long,
    val splitMode: String,
    val explicitPrincipal: Long?,
    val explicitInterest: Long?,
    val excessPolicy: String?,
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

@Entity(tableName = "bills", indices = [Index("dueEpochDay"), Index("debtId"), Index("seriesId")])
data class BillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val amountMinor: Long,
    val paidAmountMinor: Long,
    val dueEpochDay: Long,
    val frequency: String,
    val status: String,
    val debtId: Long?,
    val categoryName: String?,
    val categoryIsDebt: Boolean,
    val paymentMethod: String,
    val seriesId: Long?,
    val reminderDays: Int,
    val linkedExpenseId: Long?,
    val linkedRepaymentId: Long?,
    val notes: String,
    val isSample: Boolean
)

@Entity(tableName = "budgets", indices = [Index(value = ["year", "month", "categoryName", "isDebtBudget"], unique = true)])
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val year: Int,
    val month: Int,
    val limitMinor: Long,
    val categoryName: String?,
    val isDebtBudget: Boolean,
    val isSample: Boolean
)

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetMinor: Long,
    val emergency: Boolean,
    val isSample: Boolean
)

@Entity(tableName = "savings", indices = [Index("epochDay"), Index("goalId")])
data class SavingsEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goalId: Long?,
    val amountMinor: Long,
    val epochDay: Long,
    val notes: String,
    val isSample: Boolean
)

@Entity(tableName = "series")
data class SeriesEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val title: String,
    val amountMinor: Long,
    val frequency: String,
    val anchorEpochDay: Long,
    val endEpochDay: Long?,
    val categoryName: String?,
    val debtId: Long?,
    val paymentMethod: String?,
    val active: Boolean,
    val notes: String,
    val isSample: Boolean
)
