package com.myfinance.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.myfinance.MyFinanceApplication
import com.myfinance.core.BillStatus
import com.myfinance.core.CategoryKind
import com.myfinance.core.DebtRecord
import com.myfinance.core.DebtType
import com.myfinance.core.ExcessPolicy
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.FinanceSnapshot
import com.myfinance.core.Frequency
import com.myfinance.core.IncomeStatus
import com.myfinance.core.PaymentMethod
import com.myfinance.core.Priority
import com.myfinance.data.RepaymentSave
import com.myfinance.data.UserSettings
import com.myfinance.data.exportCsv
import com.myfinance.data.exportPdf
import com.myfinance.data.loadSampleData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

data class ExcessPrompt(
    val eventId: Long,
    val payoffMinor: Long,
    val excessMinor: Long
)

data class AppUiState(
    val snapshot: FinanceSnapshot = FinanceSnapshot(),
    val settings: UserSettings = UserSettings(),
    val month: YearMonth = YearMonth.now(),
    val year: Int = LocalDate.now().year,
    val ready: Boolean = false,
    val excess: ExcessPrompt? = null
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MyFinanceApplication
    private val repository = app.container.repository
    private val settingsStore = app.container.settings
    private val month = MutableStateFlow(YearMonth.now())
    private val year = MutableStateFlow(LocalDate.now().year)
    private val excess = MutableStateFlow<ExcessPrompt?>(null)
    private var pendingRepayment: RepaymentRequest? = null
    private var pendingBill: BillRequest? = null

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages = _messages.asSharedFlow()

    val state = combine(repository.observe(), settingsStore.settings, month, year, excess) { snapshot, settings, selectedMonth, selectedYear, prompt ->
        AppUiState(snapshot, settings, selectedMonth, selectedYear, ready = settings.ready, excess = prompt)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppUiState())

    init {
        viewModelScope.launch {
            repository.ensureCategories()
            val settings = settingsStore.settings.first { it.ready }
            val snapshot = repository.current()
            val empty = snapshot.incomes.isEmpty() && snapshot.expenses.isEmpty() && snapshot.debts.isEmpty()
            if (!settings.sampleSeeded && empty) {
                loadSampleData(repository)
                settingsStore.update { it.copy(sampleSeeded = true) }
            }
            repository.extendMonthlyExpenses(LocalDate.now())
        }
    }

    fun shiftMonth(delta: Int) {
        month.value = month.value.plusMonths(delta.toLong())
    }

    fun shiftYear(delta: Int) {
        year.value = (year.value + delta).coerceIn(2000, 2100)
    }

    fun saveIncome(
        id: Long,
        source: String,
        amountMinor: Long?,
        date: LocalDate,
        frequency: Frequency,
        category: String,
        status: IncomeStatus,
        notes: String,
        projectUntil: LocalDate?,
        updateFuture: Boolean,
        onSaved: () -> Unit
    ) = launchSave(onSaved) {
        repository.saveIncome(id, source, amountMinor, date, frequency, category, status, notes, projectUntil, updateFuture)
    }

    fun deleteIncome(id: Long, future: Boolean, onDone: () -> Unit) {
        viewModelScope.launch {
            repository.deleteIncome(id, future)
            onDone()
        }
    }

    fun saveExpense(
        id: Long,
        description: String,
        amountMinor: Long?,
        date: LocalDate,
        category: String,
        method: PaymentMethod,
        frequency: Frequency,
        status: ExpenseStatus,
        paidAmountMinor: Long?,
        notes: String,
        projectUntil: LocalDate?,
        updateFuture: Boolean,
        onSaved: () -> Unit
    ) = launchSave(onSaved) {
        repository.saveExpense(id, description, amountMinor, date, category, method, frequency, status, paidAmountMinor, notes, projectUntil, updateFuture)
    }

    fun deleteExpense(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            val error = repository.deleteExpense(id)
            if (error == null) onDone() else _messages.emit(error)
        }
    }

    fun markExpensePaid(id: Long) {
        viewModelScope.launch {
            val expense = repository.current().expenses.firstOrNull { it.id == id } ?: return@launch
            val error = repository.saveExpense(
                expense.id, expense.description, expense.amountMinor, expense.date, expense.categoryName,
                expense.paymentMethod, expense.frequency, ExpenseStatus.PAID, expense.amountMinor,
                expense.notes, null, false
            )
            _messages.emit(error ?: "Marked as paid. The amount is now included in this month's expenses.")
        }
    }

    fun stopFutureExpenses(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            repository.stopFutureExpenses(id)
            onDone()
        }
    }

    fun saveDebt(record: DebtRecord, onSaved: () -> Unit) {
        viewModelScope.launch {
            val result = repository.saveDebt(record)
            if (result.error == null) onSaved() else _messages.emit(result.error)
        }
    }

    fun deleteDebt(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            repository.deleteDebt(id)
            onDone()
        }
    }

    fun saveRepayment(
        id: Long,
        debtId: Long,
        date: LocalDate,
        cashMinor: Long?,
        principal: Long?,
        interest: Long?,
        notes: String,
        onSaved: () -> Unit
    ) {
        val request = RepaymentRequest(id, debtId, date, cashMinor, principal, interest, notes, onSaved)
        pendingRepayment = request
        pendingBill = null
        viewModelScope.launch { applyRepayment(request, emptyMap()) }
    }

    fun deleteRepayment(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            val error = repository.deleteRepayment(id)
            if (error == null) onDone() else _messages.emit(error)
        }
    }

    fun correctBalance(debtId: Long, date: LocalDate, balance: Long?, notes: String, onSaved: () -> Unit) {
        viewModelScope.launch {
            val error = repository.correctBalance(debtId, date, balance, notes)
            if (error == null) onSaved() else _messages.emit(error)
        }
    }

    fun saveBill(
        id: Long,
        title: String,
        amountMinor: Long?,
        due: LocalDate,
        frequency: Frequency,
        debtId: Long?,
        category: String?,
        method: PaymentMethod,
        reminderDays: Int,
        notes: String,
        projectUntil: LocalDate?,
        onSaved: () -> Unit
    ) = launchSave(onSaved) {
        repository.saveBill(id, title, amountMinor, due, frequency, debtId, category, method, reminderDays, notes, projectUntil)
    }

    fun updateBill(
        billId: Long,
        status: BillStatus,
        paidAmount: Long?,
        payDate: LocalDate,
        newDue: LocalDate?,
        onDone: () -> Unit
    ) {
        val request = BillRequest(billId, status, paidAmount, payDate, newDue, onDone)
        pendingBill = request
        pendingRepayment = null
        viewModelScope.launch { applyBill(request, emptyMap()) }
    }

    fun deleteBill(id: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            val error = repository.deleteBill(id)
            if (error == null) onDone() else _messages.emit(error)
        }
    }

    fun chooseExcess(policy: ExcessPolicy) {
        val prompt = excess.value ?: return
        val policies = mapOf(prompt.eventId to policy)
        viewModelScope.launch {
            pendingRepayment?.let { applyRepayment(it, policies) }
            pendingBill?.let { applyBill(it, policies) }
        }
    }

    fun dismissExcess() {
        excess.value = null
        pendingRepayment = null
        pendingBill = null
    }

    fun saveBudget(year: Int, month: Int, limit: Long?, category: String?, debt: Boolean) {
        viewModelScope.launch {
            val error = repository.saveBudget(year, month, limit, category, debt)
            if (error != null) _messages.emit(error)
        }
    }

    fun copyBudgets(fromYear: Int, fromMonth: Int, toYear: Int) {
        viewModelScope.launch {
            val error = repository.copyBudgetsToYear(fromYear, fromMonth, toYear)
            _messages.emit(error ?: "Budgets copied to every month of $toYear.")
        }
    }

    fun saveGoal(id: Long, name: String, target: Long?, emergency: Boolean, onSaved: () -> Unit) {
        viewModelScope.launch {
            val result = repository.saveGoal(id, name, target, emergency)
            if (result.error == null) onSaved() else _messages.emit(result.error)
        }
    }

    fun deleteGoal(id: Long) {
        viewModelScope.launch {
            val error = repository.deleteGoal(id)
            if (error != null) _messages.emit(error)
        }
    }

    fun saveSavings(goalId: Long?, amount: Long?, withdrawal: Boolean, date: LocalDate, notes: String, onSaved: () -> Unit) =
        launchSave(onSaved) { repository.saveSavings(goalId, amount, withdrawal, date, notes) }

    fun deleteSavings(id: Long) {
        viewModelScope.launch { repository.deleteSavings(id) }
    }

    fun saveCategory(name: String, kind: CategoryKind, savings: Boolean) {
        viewModelScope.launch {
            val error = repository.saveCategory(name, kind, savings)
            if (error != null) _messages.emit(error)
        }
    }

    fun deleteCategory(id: Long) {
        viewModelScope.launch {
            val error = repository.deleteCategory(id)
            if (error != null) _messages.emit(error)
        }
    }

    fun loadSample() {
        viewModelScope.launch {
            loadSampleData(repository)
            settingsStore.update { it.copy(sampleSeeded = true) }
            _messages.emit("Sample data added. It is labelled and can be removed.")
        }
    }

    fun removeSample() {
        viewModelScope.launch {
            repository.removeSample()
            _messages.emit("Sample data removed. Your other records are unchanged.")
        }
    }

    fun deleteEverything() {
        viewModelScope.launch {
            repository.deleteAllFinancialData()
            settingsStore.update { it.copy(sampleSeeded = true, unallocatedCashMinor = null, monthlyDebtBudgetMinor = null) }
            _messages.emit("All financial records were deleted from this device.")
        }
    }

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch { settingsStore.update(transform) }
    }

    fun setAiKey(value: String) {
        app.container.secrets.setAiKey(value)
        _messages.tryEmit(if (value.isBlank()) "AI key removed." else "AI key saved on this device.")
    }

    fun aiKey(): String = app.container.secrets.aiKey()

    suspend fun exportCsv(start: LocalDate, end: LocalDate): File =
        exportCsv(getApplication(), repository.current(), start, end)

    suspend fun exportPdf(start: LocalDate, end: LocalDate): File {
        val settings = state.value.settings
        return exportPdf(getApplication(), repository.current(), start, end, settings.currencyCode, Locale.getDefault())
    }

    private fun launchSave(onSaved: () -> Unit, block: suspend () -> String?) {
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) { block() }
            if (error == null) onSaved() else _messages.emit(error)
        }
    }

    private suspend fun applyRepayment(request: RepaymentRequest, policies: Map<Long, ExcessPolicy>) {
        when (val result = repository.saveRepayment(
            request.id, request.debtId, request.date, request.cash, request.principal, request.interest, request.notes, policies
        )) {
            RepaymentSave.Saved -> {
                excess.value = null
                pendingRepayment = null
                request.onSaved()
            }
            is RepaymentSave.Message -> _messages.emit(result.text)
            is RepaymentSave.NeedsExcess -> excess.value = ExcessPrompt(result.eventId, result.payoffCashMinor, result.excessMinor)
        }
    }

    private suspend fun applyBill(request: BillRequest, policies: Map<Long, ExcessPolicy>) {
        when (val result = repository.updateBillStatus(
            request.billId, request.status, request.paidAmount, request.payDate, request.newDue, policies
        )) {
            RepaymentSave.Saved -> {
                excess.value = null
                pendingBill = null
                request.onDone()
            }
            is RepaymentSave.Message -> _messages.emit(result.text)
            is RepaymentSave.NeedsExcess -> excess.value = ExcessPrompt(result.eventId, result.payoffCashMinor, result.excessMinor)
        }
    }

    private data class RepaymentRequest(
        val id: Long,
        val debtId: Long,
        val date: LocalDate,
        val cash: Long?,
        val principal: Long?,
        val interest: Long?,
        val notes: String,
        val onSaved: () -> Unit
    )

    private data class BillRequest(
        val billId: Long,
        val status: BillStatus,
        val paidAmount: Long?,
        val payDate: LocalDate,
        val newDue: LocalDate?,
        val onDone: () -> Unit
    )

    companion object {
        fun factory(app: MyFinanceApplication) = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return AppViewModel(app) as T
            }
        }
    }
}

fun debtDraft(id: Long = 0) = DebtRecord(
    id = id,
    name = "",
    creditor = "",
    type = DebtType.OTHER,
    originalMinor = 0,
    openingMinor = 0,
    startDate = LocalDate.now(),
    trackedFrom = LocalDate.now(),
    dueDate = null,
    agreedMinor = 0,
    frequency = Frequency.MONTHLY,
    annualRateBps = 0,
    minimumMinor = 0,
    priority = Priority.MEDIUM,
    notes = "",
    isSample = false
)
