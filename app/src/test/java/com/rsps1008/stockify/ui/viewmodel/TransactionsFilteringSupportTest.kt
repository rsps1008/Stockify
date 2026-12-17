package com.rsps1008.stockify.ui.viewmodel

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.AccountFilter
import com.rsps1008.stockify.data.MultiAccountTransactionSnapshot
import com.rsps1008.stockify.data.SettingsDataStore
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockDao
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionAccountFilterMode
import com.rsps1008.stockify.data.TransactionAccountFilterPreference
import com.rsps1008.stockify.data.TransactionDateFilterMode
import com.rsps1008.stockify.data.TransactionGroupMode
import com.rsps1008.stockify.data.TransactionListRepository
import com.rsps1008.stockify.data.TransactionSortOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

class TransactionsFilteringSupportTest {

    private val taipeiZone: ZoneId = ZoneId.of("Asia/Taipei")

    private fun dayMillis(year: Int, month: Int, day: Int, zone: ZoneId = taipeiZone): Long =
        LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun resolveEffectiveAccountIdsRespectsAllThreeModes() {
        assertNull(resolveEffectiveAccountIds(AccountFilter.FollowHoldings, 0))
        assertEquals(setOf(2), resolveEffectiveAccountIds(AccountFilter.FollowHoldings, 2))
        assertNull(resolveEffectiveAccountIds(AccountFilter.All, 2))
        assertEquals(setOf(1, 3), resolveEffectiveAccountIds(AccountFilter.Selected(setOf(1, 3)), 2))
    }

    @Test
    fun resolveDateRangeBoundsHandlesShortcutsLeapYearYearBoundaryAndCustom() {
        assertNull(resolveDateRangeBounds(DateRangeFilter(TransactionDateFilterMode.ALL), zoneId = taipeiZone))

        // Leap year: 2024-03-10 -> LAST_MONTH is 2024-02-01..2024-02-29
        val leapLastMonth = resolveDateRangeBounds(
            filter = DateRangeFilter(TransactionDateFilterMode.LAST_MONTH),
            today = LocalDate.of(2024, 3, 10),
            zoneId = taipeiZone
        )!!
        assertEquals(dayMillis(2024, 2, 1), leapLastMonth.first)
        assertTrue(dayMillis(2024, 2, 29) in leapLastMonth)
        assertFalse(dayMillis(2024, 3, 1) in leapLastMonth)

        // Year boundary: 2026-01-15 -> LAST_MONTH is 2025-12-01..2025-12-31
        val janLastMonth = resolveDateRangeBounds(
            filter = DateRangeFilter(TransactionDateFilterMode.LAST_MONTH),
            today = LocalDate.of(2026, 1, 15),
            zoneId = taipeiZone
        )!!
        assertEquals(dayMillis(2025, 12, 1), janLastMonth.first)
        assertTrue(dayMillis(2025, 12, 31) in janLastMonth)
        assertFalse(dayMillis(2026, 1, 1) in janLastMonth)

        // THIS_YEAR & LAST_YEAR
        val thisYear = resolveDateRangeBounds(
            filter = DateRangeFilter(TransactionDateFilterMode.THIS_YEAR),
            today = LocalDate.of(2026, 6, 1),
            zoneId = taipeiZone
        )!!
        assertTrue(dayMillis(2026, 1, 1) in thisYear)
        assertTrue(dayMillis(2026, 12, 31) in thisYear)
        assertFalse(dayMillis(2025, 12, 31) in thisYear)

        val lastYear = resolveDateRangeBounds(
            filter = DateRangeFilter(TransactionDateFilterMode.LAST_YEAR),
            today = LocalDate.of(2026, 6, 1),
            zoneId = taipeiZone
        )!!
        assertTrue(dayMillis(2025, 1, 1) in lastYear)
        assertTrue(dayMillis(2025, 12, 31) in lastYear)
        assertFalse(dayMillis(2026, 1, 1) in lastYear)

        // CUSTOM inclusive bounds and invalid range
        val custom = resolveDateRangeBounds(
            filter = DateRangeFilter(
                mode = TransactionDateFilterMode.CUSTOM,
                customStartMillis = dayMillis(2026, 5, 1),
                customEndMillis = dayMillis(2026, 5, 31)
            ),
            zoneId = taipeiZone
        )!!
        assertTrue(dayMillis(2026, 5, 1) in custom)
        assertTrue(dayMillis(2026, 5, 31) in custom)
        assertFalse(dayMillis(2026, 6, 1) in custom)

        val invalidCustom = resolveDateRangeBounds(
            filter = DateRangeFilter(
                mode = TransactionDateFilterMode.CUSTOM,
                customStartMillis = dayMillis(2026, 6, 1),
                customEndMillis = dayMillis(2026, 5, 1)
            ),
            zoneId = taipeiZone
        )!!
        assertTrue(invalidCustom.isEmpty())
    }

