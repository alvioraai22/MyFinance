package com.myfinance.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceCoreTest {
    private val today = LocalDate.of(2026, 10, 27)
    private val october = YearMonth.of(2026, 10)

    @Test
    fun moneyParseRejectsFractionsOfAPennyAndNegatives() {
        assertEquals(200000L, Money.parse("£2,000"))
        assertEquals(1234L, Money.parse("12.34"))
        assertEquals(1250L, Money.parse("12.5"))
        assertNull(Money.parse("12.345"))
        assertNull(Money.parse("-5"))
        assertNull(Money.parse("abc"))
        assertEquals(1999, Money.parsePercentToBps("19.99"))
        assertEquals(0, Money.parsePercentToBps(""))
        assertNull(Money.parsePercentToBps("100.01"))
    }

    @Test
    fun interestUsesActual365HalfEven() {
        assertEquals(1479L, Money.accruedInterest(90_000, 1999, 30))
        assertEquals(1999L, Money.accruedInterest(10_000, 1999, 365))
        assertEquals(0L, Money.accruedInterest(10_000, 0, 30))
        assertEquals(167L, Money.monthlyInterest(10_000, 1999))
    }

    @Test
    fun cashFlowUsesReceivedIncomeAndDoesNotDoubleCountDebt() {
        val snapshot = FinanceSnapshot(
            incomes = listOf(
                income(1, 200_000, today, IncomeStatus.RECEIVED),
                income(2, 50_000, today, IncomeStatus.EXPECTED)
            ),
            expenses = listOf(
                expense(1, 90_000, "Rent and housing", ExpenseStatus.PAID),
                expense(2, 40_000, "Groceries", ExpenseStatus.PARTIAL, paid = 10_000),
                expense(3, 25_000, "Entertainment", ExpenseStatus.UNPAID),
                expense(4, 30_000, "Debt repayments", ExpenseStatus.PAID, excludes = true),
                expense(5, 15_000, "Rent and housing", ExpenseStatus.PAID, linkedRepayment = 9)
            ),
            ledger = listOf(paymentRow(cash = 30_000, principal = 28_000, interest = 2_000)),
            savings = listOf(SavingsRecord(1, null, 20_000, today, "save", false))
        )
        val month = monthFigures(snapshot, october, today)
        assertEquals(200_000L, month.incomeReceivedMinor)
        assertEquals(50_000L, month.incomeExpectedMinor)
        assertEquals(100_000L, month.livingExpensesPaidMinor)
        assertEquals(30_000L, month.excludedDebtCategoryMinor)
        assertEquals(30_000L, month.debtRepaymentsPaidMinor)
        assertEquals(2_000L, month.interestPaidMinor)
        assertEquals(70_000L, month.cashFlowMinor)
        assertEquals(50_000L, month.unallocatedAfterSavingsMinor)
        assertEquals(55_000L, month.livingExpensesProjectedMinor)
    }

    @Test
    fun interestFreePaymentReducesBalanceAndStopsAtZero() {
        val debt = debt(opening = 10_000, rate = 0)
        val exact = replayDebt(debt, listOf(blankPayment(1, 1, today, 4_000))) as ReplayOutcome.Ok
        assertEquals(6_000L, exact.finalBalance)
        assertEquals(4_000L, exact.rows.single().principalMinor)

        val over = replayDebt(debt, listOf(blankPayment(1, 1, today, 15_000)))
        assertTrue(over is ReplayOutcome.NeedsExcessDecision)
        val recorded = replayDebt(
            debt,
            listOf(blankPayment(1, 1, today, 15_000)),
            mapOf(1L to ExcessPolicy.RECORD_EXCESS)
        ) as ReplayOutcome.Ok
        assertEquals(0L, recorded.finalBalance)
        assertEquals(10_000L, recorded.rows.single().principalMinor)
        assertEquals(5_000L, recorded.rows.single().excessMinor)
        assertEquals(15_000L, recorded.rows.single().cashMinor)

        val reduced = replayDebt(
            debt,
            listOf(blankPayment(1, 1, today, 15_000)),
            mapOf(1L to ExcessPolicy.REDUCE_TO_PAYOFF)
        ) as ReplayOutcome.Ok
        assertEquals(10_000L, reduced.rows.single().cashMinor)
        assertEquals(0L, reduced.rows.single().excessMinor)
        assertEquals(0L, reduced.finalBalance)
    }

    @Test
    fun explicitSplitIsKeptAndUnderpaymentCapitalizesInterest() {
        val debt = debt(opening = 10_000, rate = 1999, tracked = today.minusDays(365))
        val explicit = blankPayment(
            id = 1,
            debtId = 1,
            date = today,
            cashMinor = 5_000,
            splitMode = SplitMode.EXPLICIT,
            explicitPrincipal = 4_000,
            explicitInterest = 1_000
        )
        val outcome = replayDebt(debt, listOf(explicit)) as ReplayOutcome.Ok
        assertEquals(6_000L, outcome.finalBalance)
        assertEquals(1_000L, outcome.rows.single().interestMinor)
        assertEquals(0L, outcome.rows.single().capitalizedMinor)

        val short = replayDebt(debt, listOf(blankPayment(1, 1, today, 500))) as ReplayOutcome.Ok
        assertEquals(500L, short.rows.single().interestMinor)
        assertEquals(1_499L, short.rows.single().capitalizedMinor)
        assertEquals(11_499L, short.finalBalance)
        assertTrue(short.finalBalance > debt.openingMinor)
    }

    @Test
    fun laterAutoInterestChangesWhenAnEarlierPaymentChanges() {
        val start = LocalDate.of(2026, 1, 1)
        val debt = debt(opening = 100_000, rate = 1000, tracked = start, start = start)
        val first = blankPayment(1, 1, start.plusDays(365), 20_000)
        val second = blankPayment(2, 1, start.plusDays(400), 5_000)
        val original = replayDebt(debt, listOf(first, second)) as ReplayOutcome.Ok
        val editedFirst = first.copy(cashMinor = 50_000)
        val edited = replayDebt(debt, listOf(editedFirst, second)) as ReplayOutcome.Ok
        assertTrue(edited.rows[1].interestMinor < original.rows[1].interestMinor)
    }

    @Test
    fun explicitHistoryThatNoLongerFitsIsRejected() {
        val start = today.minusDays(10)
        val debt = debt(opening = 10_000, rate = 0, tracked = start, start = start)
        val first = blankPayment(1, 1, start.plusDays(1), 8_000)
        val second = blankPayment(
            2, 1, start.plusDays(2), 5_000,
            splitMode = SplitMode.EXPLICIT,
            explicitPrincipal = 2_000,
            explicitInterest = 0,
            excessPolicy = ExcessPolicy.RECORD_EXCESS
        )
        val ok = replayDebt(debt, listOf(first, second))
        assertTrue(ok is ReplayOutcome.Ok)
        val tooBig = first.copy(cashMinor = 9_000)
        val broken = replayDebt(debt, listOf(tooBig, second))
        assertTrue(broken is ReplayOutcome.Invalid)
    }

    @Test
    fun balanceBeforeTrackingIsUnknownAndStartOfYearCanBeKnown() {
        val debt = debt(
            opening = 40_000,
            original = 50_000,
            start = LocalDate.of(2024, 3, 1),
            tracked = LocalDate.of(2026, 3, 15)
        )
        val payment = blankPayment(1, 1, LocalDate.of(2026, 4, 1), 5_000)
        val rows = (replayDebt(debt, listOf(payment)) as ReplayOutcome.Ok).rows
        val beginning = balanceBefore(debt, rows, LocalDate.of(2026, 1, 1))
        assertTrue(beginning is BalanceAt.Unknown)
        val after = balanceBefore(debt, rows, LocalDate.of(2026, 5, 1))
        assertEquals(35_000L, (after as BalanceAt.Known).minor)
        val totals = position(debt, rows)
        assertEquals(10_000L, totals.estimatedPreTrackingPrincipalMinor)
        assertEquals(5_000L, totals.principalRepaidMinor)
    }

    @Test
    fun avalancheCostsLessInterestThanSnowballWhenRatesDiffer() {
        val high = PlanDebt(1, "Card", 100_000, 2_000, 1_000, null, Priority.MEDIUM)
        val low = PlanDebt(2, "Family", 20_000, 0, 1_000, today.plusMonths(1), Priority.HIGH)
        val start = YearMonth.of(2026, 10)
        val avalanche = simulate(listOf(high, low), 5_000, RepaymentStrategy.AVALANCHE, RepaymentStrategy.DUE_DATE, start)
        val snowball = simulate(listOf(high, low), 5_000, RepaymentStrategy.SNOWBALL, RepaymentStrategy.DUE_DATE, start)
        assertTrue(avalanche.feasible && snowball.feasible)
        assertTrue(avalanche.totalInterestMinor < snowball.totalInterestMinor)
        val short = simulate(listOf(high, low), 1_000, RepaymentStrategy.AVALANCHE, RepaymentStrategy.DUE_DATE, start)
        assertFalse(short.feasible)
        assertNull(short.debtFreeDate)
        val report = briefing(listOf(high, low), 5_000, RepaymentStrategy.DUE_DATE, start) { "£$it" }
        assertTrue(report.narrative.contains("less interest"))
        assertTrue(report.narrative.contains("does not choose"))
    }

    @Test
    fun interestFreeBriefingDoesNotPretendAvalancheSavesInterest() {
        val debts = listOf(
            PlanDebt(1, "Friend", 8_000, 0, 1_000, today.plusDays(20), Priority.LOW),
            PlanDebt(2, "Family", 30_000, 0, 1_000, today.plusDays(40), Priority.URGENT)
        )
        val report = briefing(debts, 3_000, RepaymentStrategy.PRIORITY, YearMonth.from(today)) { "£$it" }
        assertTrue(report.narrative.contains("interest-free"))
        val byPriority = simulate(debts, 3_000, RepaymentStrategy.PRIORITY, RepaymentStrategy.PRIORITY, YearMonth.from(today))
        val byBalance = simulate(debts, 3_000, RepaymentStrategy.SMALLEST_BALANCE, RepaymentStrategy.SMALLEST_BALANCE, YearMonth.from(today))
        assertEquals(0L, byPriority.totalInterestMinor)
        assertEquals(0L, byBalance.totalInterestMinor)
        assertEquals("Family", byPriority.schedule.first().extraTarget)
        assertEquals("Friend", byBalance.schedule.first().extraTarget)
    }

    @Test
    fun minimumThatDoesNotCoverInterestDoesNotInventADate() {
        val debt = PlanDebt(1, "Card", 100_000, 3_000, 100, null, Priority.HIGH)
        val result = simulate(listOf(debt), 100, RepaymentStrategy.AVALANCHE, RepaymentStrategy.DUE_DATE, october, maxMonths = 24)
        assertFalse(result.feasible)
        assertNull(result.debtFreeDate)
    }

    @Test
    fun incompleteYearSeparatesActualAndProjected() {
        val snapshot = FinanceSnapshot(
            incomes = listOf(
                income(1, 100_000, LocalDate.of(2026, 1, 15), IncomeStatus.RECEIVED),
                income(2, 100_000, LocalDate.of(2026, 11, 15), IncomeStatus.EXPECTED)
            ),
            expenses = listOf(expense(1, 40_000, "Rent and housing", ExpenseStatus.PAID, date = LocalDate.of(2026, 1, 2))),
            bills = listOf(
                BillRecord(
                    id = 1, title = "Rent", amountMinor = 40_000, paidAmountMinor = 0,
                    dueDate = LocalDate.of(2026, 12, 1), frequency = Frequency.MONTHLY,
                    status = BillStatus.UPCOMING, debtId = null, categoryName = "Rent and housing",
                    categoryIsDebt = false, paymentMethod = PaymentMethod.BANK_TRANSFER,
                    seriesId = null, reminderDays = 2, linkedExpenseId = null, linkedRepaymentId = null,
                    notes = "", isSample = false
                )
            )
        )
        val year = yearSummary(snapshot, 2026, today)
        assertTrue(year.incomplete)
        assertEquals(100_000L, year.incomeReceivedMinor)
        assertEquals(100_000L, year.incomeExpectedUnreceivedMinor)
        assertEquals(40_000L, year.livingExpensesPaidMinor)
        assertEquals(40_000L, year.livingProjectedRemainingMinor)
        assertEquals(60_000L, year.cashFlowMinor)
        val january = year.months.first { it.month.monthValue == 1 }
        val december = year.months.first { it.month.monthValue == 12 }
        assertTrue(january.actualOnly)
        assertFalse(december.actualOnly)
        assertEquals(january, year.bestCashFlow)
    }

    @Test
    fun budgetsAlertAtEightyAndOneHundred() {
        val snapshot = FinanceSnapshot(
            expenses = listOf(
                expense(1, 8_000, "Groceries", ExpenseStatus.PAID),
                expense(2, 5_000, "Entertainment", ExpenseStatus.PAID)
            ),
            budgets = listOf(
                BudgetRecord(1, 2026, 10, 10_000, "Groceries", false),
                BudgetRecord(2, 2026, 10, 5_000, "Entertainment", false),
                BudgetRecord(3, 2026, 10, 4_000, null, true)
            ),
            ledger = listOf(paymentRow(cash = 4_000, principal = 4_000, interest = 0))
        )
        val rows = budgetPerformance(snapshot, october)
        assertEquals(BudgetAlert.NEAR, rows.first { it.categoryName == "Groceries" }.alert)
        assertEquals(BudgetAlert.OVER, rows.first { it.categoryName == "Entertainment" }.alert)
        assertEquals(BudgetAlert.OVER, rows.first { it.debtBudget }.alert)
        val under = budgetPerformance(
            snapshot.copy(expenses = listOf(expense(1, 7_900, "Groceries", ExpenseStatus.PAID))),
            october
        )
        assertEquals(BudgetAlert.OK, under.first { it.categoryName == "Groceries" }.alert)
    }

    @Test
    fun markingABillPaidTwiceDoesNotDuplicateAndDebtBillsAreNotExpenses() {
        val rent = bill(id = 1, title = "Rent", amount = 60_000, debtId = null)
        val state = BillingState(rent, emptyList(), null, emptyList())
        val first = planBillChange(state, BillStatus.PAID, null, today, null) as BillingOutcome.Ready
        val expenseId = (first.operations.filterIsInstance<BookOp.UpsertExpense>().single()).expense.id
        val paidBill = first.operations.filterIsInstance<BookOp.UpdateBill>().single().bill
        val second = planBillChange(
            BillingState(paidBill, listOf((first.operations.filterIsInstance<BookOp.UpsertExpense>().single()).expense), null, emptyList()),
            BillStatus.PAID, null, today, null
        ) as BillingOutcome.Ready
        val again = second.operations.filterIsInstance<BookOp.UpsertExpense>().single()
        assertEquals(expenseId, again.expense.id)

        val card = debt(opening = 90_000, rate = 0)
        val instalment = bill(id = 2, title = "Card", amount = 4_000, debtId = card.id, categoryIsDebt = true)
        val debtPay = planBillChange(BillingState(instalment, emptyList(), card, emptyList()), BillStatus.PAID, null, today, null) as BillingOutcome.Ready
        assertTrue(debtPay.operations.none { it is BookOp.UpsertExpense })
        val ledger = debtPay.operations.filterIsInstance<BookOp.ReplaceDebtLedger>().single().rows
        assertEquals(4_000L, ledger.single().cashMinor)
        assertEquals(86_000L, ledger.single().balanceAfterMinor)

        val linkedBill = debtPay.operations.filterIsInstance<BookOp.UpdateBill>().single().bill
        val cancelled = planBillChange(
            BillingState(linkedBill, emptyList(), card, ledger),
            BillStatus.CANCELLED, null, today, null
        ) as BillingOutcome.Ready
        val restored = cancelled.operations.filterIsInstance<BookOp.ReplaceDebtLedger>().single().rows
        assertTrue(restored.isEmpty())
        val living = monthFigures(
            FinanceSnapshot(ledger = ledger, expenses = emptyList()),
            october,
            today
        )
        assertEquals(0L, living.livingExpensesPaidMinor)
        assertEquals(4_000L, living.debtRepaymentsPaidMinor)
    }

    @Test
    fun affordabilityDoesNotTreatSavingsOrExpectedIncomeAsSpareCash() {
        val snapshot = FinanceSnapshot(
            incomes = listOf(
                income(1, 200_000, today, IncomeStatus.RECEIVED),
                income(2, 80_000, today, IncomeStatus.EXPECTED)
            ),
            expenses = listOf(expense(1, 90_000, "Rent and housing", ExpenseStatus.PAID)),
            ledger = listOf(paymentRow(30_000, 30_000, 0)),
            bills = listOf(bill(1, "Electricity", 20_000, null, due = today.plusDays(3))),
            goals = listOf(SavingsGoalRecord(1, "Emergency", 100_000, true, false)),
            savings = listOf(SavingsRecord(1, 1, 40_000, today, "", false))
        )
        val afford = debtAffordability(snapshot, october, today, unallocatedCashMinor = null)
        assertEquals(80_000L, afford.cashFlowMinor)
        assertEquals(20_000L, afford.upcomingBillsMinor)
        assertEquals(60_000L, afford.surplusAfterBillsMinor)
        assertEquals(60_000L, afford.emergencyGapMinor)
        assertEquals(60_000L, afford.suggestedExtraMinor)
        val limited = debtAffordability(snapshot, october, today, 10_000)
        assertEquals(10_000L, limited.suggestedExtraMinor)
        assertTrue(limited.limitedByUnallocatedCash)
    }

    @Test
    fun assistantUsesRecordedFiguresAndSampleFlag() {
        val snapshot = FinanceSnapshot(
            incomes = listOf(
                income(1, 200_000, today, IncomeStatus.RECEIVED, sample = true),
                income(2, 50_000, today, IncomeStatus.EXPECTED, sample = true)
            ),
            expenses = listOf(expense(1, 90_000, "Rent and housing", ExpenseStatus.PAID, sample = true)),
            ledger = listOf(paymentRow(30_000, 28_000, 2_000, sample = true))
        )
        val assistant = FinancialAssistant { minor -> formatPounds(minor) }
        val context = AssistantContext(today, "GBP", java.util.Locale.UK, snapshot, null, null, includesSample = true)
        val earned = assistant.answer("How much money did I earn this month?", context)
        assertEquals(200_000L, earned.figures.first { it.label == "Income received" }.amountMinor)
        assertTrue(earned.summary.contains(formatPounds(200_000)))
        assertTrue(earned.assumptions.any { it.contains("sample") })
        val spent = assistant.answer("How much did I spend this year?", context)
        assertEquals(90_000L, spent.figures.first { it.label == "Living expenses" }.amountMinor)
        assertEquals(30_000L, spent.figures.first { it.label == "Debt repayments" }.amountMinor)
    }

    @Test
    fun extraPaymentScenarioChangesTheEstimate() {
        val card = debt(id = 1, name = "Card", opening = 50_000, rate = 1200, minimum = 2_000)
        val snapshot = FinanceSnapshot(debts = listOf(card))
        val assistant = FinancialAssistant { minor -> formatPounds(minor) }
        val context = AssistantContext(today, "GBP", java.util.Locale.UK, snapshot, 100_000, 2_000, false)
        val answer = assistant.answer("What will happen if I repay an extra £100 every month?", context)
        assertTrue(answer.summary.contains(formatPounds(10_000)))
        assertTrue(answer.assumptions.any { it.contains("APR / 12") })
        val purchase = assistant.answer("Can I afford a £40 purchase?", context)
        assertTrue(purchase.summary.contains(formatPounds(4_000)))
    }

    @Test
    fun schedulesKeepMonthLengthsAndLeapDays() {
        val dates = occurrenceDates(LocalDate.of(2026, 1, 31), LocalDate.of(2026, 4, 30), Frequency.MONTHLY)
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 28),
                LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 4, 30)
            ),
            dates
        )
        val leaps = occurrenceDates(LocalDate.of(2024, 2, 29), LocalDate.of(2028, 2, 29), Frequency.YEARLY)
        assertEquals(LocalDate.of(2024, 2, 29), leaps.first())
        assertEquals(LocalDate.of(2025, 2, 28), leaps[1])
        assertEquals(LocalDate.of(2028, 2, 29), leaps.last())
        val weeks = occurrenceDates(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), Frequency.WEEKLY)
        assertEquals(5, weeks.size)
    }

    @Test
    fun adjustmentSetsBalanceWithoutCountingAsCash() {
        val debt = debt(opening = 20_000, rate = 0)
        val adjustment = blankAdjustment(1, 1, today, 12_000, "Statement balance")
        val outcome = replayDebt(debt, listOf(adjustment)) as ReplayOutcome.Ok
        assertEquals(12_000L, outcome.finalBalance)
        assertEquals(0L, outcome.rows.single().cashMinor)
        val month = monthFigures(FinanceSnapshot(ledger = outcome.rows), october, today)
        assertEquals(0L, month.debtRepaymentsPaidMinor)
    }

    @Test
    fun comparisonAndSearchUseTheSameRules() {
        val snapshot = FinanceSnapshot(
            incomes = listOf(
                income(1, 100_000, LocalDate.of(2025, 5, 1), IncomeStatus.RECEIVED),
                income(2, 150_000, LocalDate.of(2026, 5, 1), IncomeStatus.RECEIVED)
            ),
            expenses = listOf(
                expense(1, 20_000, "Groceries", ExpenseStatus.PAID, date = LocalDate.of(2025, 5, 2)),
                expense(2, 35_000, "Groceries", ExpenseStatus.PAID, date = LocalDate.of(2026, 5, 2))
            )
        )
        val comparison = compareYears(snapshot, 2026, 2025, today)
        assertEquals(50_000L, comparison.incomeDeltaMinor)
        assertEquals(15_000L, comparison.expenseDeltaMinor)
        val found = filterExpenses(snapshot.expenses, "groc", YearMonth.of(2026, 5), null, null)
        assertEquals(1, found.size)
    }

    private fun income(
        id: Long,
        amount: Long,
        date: LocalDate,
        status: IncomeStatus,
        sample: Boolean = false
    ) = IncomeRecord(id, "Salary", amount, date, Frequency.MONTHLY, "Monthly salary", status, "", null, sample)

    private fun expense(
        id: Long,
        amount: Long,
        category: String,
        status: ExpenseStatus,
        date: LocalDate = today,
        paid: Long = amount,
        excludes: Boolean = false,
        linkedRepayment: Long? = null,
        sample: Boolean = false
    ) = ExpenseRecord(
        id = id,
        description = category,
        amountMinor = amount,
        paidAmountMinor = paid,
        categoryName = category,
        excludesFromLiving = excludes,
        date = date,
        paymentMethod = PaymentMethod.DEBIT_CARD,
        frequency = Frequency.ONE_TIME,
        status = status,
        notes = "",
        seriesId = null,
        billId = null,
        linkedRepaymentId = linkedRepayment,
        isSample = sample
    )

    private fun debt(
        id: Long = 1,
        name: String = "Card",
        opening: Long = 10_000,
        original: Long = opening,
        rate: Int = 0,
        start: LocalDate = today.minusDays(30),
        tracked: LocalDate = start,
        minimum: Long = 0
    ) = DebtRecord(
        id = id,
        name = name,
        creditor = "Sample creditor",
        type = DebtType.CREDIT_CARD,
        originalMinor = original,
        openingMinor = opening,
        startDate = start,
        trackedFrom = tracked,
        dueDate = null,
        agreedMinor = minimum,
        frequency = Frequency.MONTHLY,
        annualRateBps = rate,
        minimumMinor = minimum,
        priority = Priority.MEDIUM,
        notes = "",
        isSample = false
    )

    private fun paymentRow(cash: Long, principal: Long, interest: Long, sample: Boolean = false) = LedgerRecord(
        id = 1,
        debtId = 1,
        date = today,
        kind = LedgerKind.PAYMENT,
        cashMinor = cash,
        splitMode = SplitMode.EXPLICIT,
        explicitPrincipal = principal,
        explicitInterest = interest,
        excessPolicy = null,
        adjustmentToMinor = null,
        principalMinor = principal,
        interestMinor = interest,
        capitalizedMinor = 0,
        excessMinor = cash - principal - interest,
        balanceAfterMinor = 0,
        billId = null,
        notes = "",
        isSample = sample
    )

    private fun bill(
        id: Long,
        title: String,
        amount: Long,
        debtId: Long?,
        due: LocalDate = today,
        categoryIsDebt: Boolean = false
    ) = BillRecord(
        id = id,
        title = title,
        amountMinor = amount,
        paidAmountMinor = 0,
        dueDate = due,
        frequency = Frequency.MONTHLY,
        status = BillStatus.UPCOMING,
        debtId = debtId,
        categoryName = if (debtId == null) "Electricity and utilities" else "Debt repayments",
        categoryIsDebt = categoryIsDebt,
        paymentMethod = PaymentMethod.BANK_TRANSFER,
        seriesId = null,
        reminderDays = 2,
        linkedExpenseId = null,
        linkedRepaymentId = null,
        notes = "",
        isSample = false
    )

    private fun formatPounds(minor: Long): String {
        val sign = if (minor < 0) "-" else ""
        val abs = kotlin.math.abs(minor)
        return "$sign£${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }
}
