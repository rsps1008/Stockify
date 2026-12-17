package com.rsps1008.stockify.ui.viewmodel

import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.AccountFilter
import com.rsps1008.stockify.data.MultiAccountTransactionSnapshot
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionAccountFilterMode
import com.rsps1008.stockify.data.TransactionAccountFilterPreference
import com.rsps1008.stockify.data.TransactionDateFilterMode
import com.rsps1008.stockify.data.TransactionGroupMode
import com.rsps1008.stockify.data.TransactionSortOrder
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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

        val monthGroups = buildGroupSectionsFromRows(rows, TransactionGroupMode.MONTH, taipeiZone)
        assertEquals(listOf("2026/12", "2025/12"), monthGroups.map { it.title })
        assertEquals(listOf("M:2026-12", "M:2025-12"), monthGroups.map { it.groupId })
        assertEquals(2, monthGroups[0].summary.transactionCount)
        assertEquals(2, monthGroups[0].summary.marketSummaries.size)
        assertEquals(50_000.0, monthGroups[0].summary.marketSummaries[0].buyAmount, 0.001)
        assertEquals(25.5, monthGroups[0].summary.marketSummaries[1].dividendIncome, 0.001)

        val yearGroups = buildGroupSectionsFromRows(rows, TransactionGroupMode.YEAR, taipeiZone)
        assertEquals(listOf("2026", "2025"), yearGroups.map { it.title })

        val dayGroups = buildGroupSectionsFromRows(rows, TransactionGroupMode.DAY, taipeiZone)
        assertEquals(listOf("2026/12/16", "2026/12/10", "2025/12/16"), dayGroups.map { it.title })

        val byAccountName = filterPreparedTransactionRows(rows, null, "富邦")
        assertEquals(listOf(2), byAccountName.map { it.uiState.transaction.id })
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
