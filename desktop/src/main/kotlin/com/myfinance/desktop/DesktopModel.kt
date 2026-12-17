package com.myfinance.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.myfinance.core.FinanceSnapshot
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class DeskScreen(val label: String) {
    Dashboard("Dashboard"),
    Transactions("Transactions"),
    Debts("Debts"),
    Bills("Bills"),
    Budgets("Budgets"),
    Savings("Savings"),
    Reports("Reports"),
    Assistant("Assistant"),
    Settings("Settings")
}

class DesktopModel(val store: DesktopStore) {
    var snapshot by mutableStateOf(FinanceSnapshot())
        private set
    var settings by mutableStateOf(DesktopSettings())
        private set
    var ready by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
    var screen by mutableStateOf(DeskScreen.Dashboard)
    var month by mutableStateOf(YearMonth.now())

    fun money(minor: Long): String = formatMoney(minor, settings.currencyCode)

    fun shiftMonth(months: Long) {
        month = month.plusMonths(months)
    }

    suspend fun start() {
        try {
            withContext(Dispatchers.IO) {
                if (!store.readSettings().sampleSeeded && store.isEmpty()) store.loadSample()
                store.extendMonthlyExpenses(LocalDate.now())
            }
            refresh()
        } catch (error: Exception) {
            message = error.message ?: "The records could not be opened."
        } finally {
            ready = true
        }
    }

    suspend fun save(block: DesktopStore.() -> String?): String? {
        return try {
            val error = withContext(Dispatchers.IO) { store.block() }
            refresh()
            if (error != null) message = error
            error
        } catch (error: Exception) {
            val text = error.message ?: "That change could not be saved."
            message = text
            text
        }
    }

    suspend fun edit(block: DesktopStore.() -> Unit) {
        save {
            block()
            null
        }
    }

    suspend fun <T> mutate(block: DesktopStore.() -> T): T {
        val result = withContext(Dispatchers.IO) { store.block() }
        refresh()
        return result
    }

    private suspend fun refresh() {
        val data = withContext(Dispatchers.IO) { store.snapshot() to store.readSettings() }
        snapshot = data.first
        settings = data.second
    }
}