    @Test
    fun groupSectionsSeparateSameMonthAcrossDifferentYearsAndKeepSummaryPerMarket() {
        val t1 = StockTransaction(
            id = 1, stockCode = "2330", market = "TW", accountId = 1,
            date = dayMillis(2026, 12, 16), recordTime = 2L, type = "買進", expense = 50_000.0
        )
        val t2 = StockTransaction(
            id = 2, stockCode = "2330", market = "TW", accountId = 2,
            date = dayMillis(2025, 12, 16), recordTime = 1L, type = "賣出", income = 30_000.0
        )
        val t3 = StockTransaction(
            id = 3, stockCode = "AAPL", market = "US", accountId = 1,
            date = dayMillis(2026, 12, 10), recordTime = 1L, type = "配息", dividendIncome = 25.5, income = 20.0
        )

        val snapshot = MultiAccountTransactionSnapshot(
            stocks = listOf(
                Stock(name = "台積電", code = "2330", market = "TW"),
                Stock(name = "Apple", code = "AAPL", market = "US")
            ),
            transactions = sortTransactions(listOf(t1, t2, t3), TransactionSortOrder.DATE_DESC),
            accountIds = null,
            isLoaded = true
        )
        val accounts = listOf(Account(id = 1, name = "國泰證券"), Account(id = 2, name = "富邦證券"))
        val rows = prepareTransactionRows(snapshot, accounts, Locale.TAIWAN, TimeZone.getTimeZone("Asia/Taipei"))

        val monthGroups = buildGroupSectionsFromRows(rows, TransactionGroupMode.MONTH)
        assertEquals(listOf("2026/12", "2025/12"), monthGroups.map { it.title })
        assertEquals(listOf("M:2026-12", "M:2025-12"), monthGroups.map { it.groupId })
        assertEquals(2, monthGroups[0].summary.transactionCount)
        assertEquals(2, monthGroups[0].summary.marketSummaries.size)
        assertEquals(50_000.0, monthGroups[0].summary.marketSummaries[0].buyAmount, 0.001)
        assertEquals(25.5, monthGroups[0].summary.marketSummaries[1].dividendIncome, 0.001)

        val yearGroups = buildGroupSectionsFromRows(rows, TransactionGroupMode.YEAR)
        assertEquals(listOf("2026", "2025"), yearGroups.map { it.title })

        val dayGroups = buildGroupSectionsFromRows(rows, TransactionGroupMode.DAY)
        assertEquals(listOf("2026/12/16", "2026/12/10", "2025/12/16"), dayGroups.map { it.title })

        val byAccountName = filterPreparedTransactionRows(rows, null, "富邦")
        assertEquals(listOf(2), byAccountName.map { it.uiState.transaction.id })
    }

