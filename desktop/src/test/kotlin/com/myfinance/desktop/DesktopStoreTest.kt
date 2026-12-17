package com.myfinance.desktop

import com.myfinance.core.DebtType
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.Frequency
import com.myfinance.core.IncomeStatus
import com.myfinance.core.PaymentMethod
import com.myfinance.core.Priority
import com.myfinance.core.monthFigures
import com.myfinance.core.position
import java.nio.file.Files
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopStoreTest {
    @Test
    fun sampleMonthUsesRecordedCashFlow() {
        val directory = Files.createTempDirectory("myfinance-sample")
        DesktopStore.open(directory.resolve("books.db").toFile()).use { store ->
            val today = LocalDate.of(2026, 10, 27)
            store.loadSample(today)
            val snapshot = store.snapshot()
            val october = monthFigures(snapshot, YearMonth.of(2026, 10), today)
            assertEquals(235_000, october.incomeReceivedMinor)
            assertEquals(15_000, october.incomeExpectedMinor)
            assertEquals(98_500, october.livingExpensesPaidMinor)
            assertEquals(9_000, october.debtRepaymentsPaidMinor)
            assertEquals(127_500, october.cashFlowMinor)

            val family = snapshot.debts.first { it.name == "Sample family loan" }
            val familyPosition = position(family, snapshot.ledger)
            assertNull(familyPosition.error)
            assertEquals(35_000, familyPosition.outstandingMinor)

            val card = snapshot.debts.first { it.name == "Sample credit card" }
            val cardPosition = position(card, snapshot.ledger)
            assertNull(cardPosition.error)
            assertEquals(4_000, cardPosition.trackedCashMinor)
            assertTrue(cardPosition.outstandingMinor < card.openingMinor)
            assertEquals(card.openingMinor - cardPosition.principalRepaidMinor, cardPosition.outstandingMinor)
            assertTrue(snapshot.hasSampleData())

            store.removeSample()
            assertTrue(store.snapshot().incomes.isEmpty())
            assertTrue(store.snapshot().debts.isEmpty())
        }
    }

    @Test
    fun ownRecordsRoundTripAndDebtCategoryIsRejected() {
        val directory = Files.createTempDirectory("myfinance-own")
        DesktopStore.open(directory.resolve("books.db").toFile()).use { store ->
            val today = LocalDate.of(2026, 10, 27)
            assertNull(
                store.saveIncome(
                    0, "Pay", 100_00, LocalDate.of(2026, 10, 1), Frequency.ONE_TIME,
                    "Monthly salary", IncomeStatus.RECEIVED, "", null, false
                )
            )
            assertNull(
                store.saveExpense(
                    0, "Lunch", 12_50, LocalDate.of(2026, 10, 2), "Food and restaurants",
                    PaymentMethod.CASH, Frequency.ONE_TIME, ExpenseStatus.PAID, null, "", null, false
                )
            )
            val rejected = store.saveExpense(
                0, "Card", 10_00, today, "Debt repayments", PaymentMethod.BANK_TRANSFER,
                Frequency.ONE_TIME, ExpenseStatus.PAID, null, "", null, false
            )
            assertNotNull(rejected)
            val figures = monthFigures(store.snapshot(), YearMonth.of(2026, 10), today)
            assertEquals(100_00, figures.incomeReceivedMinor)
            assertEquals(12_50, figures.livingExpensesPaidMinor)
            assertEquals(87_50, figures.cashFlowMinor)

            val saved = store.saveDebt(
                com.myfinance.core.DebtRecord(
                    id = 0, name = "Loan", creditor = "Bank", type = DebtType.PERSONAL_LOAN,
                    originalMinor = 10_000, openingMinor = 10_000, startDate = today, trackedFrom = today,
                    dueDate = null, agreedMinor = 0, frequency = Frequency.MONTHLY, annualRateBps = 0,
                    minimumMinor = 0, priority = Priority.MEDIUM, notes = "", isSample = false
                )
            )
            assertNull(saved.error)
            val result = store.saveRepayment(0, saved.id!!, today, 2_500, null, null, "", emptyMap())
            assertTrue(result is RepaymentResult.Saved)
            val debt = store.snapshot().debts.first()
            assertEquals(7_500, position(debt, store.snapshot().ledger).outstandingMinor)

            store.saveSettings(store.readSettings().copy(currencyCode = "USD", theme = ThemeMode.DARK))
            assertEquals("USD", store.readSettings().currencyCode)
            assertEquals(ThemeMode.DARK, store.readSettings().theme)
        }
    }
}
