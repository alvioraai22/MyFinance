package com.myfinance.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        CategoryEntity::class,
        IncomeEntity::class,
        ExpenseEntity::class,
        DebtEntity::class,
        LedgerEntity::class,
        BillEntity::class,
        BudgetEntity::class,
        GoalEntity::class,
        SavingsEntity::class,
        SeriesEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun categories(): CategoryDao
    abstract fun incomes(): IncomeDao
    abstract fun expenses(): ExpenseDao
    abstract fun debts(): DebtDao
    abstract fun ledger(): LedgerDao
    abstract fun bills(): BillDao
    abstract fun budgets(): BudgetDao
    abstract fun goals(): GoalDao
    abstract fun savings(): SavingsDao
    abstract fun series(): SeriesDao
}