    @Test
    fun expandedGroupChangesAndNonFollowHoldingsChangesDoNotRecomputeData() = runBlocking {
        val t1 = StockTransaction(
            id = 1, stockCode = "2330", market = "TW", accountId = 1,
            date = dayMillis(2026, 12, 16), recordTime = 1L, type = "買進", expense = 10_000.0
        )
        val snapshots = MutableStateFlow(
            MultiAccountTransactionSnapshot(
                stocks = listOf(Stock(name = "台積電", code = "2330", market = "TW")),
                transactions = listOf(t1),
                accountIds = null,
                isLoaded = true
            )
        )
        val prefs = MutableStateFlow(
            TransactionAccountFilterPreference(TransactionAccountFilterMode.ALL, emptySet())
        )
        val holdingsAccount = MutableStateFlow(1)
        val accounts = MutableStateFlow(listOf(Account(id = 1, name = "國泰"), Account(id = 2, name = "富邦")))
        val dateFilters = MutableStateFlow(DateRangeFilter())
        val queries = MutableStateFlow("")
        val groupModes = MutableStateFlow(TransactionGroupMode.MONTH)
        val sortOrders = MutableStateFlow(TransactionSortOrder.DATE_DESC)
        val expandedIds = MutableStateFlow(emptySet<String>())
        val clock = MutableStateFlow(dayMillis(2026, 12, 16))
        var validGroupNotifications = 0

        val states = Channel<TransactionsUiState>(Channel.UNLIMITED)
        val job = launch {
            transactionsScreenUiStates(
                snapshots = snapshots,
                accountFilterPrefs = prefs,
                holdingsActiveAccountIds = holdingsAccount,
                accountsFlow = accounts,
                dateRangeFilters = dateFilters,
                searchQueries = queries,
                groupModes = groupModes,
                sortOrders = sortOrders,
                expandedGroupIds = expandedIds,
                valuationClock = clock,
                zoneIdProvider = { taipeiZone },
                onValidGroupIdsChanged = { validGroupNotifications++ }
            ).collect { states.send(it) }
        }
        suspend fun next(predicate: (TransactionsUiState) -> Boolean): TransactionsUiState = withTimeout(5_000) {
            var state = states.receive()
            while (!predicate(state)) state = states.receive()
            state
        }

        try {
            val ready = next { !it.isLoading && it.groupSections.size == 1 }
            val notificationsBefore = validGroupNotifications

            // 1. Expand group -> must NOT re-trigger computedDataFlow
            expandedIds.value = setOf("M:2026-12")
            val expanded = next { it.expandedGroupIds == setOf("M:2026-12") }
            assertEquals(notificationsBefore, validGroupNotifications)
            assertEquals(ready.groupSections, expanded.groupSections)

            // 2. Holdings account changes while in ALL mode -> must NOT re-trigger computedDataFlow
            holdingsAccount.value = 2
            val afterHoldingsChange = next { it.holdingsActiveAccountId == 2 }
            assertEquals(notificationsBefore, validGroupNotifications)
            assertEquals(setOf("M:2026-12"), afterHoldingsChange.expandedGroupIds)

            // 3. Shortcut date filter updates dynamically across midnight
            dateFilters.value = DateRangeFilter(TransactionDateFilterMode.THIS_MONTH)
            next { it.dateRangeFilter.mode == TransactionDateFilterMode.THIS_MONTH && it.resultCount == 1 }
            clock.value = dayMillis(2027, 1, 1)
            val nextYear = next { it.dateRangeFilter.mode == TransactionDateFilterMode.THIS_MONTH && it.resultCount == 0 }
            assertEquals(0, nextYear.summary.transactionCount)
        } finally {
            job.cancel()
            states.cancel()
        }
    }

