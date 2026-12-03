package com.rsps1008.stockify

import com.rsps1008.stockify.data.CsvService
import com.rsps1008.stockify.data.HistoricalLongPositionTimeline
import com.rsps1008.stockify.data.HistoricalTransactionCashFlowTimeline
import com.rsps1008.stockify.data.HoldingCalculationSupport
import com.rsps1008.stockify.data.MarginSummary
import com.rsps1008.stockify.data.ProfitLossBreakdownSupport
import com.rsps1008.stockify.data.ShortSellingCalculationSupport
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.StockTransferException
import com.rsps1008.stockify.data.TransactionValidationSupport
import com.rsps1008.stockify.data.TransactionWithStock
import com.rsps1008.stockify.data.assignProvisionalImportIds
import com.rsps1008.stockify.data.buildStockTransferPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId

class StockRecordTransferTest {
    @Test
    fun preservesHistoricalSplitsAndCostsAndPoolsCostForLaterSales() {
        val source = listOf(buy(1, 1, 200.0, 40.0), sale(3, 1, 1, 100.0, 50.0), split(4, 1, 2, 100.0))
        val target = listOf(buy(2, 2, 200.0, 70.0), split(5, 2, 2, 200.0))
        val plan = buildStockTransferPlan(source, target, 2, day(3), day(3) + 1)
        assertEquals(source.map { it.id }, plan.updated.map { it.id })

        val history = HistoricalLongPositionTimeline(plan.combined)
        assertEquals(300.0, history.advanceTo(day(1)).shares, 0.0)
        assertEquals(600.0, history.advanceTo(day(2)).shares, 0.0)
        assertEquals(600.0, history.advanceTo(day(3)).shares, 0.0)
        assertEquals(1_000.0, breakdown(plan.combined, 3).realizedProfitLoss, 0.0)
        assertEquals(18_000.0, breakdown(plan.combined, 3).unrealizedCost, 0.0)

        val after = plan.combined + sale(50, 2, 4, 100.0, 45.0)
        assertNull(HoldingCalculationSupport.validateLongPositionBalances(after))
        assertEquals(2_500.0, breakdown(after, 4).realizedProfitLoss, 0.0)
        assertEquals(15_000.0, breakdown(after, 4).unrealizedCost, 0.0)
        assertEquals(
            HistoricalTransactionCashFlowTimeline(source + target).cashFlowsAt(day(3)),
            HistoricalTransactionCashFlowTimeline(plan.combined).cashFlowsAt(day(3))
        )
    }

    @Test
    fun shortLotsWithTheSameIdKeepTheirOwnSplitsAndReferences() {
        val source = listOf(short(1, 1), split(3, 1, 1), cover(4, 1, 2, 50.0))
        val target = listOf(short(2, 2))
        val plan = buildStockTransferPlan(source, target, 2, day(3), day(3))
        val opening = plan.updated.first()
        assertNotEquals("shared", opening.shortLotId)
        assertEquals(opening.shortLotId, plan.updated.last().shortCoverLotId)
        assertEquals(250.0, ShortSellingCalculationSupport.calculate(plan.combined, day(3)).outstandingShares, 0.0)
        val shortOnlyCosts = breakdown(plan.combined, 3)
        assertEquals(17_500.0, shortOnlyCosts.unrealizedCost, 0.0)
        assertEquals(0.0, shortOnlyCosts.remainingLongCost, 0.0)
        val laterSplit = plan.combined + split(6, 2, 4)
        assertEquals(500.0, ShortSellingCalculationSupport.calculate(laterSplit, day(4)).outstandingShares, 0.0)
        assertEquals(
            ShortSellingCalculationSupport.buildXirrCashFlows(source + target, day(3), 100.0),
            ShortSellingCalculationSupport.buildXirrCashFlows(plan.combined, day(3), 100.0)
        )
    }

