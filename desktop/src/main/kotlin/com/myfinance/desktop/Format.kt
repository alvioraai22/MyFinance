package com.myfinance.desktop

import com.myfinance.core.BillStatus
import com.myfinance.core.DebtType
import com.myfinance.core.ExpenseStatus
import com.myfinance.core.Frequency
import com.myfinance.core.IncomeStatus
import com.myfinance.core.Money
import com.myfinance.core.PaymentMethod
import com.myfinance.core.Priority
import com.myfinance.core.RepaymentStrategy
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

fun parseDate(text: String): LocalDate? =
    text.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

fun currencyLocale(code: String): Locale = when (code) {
    "USD" -> Locale.US
    "EUR" -> Locale.GERMANY
    else -> Locale.UK
}

fun formatMoney(minor: Long, currencyCode: String): String =
    Money.format(minor, currencyCode, currencyLocale(currencyCode))

private val prettyDate = DateTimeFormatter.ofPattern("d MMM yyyy")

fun LocalDate.pretty(): String = format(prettyDate)

fun Frequency.label(): String = when (this) {
    Frequency.ONE_TIME -> "One time"
    Frequency.WEEKLY -> "Weekly"
    Frequency.MONTHLY -> "Monthly"
    Frequency.YEARLY -> "Yearly"
}

fun IncomeStatus.label(): String = when (this) {
    IncomeStatus.EXPECTED -> "Expected"
    IncomeStatus.RECEIVED -> "Received"
}

fun ExpenseStatus.label(): String = when (this) {
    ExpenseStatus.PAID -> "Paid"
    ExpenseStatus.UNPAID -> "Unpaid"
    ExpenseStatus.PARTIAL -> "Partial"
    ExpenseStatus.POSTPONED -> "Postponed"
    ExpenseStatus.CANCELLED -> "Cancelled"
}

fun BillStatus.label(): String = when (this) {
    BillStatus.UPCOMING -> "Upcoming"
    BillStatus.PAID -> "Paid"
    BillStatus.PARTIAL -> "Partial"
    BillStatus.POSTPONED -> "Postponed"
    BillStatus.CANCELLED -> "Cancelled"
}

fun PaymentMethod.label(): String = when (this) {
    PaymentMethod.CASH -> "Cash"
    PaymentMethod.DEBIT_CARD -> "Debit card"
    PaymentMethod.CREDIT_CARD -> "Credit card"
    PaymentMethod.BANK_TRANSFER -> "Bank transfer"
    PaymentMethod.OTHER -> "Other"
}

fun DebtType.label(): String = when (this) {
    DebtType.FRIEND -> "Friend"
    DebtType.FAMILY -> "Family"
    DebtType.PERSONAL_LOAN -> "Personal loan"
    DebtType.CREDIT_CARD -> "Credit card"
    DebtType.EDUCATION -> "Education"
    DebtType.BNPL -> "Buy now, pay later"
    DebtType.OTHER -> "Other"
}

fun Priority.label(): String = when (this) {
    Priority.URGENT -> "Urgent"
    Priority.HIGH -> "High"
    Priority.MEDIUM -> "Medium"
    Priority.LOW -> "Low"
}

fun RepaymentStrategy.label(): String = when (this) {
    RepaymentStrategy.AVALANCHE -> "Avalanche"
    RepaymentStrategy.SNOWBALL -> "Snowball"
    RepaymentStrategy.DUE_DATE -> "Due date"
    RepaymentStrategy.PRIORITY -> "Priority"
    RepaymentStrategy.SMALLEST_BALANCE -> "Smallest balance"
}
