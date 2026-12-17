package com.rsps1008.stockify

import com.rsps1008.stockify.data.HoldingCalculationSupport
import com.rsps1008.stockify.data.MarginCalculationSupport
import com.rsps1008.stockify.data.ProfitLossBreakdownSupport
import com.rsps1008.stockify.data.ReturnRateCalculator
import com.rsps1008.stockify.data.ShortSellingCalculationSupport
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionDateSupport
import com.rsps1008.stockify.data.TransactionValuationContext
import com.rsps1008.stockify.data.buildStockCashFlowsForXirr
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FutureTransactionsCalculationTest {
    private val taipei = ZoneId.of("Asia/Taipei")

    private fun dayMillis(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(taipei).toInstant().toEpochMilli()

    @Test
    fun longPositionReplayIncludesAllFutureTransactionTypesOnlyWhenCurrentSettingEnabled() {
        val now = dayMillis(2026, 12, 16)
        val pastBuy = StockTransaction(
            id = 1,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 1),
            recordTime = 1L,
            type = "買進",
            buyPrice = 100.0,
            buyShares = 1000.0,
            expense = 100_000.0
        )
        val futureBuy = StockTransaction(
            id = 2,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 20),
            recordTime = 2L,
            type = "買進",
            buyPrice = 110.0,
            buyShares = 500.0,
            expense = 55_000.0
        )
        val futureSell = StockTransaction(
            id = 3,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 21),
            recordTime = 3L,
            type = "賣出",
            sellPrice = 120.0,
            sellShares = 200.0,
            income = 24_000.0
        )
        val futureStockDividend = StockTransaction(
            id = 4,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 22),
            recordTime = 4L,
            type = "配股",
            dividendShares = 100.0
        )
        val futureCashDividend = StockTransaction(
            id = 5,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 23),
            recordTime = 5L,
            type = "配息",
            dividendIncome = 3_000.0,
            income = 3_000.0
        )
        val transactions = listOf(pastBuy, futureBuy, futureSell, futureStockDividend, futureCashDividend)

        val disabledCutoff = TransactionDateSupport.effectiveTransactionCutoffMillis(
            valuationDateMillis = now,
            context = TransactionValuationContext.CURRENT,
            includeFutureTransactions = false
        )
        val disabledSummary = HoldingCalculationSupport.replayLongPosition(transactions, disabledCutoff)
        assertEquals(1_000.0, disabledSummary.shares, 0.0)
        assertEquals(100_000.0, disabledSummary.totalBuyExpense, 0.0)
        assertEquals(0.0, disabledSummary.totalSellIncome, 0.0)
        assertEquals(0.0, disabledSummary.totalDividendIncome, 0.0)

        val enabledCutoff = TransactionDateSupport.effectiveTransactionCutoffMillis(
            valuationDateMillis = now,
            context = TransactionValuationContext.CURRENT,
            includeFutureTransactions = true
        )
        val enabledSummary = HoldingCalculationSupport.replayLongPosition(transactions, enabledCutoff)
        assertEquals(1_400.0, enabledSummary.shares, 0.0)
        assertEquals(155_000.0, enabledSummary.totalBuyExpense, 0.0)
        assertEquals(24_000.0, enabledSummary.totalSellIncome, 0.0)
        assertEquals(3_000.0, enabledSummary.totalDividendIncome, 0.0)

        // Historical valuation remains unaffected even when includeFutureTransactions is true.
        val historicalCutoff = TransactionDateSupport.effectiveTransactionCutoffMillis(
            valuationDateMillis = dayMillis(2026, 12, 20),
            context = TransactionValuationContext.HISTORICAL,
            includeFutureTransactions = true
        )
        val historicalSummary = HoldingCalculationSupport.replayLongPosition(transactions, historicalCutoff)
        assertEquals(1_500.0, historicalSummary.shares, 0.0)
        assertEquals(0.0, historicalSummary.totalSellIncome, 0.0)
    }

    @Test
    fun marginCalculationIncludesFutureTransactionsWithoutOverAccruingPastLots() {
        val now = dayMillis(2026, 12, 16)
        val pastMarginBuy = StockTransaction(
            id = 1,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 6),
            recordTime = 1L,
            type = "融資買進",
            buyPrice = 100.0,
            buyShares = 1000.0,
            expense = 100_000.0,
            marginPrincipal = 60_000.0,
            marginAnnualRate = 6.0,
            marginLotId = "lot-1"
        )
        val futureMarginBuy = StockTransaction(
            id = 2,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 26),
            recordTime = 2L,
            type = "融資買進",
            buyPrice = 100.0,
            buyShares = 1000.0,
            expense = 100_000.0,
            marginPrincipal = 60_000.0,
            marginAnnualRate = 6.0,
            marginLotId = "lot-2"
        )
        val transactions = listOf(pastMarginBuy, futureMarginBuy)

        val withoutFuture = MarginCalculationSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            dayCount = 365,
            transactionCutoffMillis = now
        )
        val withFuture = MarginCalculationSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            dayCount = 365,
            transactionCutoffMillis = Long.MAX_VALUE
        )

        assertEquals(60_000.0, withoutFuture.outstandingPrincipal, 0.0)
        assertEquals(120_000.0, withFuture.outstandingPrincipal, 0.0)
        // Past lot accrues the same 10 days up to `now`; future lot has 0 accrued interest at `now`.
        assertEquals(withoutFuture.accruedInterest, withFuture.accruedInterest, 1e-6)
    }

    @Test
    fun futureMarginRepaymentDoesNotAccrueFutureDaysOfInterest() {
        val now = dayMillis(2026, 12, 16)
        val pastMarginBuy = StockTransaction(
            id = 1,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 6),
            recordTime = 1L,
            type = "融資買進",
            buyPrice = 100.0,
            buyShares = 1000.0,
            expense = 100_000.0,
            marginPrincipal = 60_000.0,
            marginAnnualRate = 6.0,
            marginLotId = "lot-1"
        )
        val futurePartialRepayment = StockTransaction(
            id = 2,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 26),
            recordTime = 2L,
            type = "融資還款",
            marginRepaymentLotId = "lot-1",
            marginRepayment = 30_000.0,
            marginActualInterest = 0.0
        )
        val transactions = listOf(pastMarginBuy, futurePartialRepayment)

        val withoutFuture = MarginCalculationSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            dayCount = 365,
            transactionCutoffMillis = now
        )
        val withFuture = MarginCalculationSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            dayCount = 365,
            transactionCutoffMillis = Long.MAX_VALUE
        )

        assertEquals(30_000.0, withFuture.outstandingPrincipal, 0.0)
        // Interest is accrued only up to `now` (10 days), not up to 12/26 (20 days).
        assertEquals(withoutFuture.accruedInterest, withFuture.accruedInterest, 1e-6)
    }

    @Test
    fun shortSellingAndBreakdownIncludeFutureTransactionsWhenCutoffIsMax() {
        val now = dayMillis(2026, 12, 16)
        val pastShort = StockTransaction(
            id = 1,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 6),
            recordTime = 1L,
            type = "融券賣出",
            sellPrice = 100.0,
            sellShares = 1000.0,
            income = 99_000.0,
            shortBorrowPrincipal = 100_000.0,
            shortBorrowAnnualRate = 0.2,
            shortLotId = "short-1"
        )
        val futureCover = StockTransaction(
            id = 2,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2026, 12, 20),
            recordTime = 2L,
            type = "買券還券",
            buyPrice = 90.0,
            buyShares = 400.0,
            expense = 36_000.0,
            shortCoverLotId = "short-1",
            shortCoverShares = 400.0
        )
        val transactions = listOf(pastShort, futureCover)

        val shortWithoutFuture = ShortSellingCalculationSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            dayCount = 365,
            transactionCutoffMillis = now
        )
        val shortWithFuture = ShortSellingCalculationSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            dayCount = 365,
            transactionCutoffMillis = Long.MAX_VALUE
        )
        assertEquals(1_000.0, shortWithoutFuture.outstandingShares, 0.0)
        assertEquals(600.0, shortWithFuture.outstandingShares, 0.0)

        val breakdownWithoutFuture = ProfitLossBreakdownSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            legacyTotalProfitLoss = 0.0,
            marginSummary = com.rsps1008.stockify.data.MarginSummary(),
            marginDayCount = 365,
            transactionCutoffMillis = now
        )
        val breakdownWithFuture = ProfitLossBreakdownSupport.calculate(
            transactions = transactions,
            valuationDate = now,
            legacyTotalProfitLoss = 0.0,
            marginSummary = com.rsps1008.stockify.data.MarginSummary(),
            marginDayCount = 365,
            transactionCutoffMillis = Long.MAX_VALUE
        )
        assertEquals(0.0, breakdownWithoutFuture.realizedProfitLoss, 0.0)
        // Future cover of 400 shares opened at 99,000 * 0.4 = 39,600 for 36,000,
        // minus 40% of 10-day accrued borrow fee up to `now` (2.1917808...)
        val expectedFeeAllocation = 100_000.0 * 0.2 / 100.0 * 10.0 / 365.0 * 0.4
        assertEquals(3_600.0 - expectedFeeAllocation, breakdownWithFuture.realizedProfitLoss, 1e-6)
    }

    @Test
    fun pureFutureTransactionSameDayAndZeroSpanXirrReturnsNullInsteadOfGuess() {
        val now = dayMillis(2026, 12, 17)
        val futureDate = dayMillis(2026, 12, 25)
        val pureFutureBuy = StockTransaction(
            id = 1,
            stockCode = "2330",
            accountId = 1,
            date = futureDate,
            recordTime = 1L,
            type = "買進",
            buyPrice = 100.0,
            buyShares = 1000.0,
            expense = 100_000.0
        )

        // When includeFutureTransactions is false, no cash flows exist -> null
        val flowsDisabled = buildStockCashFlowsForXirr(
            transactions = listOf(pureFutureBuy),
            currentPrice = 100.0,
            shares = 0.0,
            currentDateMillis = now,
            includeFutureTransactions = false
        )
        assertNull(ReturnRateCalculator.calculateXirrRate(flowsDisabled, zoneId = taipei))

        // When includeFutureTransactions is true, terminal date is max(now, futureDate) = futureDate.
        // Both buy and terminal value are on futureDate (zero day span, net = 0) -> must return null, NOT 0.1!
        val flowsZeroSpan = buildStockCashFlowsForXirr(
            transactions = listOf(pureFutureBuy),
            currentPrice = 100.0,
            shares = 1000.0,
            currentDateMillis = now,
            includeFutureTransactions = true
        )
        assertEquals(2, flowsZeroSpan.size)
        assertEquals(futureDate, flowsZeroSpan[0].dateMillis)
        assertEquals(futureDate, flowsZeroSpan[1].dateMillis)
        assertNull(ReturnRateCalculator.calculateXirrRate(flowsZeroSpan, zoneId = taipei))

        // Multi-day future span (buy on 2026-12-20, sell on 2027-12-20) -> solvable XIRR
        val futureBuy2 = pureFutureBuy.copy(date = dayMillis(2026, 12, 20), recordTime = 1L)
        val futureSell2 = StockTransaction(
            id = 2,
            stockCode = "2330",
            accountId = 1,
            date = dayMillis(2027, 12, 20),
            recordTime = 2L,
            type = "賣出",
            sellPrice = 110.0,
            sellShares = 1000.0,
            income = 110_000.0
        )
        val flowsMultiDay = buildStockCashFlowsForXirr(
            transactions = listOf(futureBuy2, futureSell2),
            currentPrice = 110.0,
            shares = 0.0,
            currentDateMillis = now,
            includeFutureTransactions = true
        )
        assertEquals(0.10, ReturnRateCalculator.calculateXirrRate(flowsMultiDay, zoneId = taipei)!!, 1e-3)
    }
}
