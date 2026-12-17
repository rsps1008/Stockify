package com.rsps1008.stockify.ui.viewmodel

import com.rsps1008.stockify.data.SettingsDataStore
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockDao
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.StockRepository
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionListRepository
import com.rsps1008.stockify.data.TransactionListSnapshot
import com.rsps1008.stockify.data.dividend.DividendResult
import com.rsps1008.stockify.data.dividend.YahooDividendRepository
import com.rsps1008.stockify.data.dividend.YahooDividendSummary
import com.rsps1008.stockify.data.stockCacheKey
import com.rsps1008.stockify.ui.screens.HoldingInfo
import com.rsps1008.stockify.ui.screens.HoldingsUiState
import com.rsps1008.stockify.ui.screens.TransactionUiState
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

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

    @Test
    fun dateRolloverUpdatesTaiwanStocksAndRefreshesStaleCacheWithoutSameDayDuplicates() = runBlocking {
        val taipei = ZoneId.of("Asia/Taipei")
        val day1Millis = LocalDate.of(2026, 12, 16).atStartOfDay(taipei).toInstant().toEpochMilli() + 3_600_000L
        val day2Millis = LocalDate.of(2026, 12, 17).atStartOfDay(taipei).toInstant().toEpochMilli() + 3_600_000L
        val day2StartMillis = LocalDate.of(2026, 12, 17).atStartOfDay(taipei).toInstant().toEpochMilli()

        var currentDateString = "2026/12/16"
        var currentNowMillis = day1Millis
        val clockFlow = MutableStateFlow(day1Millis)
        val yahooCalls = AtomicInteger(0)

        val tx1 = StockTransaction(
            id = 1, stockCode = "2330", market = StockMarket.TW, accountId = 1,
            date = day1Millis - 3_600_000L, recordTime = 1L, type = "買進"
        )
        val tx2 = StockTransaction(
            id = 2, stockCode = "2317", market = StockMarket.TW, accountId = 1,
            date = day2StartMillis, recordTime = 2L, type = "買進"
        )
        val stocks = listOf(
            Stock(name = "台積電", code = "2330", market = StockMarket.TW),
            Stock(name = "鴻海", code = "2317", market = StockMarket.TW)
        )
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getHeldStocks" -> flowOf(stocks)
                "getAllTransactions" -> flowOf(listOf(tx1, tx2))
                "getTransactionsForAccount" -> flowOf(listOf(tx1, tx2))
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val stockRepo = object : StockRepository {
            override fun getHoldings(): Flow<HoldingsUiState> = flowOf(HoldingsUiState())
            override fun getHoldingInfo(stockCode: String, accountId: Int, market: String): Flow<HoldingInfo?> = flowOf(null)
            override fun getTransactionsForStock(stockCode: String, accountId: Int, market: String): Flow<List<TransactionUiState>> =
                flowOf(emptyList())
        }

        val httpClient = HttpClient(CIO)
        val fakeDividendRepo = object : YahooDividendRepository(httpClient) {
            override suspend fun fetchLatestDividends(stockCode: String): YahooDividendSummary {
                yahooCalls.incrementAndGet()
                return YahooDividendSummary(
                    cashDividend = DividendResult(3.5, "2026/12/10"),
                    stockDividend = null
                )
            }
        }

        val prefsFlow = MutableStateFlow(emptyPreferences())
        val dataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = prefsFlow
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val next = transform(prefsFlow.value)
                prefsFlow.value = next
                return next
            }
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val settings = SettingsDataStore(dataStore)
            settings.setActiveAccountId(1)
            val txRepo = TransactionListRepository(stockDao, settings.activeAccountIdFlow, scope)
            txRepo.snapshot.first { it.isLoaded && it.accountId == 1 }

            val vm = DividendInfoViewModel(
                stockRepository = stockRepo,
                transactionListRepository = txRepo,
                dividendRepository = fakeDividendRepo,
                settingsDataStore = settings,
                currentDateProvider = { currentDateString },
                valuationClock = clockFlow,
                zoneIdProvider = { taipei },
                currentTimeMillisProvider = { currentNowMillis },
                scopeOverride = scope
            )

            withTimeout(2_000L) {
                vm.dividendList.first { list -> list.size == 1 && !list[0].isLoading }
            }
            assertEquals(1, yahooCalls.get())
            assertEquals(listOf("2330"), vm.dividendList.value.map { it.stockCode })

            // Same-day clock tick must NOT trigger another Yahoo API call
            clockFlow.value = day1Millis + 60_000L
            kotlinx.coroutines.delay(50)
            assertEquals(1, yahooCalls.get())

            // Rollover to 2026/12/17 -> 2317 becomes active & 2330 cache from 2026/12/16 is stale
            currentDateString = "2026/12/17"
            currentNowMillis = day2Millis
            clockFlow.value = day2Millis
            withTimeout(2_000L) {
                vm.dividendList.first { list -> list.size == 2 && list.all { !it.isLoading } }
            }
            assertEquals(setOf("2330", "2317"), vm.dividendList.value.map { it.stockCode }.toSet())
            assertEquals(3, yahooCalls.get())

            // Manual refresh after another date rollover (before clockFlow emits) re-evaluates date & stocks
            currentDateString = "2026/12/18"
            currentNowMillis = day2Millis + 86_400_000L
            vm.refresh()
            withTimeout(2_000L) {
                vm.dividendList.first { list -> list.size == 2 && list.all { !it.isLoading } }
            }
            assertEquals(5, yahooCalls.get())
            assertEquals(
                "errors=${vm.dividendList.value.map { it.errorMessage }}, cache=${settings.dividendInfoCacheFlow.first()}",
                "2026/12/18",
                settings.dividendInfoCacheFlow.first()["2330"]?.lastFetchedDate
            )
        } finally {
            scope.cancel()
            httpClient.close()
        }
    }

    @Test
    fun refreshWaitsForMatchingAccountSnapshotAndRecoversFromRepositoryError() = runBlocking {
        val taipei = ZoneId.of("Asia/Taipei")
        val dayMillis = LocalDate.of(2026, 12, 17).atStartOfDay(taipei).toInstant().toEpochMilli() + 3_600_000L

        val txAcc1 = StockTransaction(
            id = 1, stockCode = "2330", market = StockMarket.TW, accountId = 1,
            date = dayMillis - 3_600_000L, recordTime = 1L, type = "買進"
        )
        val txAcc2 = StockTransaction(
            id = 2, stockCode = "2317", market = StockMarket.TW, accountId = 2,
            date = dayMillis - 3_600_000L, recordTime = 2L, type = "買進"
        )
        val stocks = listOf(
            Stock(name = "台積電", code = "2330", market = StockMarket.TW),
            Stock(name = "鴻海", code = "2317", market = StockMarket.TW)
        )
        var shouldFailAcc1 = true
        val acc2Gate = MutableStateFlow(false)

        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getHeldStocks" -> flowOf(stocks)
                "getAllTransactions" -> flowOf(listOf(txAcc1, txAcc2))
                "getTransactionsForAccount" -> {
                    val accountId = args!![0] as Int
                    kotlinx.coroutines.flow.flow {
                        if (accountId == 1) {
                            if (shouldFailAcc1) throw IllegalStateException("Initial DB failure")
                            emit(listOf(txAcc1))
                        } else {
                            acc2Gate.first { it }
                            emit(listOf(txAcc2))
                        }
                    }
                }
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val stockRepo = object : StockRepository {
            override fun getHoldings(): Flow<HoldingsUiState> = flowOf(HoldingsUiState())
            override fun getHoldingInfo(stockCode: String, accountId: Int, market: String): Flow<HoldingInfo?> = flowOf(null)
            override fun getTransactionsForStock(stockCode: String, accountId: Int, market: String): Flow<List<TransactionUiState>> =
                flowOf(emptyList())
        }

        val fetchedCodes = mutableListOf<String>()
        val httpClient = HttpClient(CIO)
        val fakeDividendRepo = object : YahooDividendRepository(httpClient) {
            override suspend fun fetchLatestDividends(stockCode: String): YahooDividendSummary {
                synchronized(fetchedCodes) { fetchedCodes += stockCode }
                return YahooDividendSummary(DividendResult(2.0, "2026/12/10"), null)
            }
        }

        val prefsFlow = MutableStateFlow(emptyPreferences())
        val dataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = prefsFlow
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val next = transform(prefsFlow.value)
                prefsFlow.value = next
                return next
            }
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val settings = SettingsDataStore(dataStore)
            settings.setActiveAccountId(1)
            val txRepo = TransactionListRepository(
                stockDao = stockDao,
                activeAccountIdFlow = settings.activeAccountIdFlow,
                applicationScope = scope,
                maxRetries = 0,
                retryBaseDelayMillis = 0L
            )
            val vm = DividendInfoViewModel(
                stockRepository = stockRepo,
                transactionListRepository = txRepo,
                dividendRepository = fakeDividendRepo,
                settingsDataStore = settings,
                currentDateProvider = { "2026/12/17" },
                valuationClock = MutableStateFlow(dayMillis),
                zoneIdProvider = { taipei },
                currentTimeMillisProvider = { dayMillis },
                scopeOverride = scope
            )

            // 1. Initial load fails -> Error state (empty items, not loading, hasError = true)
            val errorState = withTimeout(2_000L) {
                vm.uiState.first { !it.isLoading && it.hasError }
            }
            assertTrue(errorState.items.isEmpty())

            // 2. Manual refresh triggers repository.retry() and recovers account 1
            shouldFailAcc1 = false
            vm.refresh()
            val acc1Ready = withTimeout(2_000L) {
                vm.uiState.first { !it.isLoading && !it.hasError && it.items.size == 1 && it.items.all { item -> !item.isLoading } }
            }
            assertEquals(listOf("2330"), acc1Ready.items.map { it.stockCode })

            // 3. Switch to account 2 whose snapshot is delayed; manual refresh must NOT reuse account 1 ("2330")
            settings.setActiveAccountId(2)
            withTimeout(2_000L) {
                vm.uiState.first { it.isLoading && it.items.isEmpty() }
            }
            fetchedCodes.clear()
            vm.refresh()
            kotlinx.coroutines.delay(30)
            assertTrue(fetchedCodes.isEmpty())
            assertTrue(vm.uiState.value.items.isEmpty())

            // 4. Release delayed snapshot for account 2 -> refresh loads ONLY "2317"
            acc2Gate.value = true
            val acc2Ready = withTimeout(2_000L) {
                vm.uiState.first { !it.isLoading && !it.hasError && it.items.size == 1 && it.items.all { item -> !item.isLoading } }
            }
            assertEquals(listOf("2317"), acc2Ready.items.map { it.stockCode })
            assertEquals(listOf("2317"), fetchedCodes)
            assertFalse(acc2Ready.hasError)
        } finally {
            scope.cancel()
            httpClient.close()
        }
    }

    @Test
    fun futureTransactionToggleDuringManualRefreshIsNotSkippedAndScopeErrorClearsAllLoading() = runBlocking {
        val taipei = ZoneId.of("Asia/Taipei")
        val dayMillis = LocalDate.of(2026, 12, 17).atStartOfDay(taipei).toInstant().toEpochMilli() + 3_600_000L
        val futureDateMillis = LocalDate.of(2026, 12, 25).atStartOfDay(taipei).toInstant().toEpochMilli()

        val pastTx = StockTransaction(
            id = 1, stockCode = "2330", market = StockMarket.TW, accountId = 1,
            date = dayMillis - 3_600_000L, recordTime = 1L, type = "買進"
        )
        val futureTx = StockTransaction(
            id = 2, stockCode = "2317", market = StockMarket.TW, accountId = 1,
            date = futureDateMillis, recordTime = 2L, type = "買進"
        )
        val stocks = listOf(
            Stock(name = "台積電", code = "2330", market = StockMarket.TW),
            Stock(name = "鴻海", code = "2317", market = StockMarket.TW)
        )
        val gate = MutableStateFlow(false)
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getHeldStocks" -> flowOf(stocks)
                "getAllTransactions" -> flowOf(listOf(pastTx, futureTx))
                "getTransactionsForAccount" -> kotlinx.coroutines.flow.flow {
                    gate.first { it }
                    emit(listOf(pastTx, futureTx))
                }
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val stockRepo = object : StockRepository {
            override fun getHoldings(): Flow<HoldingsUiState> = flowOf(HoldingsUiState())
            override fun getHoldingInfo(stockCode: String, accountId: Int, market: String): Flow<HoldingInfo?> = flowOf(null)
            override fun getTransactionsForStock(stockCode: String, accountId: Int, market: String): Flow<List<TransactionUiState>> =
                flowOf(emptyList())
        }

        val httpClient = HttpClient(CIO)
        val fakeDividendRepo = object : YahooDividendRepository(httpClient) {
            override suspend fun fetchLatestDividends(stockCode: String): YahooDividendSummary {
                return YahooDividendSummary(DividendResult(2.0, "2026/12/10"), null)
            }
        }

        val prefsFlow = MutableStateFlow(emptyPreferences())
        var failCacheRead = false
        val dataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = kotlinx.coroutines.flow.flow {
                if (failCacheRead) throw IllegalStateException("Cache read failure")
                prefsFlow.collect { emit(it) }
            }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val next = transform(prefsFlow.value)
                prefsFlow.value = next
                return next
            }
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val settings = SettingsDataStore(dataStore)
            settings.setActiveAccountId(1)
            val txRepo = TransactionListRepository(
                stockDao = stockDao,
                activeAccountIdFlow = settings.activeAccountIdFlow,
                applicationScope = scope,
                maxRetries = 0,
                retryBaseDelayMillis = 0L
            )
            val vm = DividendInfoViewModel(
                stockRepository = stockRepo,
                transactionListRepository = txRepo,
                dividendRepository = fakeDividendRepo,
                settingsDataStore = settings,
                currentDateProvider = { "2026/12/17" },
                valuationClock = MutableStateFlow(dayMillis),
                zoneIdProvider = { taipei },
                currentTimeMillisProvider = { dayMillis },
                scopeOverride = scope
            )

            // 1. Trigger manual refresh while snapshot is still delayed (includeFutureTransactions = false)
            vm.refresh()
            // 2. Toggle includeFutureTransactions = true BEFORE snapshot arrives
            settings.setIncludeFutureTransactions(true)
            // 3. Release snapshot -> update must NOT be skipped; "2317" (future tx) must be included!
            gate.value = true
            val ready = withTimeout(2_000L) {
                vm.uiState.first { !it.isLoading && it.items.size == 2 && it.items.all { item -> !item.isLoading } }
            }
            assertEquals(setOf("2330", "2317"), ready.items.map { it.stockCode }.toSet())

            // 4. Verify loadAndRefreshScope exception clears BOTH page-level and item-level isLoading
            failCacheRead = true
            settings.setIncludeFutureTransactions(false)
            val errorCleared = withTimeout(2_000L) {
                vm.uiState.first { !it.isLoading && it.items.isNotEmpty() && it.items.all { item -> !item.isLoading && item.errorMessage != null } }
            }
            assertFalse(errorCleared.isLoading)
            assertTrue(errorCleared.items.all { !it.isLoading && it.errorMessage != null })
        } finally {
            scope.cancel()
            httpClient.close()
        }
    }
}
