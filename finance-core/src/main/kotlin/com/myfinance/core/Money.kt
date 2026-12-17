package com.myfinance.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/**
 * Money is stored as integer minor units (pence, cents). Two decimal places.
 * Rates use basis points: 19.99% is 1999.
 */
object Money {
    fun format(minor: Long, currencyCode: String, locale: Locale): String {
        val amount = BigDecimal.valueOf(minor, 2)
        val format = NumberFormat.getCurrencyInstance(locale)
        val currency = try {
            Currency.getInstance(currencyCode)
        } catch (_: IllegalArgumentException) {
            Currency.getInstance("GBP")
        }
        format.currency = currency
        format.minimumFractionDigits = 2
        format.maximumFractionDigits = 2
        return format.format(amount)
    }

    fun parse(input: String): Long? {
        var text = input.trim()
        if (text.isEmpty()) return null
        text = text.replace(" ", "")
            .replace("\u00a0", "")
            .replace("£", "")
            .replace("€", "")
            .replace("$", "")
        if (text.startsWith("+")) text = text.substring(1)
        if (text.startsWith("-")) return null
        if (text.count { it == '.' } > 1) return null
        text = when {
            text.contains('.') && text.contains(',') -> text.replace(",", "")
            text.contains(',') && !text.contains('.') -> {
                val decimals = text.length - text.lastIndexOf(',') - 1
                if (decimals in 1..2) text.replace(",", ".") else text.replace(",", "")
            }
            else -> text.replace(",", "")
        }
        val decimal = try {
            BigDecimal(text)
        } catch (_: NumberFormatException) {
            return null
        }
        if (decimal.scale() > 2 || decimal.signum() < 0) return null
        return try {
            decimal.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun parsePercentToBps(input: String): Int? {
        val text = input.trim().removeSuffix("%").trim()
        if (text.isEmpty()) return 0
        val decimal = try {
            BigDecimal(text)
        } catch (_: NumberFormatException) {
            return null
        }
        if (decimal.scale() > 2 || decimal.signum() < 0) return null
        if (decimal > BigDecimal("100")) return null
        return try {
            decimal.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).intValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun formatBps(bps: Int): String {
        val text = BigDecimal.valueOf(bps.toLong(), 2).stripTrailingZeros().toPlainString()
        return "$text%"
    }

    /** Simple interest for [days] using actual/365, rounded half-even to minor units. */
    fun accruedInterest(balanceMinor: Long, annualRateBps: Int, days: Long): Long {
        if (balanceMinor <= 0 || annualRateBps <= 0 || days <= 0) return 0
        return BigDecimal.valueOf(balanceMinor)
            .multiply(BigDecimal.valueOf(annualRateBps.toLong()))
            .multiply(BigDecimal.valueOf(days))
            .divide(BigDecimal.valueOf(3_650_000L), 0, RoundingMode.HALF_EVEN)
            .longValueExact()
    }

    /** One month of simple interest at APR/12, rounded half-even. Used only for forecasts. */
    fun monthlyInterest(balanceMinor: Long, annualRateBps: Int): Long {
        if (balanceMinor <= 0 || annualRateBps <= 0) return 0
        return BigDecimal.valueOf(balanceMinor)
            .multiply(BigDecimal.valueOf(annualRateBps.toLong()))
            .divide(BigDecimal.valueOf(120_000L), 0, RoundingMode.HALF_EVEN)
            .longValueExact()
    }

    fun monthlyEquivalent(amountMinor: Long, frequency: Frequency): Long {
        if (amountMinor <= 0) return 0
        val (numerator, denominator) = when (frequency) {
            Frequency.WEEKLY -> 52L to 12L
            Frequency.MONTHLY, Frequency.ONE_TIME -> 1L to 1L
            Frequency.YEARLY -> 1L to 12L
        }
        return BigDecimal.valueOf(amountMinor)
            .multiply(BigDecimal.valueOf(numerator))
            .divide(BigDecimal.valueOf(denominator), 0, RoundingMode.HALF_EVEN)
            .longValueExact()
    }
}