    @Test
    fun repeatedTransferPreservesNestedHistoryThroughCsvRoundTrip() {
        val first = buildStockTransferPlan(listOf(buy(1, 1, 100.0, 40.0)), listOf(buy(2, 2, 200.0, 70.0)), 2, day(1), day(1))
        val second = buildStockTransferPlan(
            first.combined.map { if (it.id == Int.MAX_VALUE) it.copy(id = 3) else it },
            listOf(buy(4, 3, 50.0, 100.0)), 3, day(2), day(2)
        )
        val ordered = HoldingCalculationSupport.transactionsAtOrBefore(second.combined, day(3))
        val csv = CsvService()
        val bytes = ByteArrayOutputStream().apply {
            csv.export(ordered.map { TransactionWithStock(it, Stock(name = "台積電", code = "2330")) }, this)
        }.toByteArray()
        val restored = assignProvisionalImportIds(0, csv.import(bytes.inputStream()).map { it.transaction })
        assertEquals(2, restored.count { it.type == "帳戶合併" })
        restored.forEach { assertNull(TransactionValidationSupport.validateForWrite(it)) }
        assertNull(HoldingCalculationSupport.validateLongPositionBalances(restored))
        assertEquals(350.0, HoldingCalculationSupport.replayLongPosition(restored, day(3)).shares, 0.0)
        assertEquals(23_000.0, breakdown(restored, 3).unrealizedCost, 0.0)
        assertThrows(StockTransferException::class.java) {
            buildStockTransferPlan(restored.filterNot { it.type == "帳戶合併" }, emptyList(), 4, day(3), day(3))
        }
    }

    @Test
    fun rejectsFutureCompanyActionThatNoLongerMatchesTheCombinedPosition() {
        val source = listOf(buy(1, 1, 100.0, 40.0), split(3, 1, 4, 100.0))
        assertThrows(StockTransferException::class.java) {
            buildStockTransferPlan(source, listOf(buy(2, 2, 200.0, 70.0)), 2, day(2), day(2))
        }
        val move = buildStockTransferPlan(source, emptyList(), 2, day(2), day(2))
        assertNull(move.marker)
        assertEquals(source.map { it.copy(accountId = 2) }, move.updated)
    }

    @Test
    fun normalizesLegacyRowsBeforeReplayAndCanonicalizesTheRowsBeingMerged() {
        val source = listOf(
            buy(1, 1, 100.0, 40.0).copy(stockCode = " aapl ", market = ""),
            sale(2, 1, 1, 50.0, 60.0).copy(stockCode = "AAPL", market = "US")
        )
        val target = listOf(buy(3, 2, 50.0, 70.0).copy(stockCode = "aapl", market = " us "))
        val plan = buildStockTransferPlan(source, target, 2, day(2), day(2))

        assertEquals(setOf(1, 2, 3), plan.updated.map { it.id }.toSet())
        assertEquals(setOf("AAPL"), plan.combined.map { it.stockCode }.toSet())
        assertEquals(setOf("US"), plan.combined.map { it.market }.toSet())
        assertEquals(100.0, HoldingCalculationSupport.replayLongPosition(plan.combined, day(2)).shares, 0.0)
        assertEquals(5_500.0, breakdown(plan.combined, 2).remainingLongCost, 0.0)
    }

    private fun breakdown(rows: List<StockTransaction>, atDay: Int) =
        ProfitLossBreakdownSupport.calculate(rows, day(atDay), 0.0, MarginSummary(), 365)

    private fun day(offset: Int): Long =
        LocalDate.of(2026, 8, 1).plusDays(offset.toLong()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun row(id: Int, account: Int, offset: Int, type: String) =
        StockTransaction(id = id, stockCode = "2330", accountId = account, date = day(offset), recordTime = day(offset), type = type)

    private fun buy(id: Int, account: Int, shares: Double, price: Double) =
        row(id, account, 0, "買進").copy(buyShares = shares, buyPrice = price, expense = shares * price)

    private fun sale(id: Int, account: Int, offset: Int, shares: Double, price: Double) =
        row(id, account, offset, "賣出").copy(sellShares = shares, sellPrice = price, income = shares * price)

    private fun split(id: Int, account: Int, offset: Int, before: Double = 0.0) =
        row(id, account, offset, "分割").copy(stockSplitRatio = 2.0, sharesBeforeSplit = before, sharesAfterSplit = before * 2.0)

    private fun short(id: Int, account: Int) =
        row(id, account, 0, "融券賣出").copy(
            shortLotId = "shared", sellPrice = 100.0, sellShares = 100.0, shortBorrowPrincipal = 10_000.0, income = 10_000.0
        )

    private fun cover(id: Int, account: Int, offset: Int, shares: Double) =
        row(id, account, offset, "買券還券").copy(
            buyPrice = 100.0, buyShares = shares, expense = 100.0 * shares, shortCoverShares = shares, shortCoverLotId = "shared"
        )
}
