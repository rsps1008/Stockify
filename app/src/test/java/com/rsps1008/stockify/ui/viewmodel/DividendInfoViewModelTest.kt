package com.rsps1008.stockify.ui.viewmodel

import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.stockCacheKey
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionListSnapshot
import com.rsps1008.stockify.ui.screens.TransactionUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DividendInfoViewModelTest {

    @Test
    fun transactionRevisionSignature_changesWhenStockCodeChanges() {
        val original = StockTransaction(
            id = 7,
            stockCode = "2330",
            accountId = 1,
            date = 1_700_000_000_000L,
            recordTime = 1_700_000_000_001L,
            type = "配息",
            cashDividend = 2.0
        )
        val movedToAnotherStock = original.copy(stockCode = "2317")
        val stockKeys = setOf(
            stockCacheKey(StockMarket.TW, "2330"),
            stockCacheKey(StockMarket.TW, "2317")
        )

        assertNotEquals(
            buildTransactionRevisionSignature(listOf(original), stockKeys),
            buildTransactionRevisionSignature(listOf(movedToAnotherStock), stockKeys)
        )
    }

    @Test
    fun taiwanStockRefs_ignoreHomeMarketModeAndRespectAccountAndDate() {
        val snapshot = TransactionListSnapshot(
            stocks = listOf(
                Stock(name = "台積電", code = "2330", market = StockMarket.TW),
                Stock(name = "Apple", code = "AAPL", market = StockMarket.US),
                Stock(name = "聯電", code = "2303", market = StockMarket.TW)
            ),
            transactions = listOf(
                StockTransaction(id = 1, stockCode = "2330", accountId = 1, date = 100L, recordTime = 100L, type = "買進"),
                StockTransaction(id = 2, stockCode = "AAPL", accountId = 1, date = 100L, recordTime = 100L, type = "買進"),
                StockTransaction(id = 3, stockCode = "2303", accountId = 2, date = 100L, recordTime = 100L, type = "買進"),
                StockTransaction(id = 4, stockCode = "2303", accountId = 1, date = 200L, recordTime = 200L, type = "買進")
            )
        )

        assertEquals(
            listOf(TaiwanStockRef("2330", "台積電")),
            buildTaiwanStockRefs(snapshot, accountId = 1, valuationDateMillis = 150L)
        )
        assertEquals(
            listOf(TaiwanStockRef("2330", "台積電"), TaiwanStockRef("2303", "聯電")),
            buildTaiwanStockRefs(snapshot, accountId = 1, valuationDateMillis = 250L)
        )
    }

    @Test
    fun taiwanStockRefs_doNotTreatSameCodeUsTransactionAsTaiwanHolding() {
        val snapshot = TransactionListSnapshot(
            stocks = listOf(
                Stock(name = "台股 ABC", code = "ABC", market = StockMarket.TW),
                Stock(name = "美股 ABC", code = "ABC", market = StockMarket.US)
            ),
            transactions = listOf(
                StockTransaction(
                    id = 1,
                    stockCode = "ABC",
                    market = StockMarket.US,
                    accountId = 1,
                    date = 100L,
                    recordTime = 100L,
                    type = "買進"
                )
            )
        )

        assertEquals(
            emptyList<TaiwanStockRef>(),
            buildTaiwanStockRefs(snapshot, accountId = 1, valuationDateMillis = 150L)
        )
    }

    @Test
    fun taiwanStockRefs_includeFutureTransactionsOnlyWhenEnabled() {
        val snapshot = TransactionListSnapshot(
            stocks = listOf(
                Stock(name = "台積電", code = "2330", market = StockMarket.TW),
                Stock(name = "鴻海", code = "2317", market = StockMarket.TW)
            ),
            transactions = listOf(
                StockTransaction(id = 1, stockCode = "2330", accountId = 1, date = 100L, recordTime = 100L, type = "買進"),
                StockTransaction(id = 2, stockCode = "2317", accountId = 1, date = 200L, recordTime = 200L, type = "配息")
            )
        )

        assertEquals(
            listOf(TaiwanStockRef("2330", "台積電")),
            buildTaiwanStockRefs(snapshot, accountId = 1, valuationDateMillis = 150L, includeFutureTransactions = false)
        )
        assertEquals(
            listOf(TaiwanStockRef("2330", "台積電"), TaiwanStockRef("2317", "鴻海")),
            buildTaiwanStockRefs(snapshot, accountId = 1, valuationDateMillis = 150L, includeFutureTransactions = true)
        )
    }

    @Test
    fun localDividendSummary_respectsIncludeFutureTransactions() {
        val pastCash = TransactionUiState(
            transaction = StockTransaction(
                id = 1,
                stockCode = "2330",
                accountId = 1,
                date = 100L,
                recordTime = 100L,
                type = "配息",
                cashDividend = 2.5
            ),
            stockName = "台積電",
            market = StockMarket.TW
        )
        val futureCash = TransactionUiState(
            transaction = StockTransaction(
                id = 2,
                stockCode = "2330",
                accountId = 1,
                date = 300L,
                recordTime = 300L,
                type = "配息",
                cashDividend = 4.0
            ),
            stockName = "台積電",
            market = StockMarket.TW
        )
        val futureStock = TransactionUiState(
            transaction = StockTransaction(
                id = 3,
                stockCode = "2330",
                accountId = 1,
                date = 300L,
                recordTime = 301L,
                type = "配股",
                stockDividend = 1.0
            ),
            stockName = "台積電",
            market = StockMarket.TW
        )
        val rows = listOf(pastCash, futureCash, futureStock)

        val excluded = buildLocalDividendSummary(rows, valuationDateMillis = 200L, includeFutureTransactions = false)
        assertEquals(2.5, excluded.lastCashDividend!!, 0.0)
        assertEquals(null, excluded.lastStockDividend)

        val included = buildLocalDividendSummary(rows, valuationDateMillis = 200L, includeFutureTransactions = true)
        assertEquals(4.0, included.lastCashDividend!!, 0.0)
        assertEquals(1.0, included.lastStockDividend!!, 0.0)
    }
}