    @Test
    fun performanceBenchmarkFor1k10kAnd50kTransactions() {
        val accounts = listOf(Account(id = 1, name = "國泰"), Account(id = 2, name = "富邦"))
        val stocks = listOf(
            Stock(name = "台積電", code = "2330", market = "TW"),
            Stock(name = "Apple", code = "AAPL", market = "US")
        )
        val baseMillis = dayMillis(2026, 1, 1)

        listOf(1_000, 10_000, 50_000).forEach { count ->
            val txs = (count downTo 1).map { id ->
                val dayOffset = (id % 365).toLong()
                StockTransaction(
                    id = id,
                    stockCode = if (id % 2 == 0) "2330" else "AAPL",
                    market = if (id % 2 == 0) "TW" else "US",
                    accountId = if (id % 2 == 0) 1 else 2,
                    date = baseMillis + dayOffset * 86_400_000L,
                    recordTime = id.toLong(),
                    type = when (id % 3) {
                        0 -> "買進"
                        1 -> "賣出"
                        else -> "配息"
                    },
                    expense = 10_000.0,
                    income = 12_000.0,
                    dividendIncome = 500.0
                )
            }
            val snapshot = MultiAccountTransactionSnapshot(
                stocks = stocks,
                transactions = txs,
                accountIds = null,
                isLoaded = true
            )

            val startNs = System.nanoTime()
            val sorted = sortTransactions(snapshot.transactions, TransactionSortOrder.DATE_DESC)
            val rows = prepareTransactionRows(snapshot.copy(transactions = sorted), accounts, Locale.TAIWAN, TimeZone.getTimeZone("Asia/Taipei"))
            val filtered = filterPreparedTransactionRows(rows, null, "2330")
            val summary = calculatePreparedTransactionSummary(filtered)
            val groups = buildGroupSectionsFromRows(filtered, TransactionGroupMode.MONTH)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

            println("PERF[$count]: ${elapsedMs}ms (filtered=${filtered.size}, groups=${groups.size}, txCount=${summary.transactionCount})")
            assertEquals(count / 2, summary.transactionCount)
            assertTrue("Expected $count transactions pipeline under 5000ms, took ${elapsedMs}ms", elapsedMs < 5_000.0)
        }
    }

    @Test
    fun followHoldingsFastAccountSwitchAndDelayedSnapshotShowsLoadingWithoutStaleData() = runBlocking {
        val txAccount1 = StockTransaction(
            id = 1, stockCode = "2330", market = "TW", accountId = 1,
            date = dayMillis(2026, 12, 16), recordTime = 1L, type = "買進", expense = 10_000.0
        )
        val txAccount2 = StockTransaction(
            id = 2, stockCode = "2317", market = "TW", accountId = 2,
            date = dayMillis(2026, 12, 16), recordTime = 2L, type = "買進", expense = 20_000.0
        )
        val snapshots = MutableStateFlow(
            MultiAccountTransactionSnapshot(
                stocks = listOf(
                    Stock(name = "台積電", code = "2330", market = "TW"),
                    Stock(name = "鴻海", code = "2317", market = "TW")
                ),
                transactions = listOf(txAccount1),
                accountIds = setOf(1),
                isLoaded = true
            )
        )
        val prefs = MutableStateFlow(
            TransactionAccountFilterPreference(TransactionAccountFilterMode.FOLLOW_HOLDINGS, emptySet())
        )
        val holdingsAccount = MutableStateFlow(1)
        val accounts = MutableStateFlow(listOf(Account(id = 1, name = "國泰"), Account(id = 2, name = "富邦")))

        val states = Channel<TransactionsUiState>(Channel.UNLIMITED)
        val job = launch {
            transactionsScreenUiStates(
                snapshots = snapshots,
                accountFilterPrefs = prefs,
                holdingsActiveAccountIds = holdingsAccount,
                accountsFlow = accounts,
                dateRangeFilters = MutableStateFlow(DateRangeFilter()),
                searchQueries = MutableStateFlow(""),
                groupModes = MutableStateFlow(TransactionGroupMode.MONTH),
                sortOrders = MutableStateFlow(TransactionSortOrder.DATE_DESC),
                expandedGroupIds = MutableStateFlow(emptySet()),
                valuationClock = MutableStateFlow(dayMillis(2026, 12, 16)),
                zoneIdProvider = { taipeiZone }
            ).collect { states.send(it) }
        }
        suspend fun next(predicate: (TransactionsUiState) -> Boolean): TransactionsUiState = withTimeout(5_000) {
            var state = states.receive()
            while (!predicate(state)) state = states.receive()
            state
        }

        try {
            val initial = next { !it.isLoading && it.resultCount == 1 }
            assertEquals(10_000.0, initial.summary.marketSummaries.single().buyAmount, 0.001)

            // Rapidly switch holdings account 1 -> 2 -> 3 -> 2 while snapshot is still delayed on account 1
            holdingsAccount.value = 2
            holdingsAccount.value = 3
            holdingsAccount.value = 2
            val loadingState = next { it.holdingsActiveAccountId == 2 && it.isLoading }
            assertTrue(loadingState.sections.isEmpty())
            assertTrue(loadingState.groupSections.isEmpty())
            assertEquals(0, loadingState.summary.transactionCount)

            // Delayed snapshot arrives for account 2
            snapshots.value = snapshots.value.copy(transactions = listOf(txAccount2), accountIds = setOf(2))
            val settled = next { !it.isLoading && it.holdingsActiveAccountId == 2 }
            assertEquals(1, settled.resultCount)
            assertEquals(20_000.0, settled.summary.marketSummaries.single().buyAmount, 0.001)
            assertEquals("2317", settled.groupSections.single().transactions.single().transaction.stockCode)
        } finally {
            job.cancel()
            states.cancel()
        }
    }

