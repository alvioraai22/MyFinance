package com.myfinance.core

import java.time.YearMonth

data class BudgetPerformance(
    val categoryName: String?,
    val debtBudget: Boolean,
    val budgetedMinor: Long,
    val spentMinor: Long,
    val remainingMinor: Long,
    val percentUsed: Double,
    val alert: BudgetAlert
)

data class SavingsSummary(
    val totalMinor: Long,
    val byGoal: List<GoalBalance>,
    val emergencyTargetMinor: Long?,
    val emergencyBalanceMinor: Long,
    val emergencyGapMinor: Long?
)

data class GoalBalance(
    val goalId: Long?,
    val name: String,
    val balanceMinor: Long,
    val targetMinor: Long?,
    val emergency: Boolean
)

fun budgetPerformance(snapshot: FinanceSnapshot, month: YearMonth): List<BudgetPerformance> {
    val monthBudgets = snapshot.budgets.filter { it.year == month.year && it.month == month.monthValue }
    val figures = monthFigures(snapshot, month, month.atEndOfMonth())
    val results = mutableListOf<BudgetPerformance>()
    for (budget in monthBudgets.filter { !it.isDebtBudget }) {
        val name = budget.categoryName ?: continue
        val spent = snapshot.expenses
            .filter { it.categoryName == name && month.contains(it.date) && isLivingActual(it) }
            .sumOf { it.countedMinor }
        results += performance(name, debt = false, budget.limitMinor, spent)
    }
    val debtBudget = monthBudgets.firstOrNull { it.isDebtBudget }
    if (debtBudget != null) {
        results += performance(null, debt = true, debtBudget.limitMinor, figures.debtRepaymentsPaidMinor)
    }
    return results.sortedByDescending { it.percentUsed }
}

private fun performance(name: String?, debt: Boolean, budgeted: Long, spent: Long): BudgetPerformance {
    val remaining = budgeted - spent
    val percent = when {
        budgeted <= 0L && spent <= 0L -> 0.0
        budgeted <= 0L -> Double.POSITIVE_INFINITY
        else -> spent.toDouble() / budgeted.toDouble()
    }
    val alert = when {
        budgeted <= 0L && spent <= 0L -> BudgetAlert.OK
        spent >= budgeted -> BudgetAlert.OVER
        budgeted > 0 && spent * 100 >= budgeted * 80 -> BudgetAlert.NEAR
        else -> BudgetAlert.OK
    }
    return BudgetPerformance(name, debt, budgeted, spent, remaining, percent, alert)
}

fun savingsSummary(snapshot: FinanceSnapshot): SavingsSummary {
    val emergency = snapshot.goals.filter { it.emergency }
    val goalBalances = snapshot.goals.map { goal ->
        GoalBalance(
            goalId = goal.id,
            name = goal.name,
            balanceMinor = snapshot.savings.filter { it.goalId == goal.id }.sumOf { it.amountMinor },
            targetMinor = goal.targetMinor,
            emergency = goal.emergency
        )
    }
    val unassigned = snapshot.savings.filter { it.goalId == null }.sumOf { it.amountMinor }
    val rows = if (unassigned != 0L || snapshot.goals.isEmpty()) {
        goalBalances + GoalBalance(null, "General savings", unassigned, null, false)
    } else {
        goalBalances
    }
    val emergencyBalance = snapshot.savings
        .filter { txn -> emergency.any { it.id == txn.goalId } }
        .sumOf { it.amountMinor }
    val target = emergency.sumOf { it.targetMinor }.takeIf { emergency.isNotEmpty() }
    return SavingsSummary(
        totalMinor = snapshot.savings.sumOf { it.amountMinor },
        byGoal = rows,
        emergencyTargetMinor = target,
        emergencyBalanceMinor = emergencyBalance,
        emergencyGapMinor = target?.let { (it - emergencyBalance).coerceAtLeast(0) }
    )
}

/**
 * Cash that can be considered for extra debt payments.
 * Upcoming unpaid bills are reserved. Savings already recorded are not treated as spare cash.
 * [unallocatedCashMinor] is only included when the user has entered it. It is not inferred.
 */
data class DebtAffordability(
    val cashFlowMinor: Long,
    val upcomingBillsMinor: Long,
    val surplusAfterBillsMinor: Long,
    val emergencyGapMinor: Long?,
    val suggestedExtraMinor: Long,
    val unallocatedCashMinor: Long?,
    val limitedByUnallocatedCash: Boolean,
    val assumptions: List<String>
)

fun debtAffordability(
    snapshot: FinanceSnapshot,
    month: YearMonth,
    today: java.time.LocalDate,
    unallocatedCashMinor: Long?
): DebtAffordability {
    val figures = monthFigures(snapshot, month, today)
    val upcoming = snapshot.bills.filter { bill ->
        month.contains(bill.dueDate) &&
            bill.status != BillStatus.PAID &&
            bill.status != BillStatus.CANCELLED
    }.sumOf { it.remainingMinor() }
    val surplus = figures.cashFlowMinor - upcoming
    val gap = savingsSummary(snapshot).emergencyGapMinor
    var suggested = surplus.coerceAtLeast(0)
    val limited = unallocatedCashMinor != null && unallocatedCashMinor < suggested
    if (unallocatedCashMinor != null) suggested = minOf(suggested, unallocatedCashMinor.coerceAtLeast(0))
    return DebtAffordability(
        cashFlowMinor = figures.cashFlowMinor,
        upcomingBillsMinor = upcoming,
        surplusAfterBillsMinor = surplus,
        emergencyGapMinor = gap,
        suggestedExtraMinor = suggested,
        unallocatedCashMinor = unallocatedCashMinor,
        limitedByUnallocatedCash = limited,
        assumptions = listOf(
            "Cash flow uses income received, living expenses paid, and debt repayments paid. Expected income is excluded.",
            "Unpaid bills due this month are subtracted because that money is already committed.",
            "Recorded savings stay in savings. They are not added to money available for debt.",
            "An emergency-fund gap is reported separately. It is not silently removed from the surplus.",
            "If you have not entered unallocated cash, this is a monthly-flow figure, not a bank balance."
        )
    )
}