    @Test
    fun timezoneChangeRecomputesDatesAndGroupingEvenInAllDateMode() = runBlocking {
        // 2026-12-31 16:00 UTC == 2027-01-01 00:00 Asia/Taipei == 2026-12-31 11:00 America/New_York
        val instantMillis = LocalDate.of(2027, 1, 1).atStartOfDay(taipeiZone).toInstant().toEpochMilli()
        val tx = StockTransaction(
            id = 1, stockCode = "2330", market = "TW", accountId = 1,
            date = instantMillis, recordTime = 1L, type = "買進", expense = 10_000.0
        )
        val snapshots = MutableStateFlow(
            MultiAccountTransactionSnapshot(
                stocks = listOf(Stock(name = "台積電", code = "2330", market = "TW")),
                transactions = listOf(tx),
                accountIds = null,
                isLoaded = true
            )
        )
        var currentZone = taipeiZone
        val clock = MutableStateFlow(instantMillis)
        var groupRecomputations = 0

        val states = Channel<TransactionsUiState>(Channel.UNLIMITED)
        val job = launch {
            transactionsScreenUiStates(
                snapshots = snapshots,
                accountFilterPrefs = MutableStateFlow(
                    TransactionAccountFilterPreference(TransactionAccountFilterMode.ALL, emptySet())
                ),
                holdingsActiveAccountIds = MutableStateFlow(1),
                accountsFlow = MutableStateFlow(listOf(Account(id = 1, name = "國泰"))),
                dateRangeFilters = MutableStateFlow(DateRangeFilter(TransactionDateFilterMode.ALL)),
                searchQueries = MutableStateFlow(""),
                groupModes = MutableStateFlow(TransactionGroupMode.MONTH),
                sortOrders = MutableStateFlow(TransactionSortOrder.DATE_DESC),
                expandedGroupIds = MutableStateFlow(emptySet()),
                valuationClock = clock,
                zoneIdProvider = { currentZone },
                onValidGroupIdsChanged = { groupRecomputations++ }
            ).collect { states.send(it) }
        }
        suspend fun next(predicate: (TransactionsUiState) -> Boolean): TransactionsUiState = withTimeout(5_000) {
            var state = states.receive()
            while (!predicate(state)) state = states.receive()
            state
        }

        try {
            val taipeiState = next { !it.isLoading && it.groupSections.isNotEmpty() }
            assertEquals("2027/01", taipeiState.groupSections.single().title)
            assertEquals("01/01", taipeiState.groupSections.single().transactions.single().shortDateText)
            val countAfterInit = groupRecomputations

            // Same-day / same-timezone clock tick must NOT recompute rows in ALL mode
            clock.value = instantMillis + 60_000L
            kotlinx.coroutines.delay(50)
            assertEquals(countAfterInit, groupRecomputations)

            // Timezone changes to America/New_York -> must update to 2026/12 & 12/31
            currentZone = ZoneId.of("America/New_York")
            clock.value = instantMillis + 120_000L
            val nyState = next { !it.isLoading && it.groupSections.firstOrNull()?.title == "2026/12" }
            assertEquals("12/31", nyState.groupSections.single().transactions.single().shortDateText)
        } finally {
            job.cancel()
            states.cancel()
        }
    }

    @Test
    fun accountsFlowFailureRetriesExhaustedEmitsErrorWithoutWipingCustomFilterAndRecoversOnRetry() = runBlocking {
        var accountAttempts = 0
        var shouldFailAccounts = true
        val accounts = listOf(Account(id = 1, name = "國泰"), Account(id = 2, name = "富邦"))
        val tx = StockTransaction(
            id = 1, stockCode = "2330", market = "TW", accountId = 2,
            date = dayMillis(2026, 12, 16), recordTime = 1L, type = "買進", expense = 10_000.0
        )

        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getAllAccountsFlow" -> {
                    accountAttempts++
                    if (shouldFailAccounts) {
                        if (accountAttempts == 1) throw IllegalStateException("Sync throw on getAllAccountsFlow")
                        kotlinx.coroutines.flow.flow<List<Account>> {
                            throw IllegalStateException("Accounts DB error #$accountAttempts")
                        }
                    } else {
                        flowOf(accounts)
                    }
                }
                "getHeldStocks" -> flowOf(listOf(Stock(name = "台積電", code = "2330", market = "TW")))
                "getAllTransactions" -> flowOf(listOf(tx))
                "getTransactionsForAccount" -> flowOf(listOf(tx))
                "getTransactionsForAccounts" -> flowOf(listOf(tx))
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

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
        val states = Channel<TransactionsUiState>(Channel.UNLIMITED)
        try {
            val settings = SettingsDataStore(dataStore)
            settings.setTransactionsAccountFilter(TransactionAccountFilterMode.SELECTED, setOf(2))

            val retryGen = MutableStateFlow(0L)
            val accountsLoad = observeAccountsLoadState(
                stockDao = stockDao,
                retryGeneration = retryGen,
                maxRetries = 2,
                retryBaseDelayMillis = 0L
            ).stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = AccountsLoadState()
            )

            // Verify pruning guard: only prune when accountsLoad has no error
            val pruneJob = scope.launch {
                kotlinx.coroutines.flow.combine(
                    accountsLoad,
                    settings.transactionsAccountFilterPreferenceFlow
                ) { accState, pref -> accState to pref }
                    .collect { (accState, pref) ->
                        if (!accState.isLoaded || accState.hasError) return@collect
                        val validIds = accState.accounts.mapTo(mutableSetOf()) { it.id }
                        val pruned = pref.selectedAccountIds.intersect(validIds)
                        if (pruned != pref.selectedAccountIds) {
                            settings.setTransactionsAccountFilter(pref.mode, pruned)
                        }
                    }
            }

            val repo = TransactionListRepository(
                stockDao = stockDao,
                activeAccountIdFlow = settings.activeAccountIdFlow,
                applicationScope = scope,
                transactionsAccountFilterPreferenceFlow = settings.transactionsAccountFilterPreferenceFlow,
                maxRetries = 0,
                retryBaseDelayMillis = 0L
            )

            val uiJob = scope.launch {
                transactionsScreenUiStates(
                    snapshots = repo.multiAccountSnapshot,
                    accountFilterPrefs = settings.transactionsAccountFilterPreferenceFlow,
                    holdingsActiveAccountIds = settings.activeAccountIdFlow,
                    accountsFlow = flowOf(emptyList()),
                    dateRangeFilters = MutableStateFlow(DateRangeFilter()),
                    searchQueries = MutableStateFlow(""),
                    groupModes = MutableStateFlow(TransactionGroupMode.NONE),
                    sortOrders = MutableStateFlow(TransactionSortOrder.DATE_DESC),
                    expandedGroupIds = MutableStateFlow(emptySet()),
                    valuationClock = MutableStateFlow(dayMillis(2026, 12, 16)),
                    zoneIdProvider = { taipeiZone },
                    accountsLoadFlow = accountsLoad
                ).collect { states.send(it) }
            }

            suspend fun next(predicate: (TransactionsUiState) -> Boolean): TransactionsUiState = withTimeout(5_000) {
                var state = states.receive()
                while (!predicate(state)) state = states.receive()
                state
            }

            // Exhausts initial + 2 retries = 3 attempts -> UI shows hasError (not stuck loading)
            val errorState = next { !it.isLoading && it.hasError }
            assertEquals(3, accountAttempts)
            assertTrue(errorState.hasError)
            // Saved custom account filter MUST NOT be wiped by transient/failed account query
            val savedPref = settings.transactionsAccountFilterPreferenceFlow.first()
            assertEquals(TransactionAccountFilterMode.SELECTED, savedPref.mode)
            assertEquals(setOf(2), savedPref.selectedAccountIds)

            // Manual retry recovers accounts and loads transaction for account 2
            shouldFailAccounts = false
            retryGen.value = 1L
            repo.retry()
            val recovered = next { !it.isLoading && !it.hasError && it.resultCount == 1 }
            assertEquals(4, accountAttempts)
            assertEquals(listOf(Account(id = 1, name = "國泰"), Account(id = 2, name = "富邦")), recovered.accounts)
            assertEquals(10_000.0, recovered.summary.marketSummaries.single().buyAmount, 0.001)

            pruneJob.cancel()
            uiJob.cancel()
        } finally {
            states.cancel()
            scope.cancel()
        }
    }

    @Test
    fun transactionsScreenUiStatesHandlesLoadingStaleSnapshotAndCombinedFilters() = runBlocking {
        val snapshots = MutableStateFlow(MultiAccountTransactionSnapshot())
        val prefs = MutableStateFlow(
            TransactionAccountFilterPreference(TransactionAccountFilterMode.FOLLOW_HOLDINGS, emptySet())
        )
        val holdingsAccount = MutableStateFlow(1)
        val accounts = MutableStateFlow(listOf(Account(id = 1, name = "國泰"), Account(id = 2, name = "富邦")))
        val dateFilters = MutableStateFlow(DateRangeFilter())
        val queries = MutableStateFlow("")
        val groupModes = MutableStateFlow(TransactionGroupMode.MONTH)
        val sortOrders = MutableStateFlow(TransactionSortOrder.DATE_DESC)
        val expandedIds = MutableStateFlow(setOf("M:2026-12", "M:2025-01"))

        val states = Channel<TransactionsUiState>(Channel.UNLIMITED)
        val job = launch {
            transactionsScreenUiStates(
                snapshots = snapshots,
                accountFilterPrefs = prefs,
                holdingsActiveAccountIds = holdingsAccount,
                accountsFlow = accounts,
                dateRangeFilters = dateFilters,
                searchQueries = queries,
                groupModes = groupModes,
                sortOrders = sortOrders,
                expandedGroupIds = expandedIds
            ).collect { states.send(it) }
        }
        suspend fun next(predicate: (TransactionsUiState) -> Boolean): TransactionsUiState = withTimeout(5_000) {
            var state = states.receive()
            while (!predicate(state)) state = states.receive()
            state
        }

        try {
            val initialLoading = next { it.isLoading }
            assertTrue(initialLoading.groupSections.isEmpty())

            snapshots.value = MultiAccountTransactionSnapshot(
                stocks = listOf(Stock(name = "台積電", code = "2330", market = "TW")),
                transactions = listOf(
                    StockTransaction(
                        id = 1, stockCode = "2330", market = "TW", accountId = 1,
                        date = dayMillis(2026, 12, 1), recordTime = 1L, type = "買進", expense = 10_000.0
                    )
                ),
                accountIds = setOf(1),
                isLoaded = true
            )
            val ready = next { !it.isLoading && it.resultCount == 1 }
            // Stale expanded group ID "M:2025-01" is pruned automatically
            assertEquals(setOf("M:2026-12"), ready.expandedGroupIds)
            assertEquals(10_000.0, ready.summary.marketSummaries.single().buyAmount, 0.001)

            // Switch to All accounts -> snapshot still has setOf(1), must enter loading without flashing old data
            prefs.value = TransactionAccountFilterPreference(TransactionAccountFilterMode.ALL, emptySet())
            val switching = next { it.accountFilter == AccountFilter.All && it.isLoading }
            assertTrue(switching.groupSections.isEmpty())
            assertEquals(0, switching.summary.transactionCount)
        } finally {
            job.cancel()
            states.cancel()
        }
    }
}
