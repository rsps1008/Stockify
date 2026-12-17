package com.rsps1008.stockify.ui.viewmodel

import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.AccountFilter
import com.rsps1008.stockify.data.HoldingCalculationSupport
import com.rsps1008.stockify.data.MultiAccountTransactionSnapshot
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionDateFilterMode
import com.rsps1008.stockify.data.TransactionGroupMode
import com.rsps1008.stockify.data.TransactionSortOrder
import com.rsps1008.stockify.data.isAccountMerge
import com.rsps1008.stockify.data.toStockKey
import com.rsps1008.stockify.ui.screens.TransactionUiState
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class DateRangeFilter(
    val mode: TransactionDateFilterMode = TransactionDateFilterMode.ALL,
    val customStartMillis: Long? = null,
    val customEndMillis: Long? = null
)

data class TransactionMarketSummary(
    val market: String,
    val buyAmount: Double,
    val sellAmount: Double,
    val dividendIncome: Double
)

data class TransactionSummary(
    val transactionCount: Int = 0,
    val marketSummaries: List<TransactionMarketSummary> = emptyList()
)

data class TransactionGroupSection(
    val groupId: String,
    val title: String,
    val summary: TransactionSummary,
    val transactions: List<TransactionUiState>
)

internal fun resolveEffectiveAccountIds(
    accountFilter: AccountFilter,
    holdingsActiveAccountId: Int
): Set<Int>? = when (accountFilter) {
    AccountFilter.FollowHoldings -> if (holdingsActiveAccountId <= 0) null else setOf(holdingsActiveAccountId)
    AccountFilter.All -> null
    is AccountFilter.Selected -> accountFilter.accountIds
}

internal fun isMultiAccountScope(
    accountFilter: AccountFilter,
    holdingsActiveAccountId: Int,
    accountCount: Int
): Boolean {
    return when (val ids = resolveEffectiveAccountIds(accountFilter, holdingsActiveAccountId)) {
        null -> accountCount > 1
        else -> ids.size > 1
    }
}

internal fun resolveDateRangeBounds(
    filter: DateRangeFilter,
    today: LocalDate = LocalDate.now(),
    zoneId: ZoneId = ZoneId.systemDefault()
): LongRange? {
    val (startDate, endDate) = when (filter.mode) {
        TransactionDateFilterMode.ALL -> return null
        TransactionDateFilterMode.THIS_MONTH -> {
            today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
        }
        TransactionDateFilterMode.LAST_MONTH -> {
            val prevMonth = today.minusMonths(1)
            prevMonth.withDayOfMonth(1) to prevMonth.withDayOfMonth(prevMonth.lengthOfMonth())
        }
        TransactionDateFilterMode.THIS_YEAR -> {
            LocalDate.of(today.year, 1, 1) to LocalDate.of(today.year, 12, 31)
        }
        TransactionDateFilterMode.LAST_YEAR -> {
            val prevYear = today.year - 1
            LocalDate.of(prevYear, 1, 1) to LocalDate.of(prevYear, 12, 31)
        }
        TransactionDateFilterMode.CUSTOM -> {
            val startMillis = filter.customStartMillis ?: return 1L..0L
            val endMillis = filter.customEndMillis ?: return 1L..0L
            val start = Instant.ofEpochMilli(startMillis).atZone(zoneId).toLocalDate()
            val end = Instant.ofEpochMilli(endMillis).atZone(zoneId).toLocalDate()
            if (start.isAfter(end)) return 1L..0L
            start to end
        }
    }
    val startMillis = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    val endMillis = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
    return startMillis..endMillis
}

internal fun calculateTransactionSummary(rows: List<TransactionUiState>): TransactionSummary {
    if (rows.isEmpty()) return TransactionSummary()
    val totalsByMarket = linkedMapOf<String, DoubleArray>()
    rows.forEach { row ->
        val market = StockMarket.normalize(row.market)
        val bucket = totalsByMarket.getOrPut(market) { DoubleArray(3) }
        when (row.transaction.type) {
            "買進", "融資買進", "買券還券" -> {
                bucket[0] += row.transaction.expense
            }
            "賣出", "融券賣出" -> {
                bucket[1] += row.transaction.income
            }
            "配息" -> {
                bucket[2] += HoldingCalculationSupport.resolveDividendIncome(row.transaction)
            }
        }
    }
    val marketSummaries = totalsByMarket.entries
        .sortedBy { (market, _) -> if (market == StockMarket.TW) 0 else 1 }
        .map { (market, amounts) ->
            TransactionMarketSummary(
                market = market,
                buyAmount = amounts[0],
                sellAmount = amounts[1],
                dividendIncome = amounts[2]
            )
        }
    return TransactionSummary(
        transactionCount = rows.size,
        marketSummaries = marketSummaries
    )
}

internal fun sortTransactions(
    transactions: List<StockTransaction>,
    sortOrder: TransactionSortOrder
): List<StockTransaction> {
    val comparator = when (sortOrder) {
        TransactionSortOrder.DATE_DESC ->
            compareByDescending<StockTransaction> { it.date }
                .thenByDescending { it.recordTime }
                .thenByDescending { it.id }
        TransactionSortOrder.DATE_ASC ->
            compareBy<StockTransaction> { it.date }
                .thenBy { it.recordTime }
                .thenBy { it.id }
    }
    return transactions.sortedWith(comparator)
}

internal data class PreparedTransactionRow(
    val uiState: TransactionUiState,
    val searchableDate: String
)

internal fun prepareTransactionRows(
    snapshot: MultiAccountTransactionSnapshot,
    accounts: List<Account>,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault()
): List<PreparedTransactionRow> {
    val stocksByKey = snapshot.stocks.associateBy { it.toStockKey().cacheKey() }
    val accountNamesById = accounts.associate { it.id to it.name }
    val dateFormatter = SimpleDateFormat("yyyy/MM/dd (E)", locale).apply {
        this.timeZone = timeZone
    }
    val dateLabels = mutableMapOf<Long, String>()

    return snapshot.transactions
        .asSequence()
        .filterNot { it.isAccountMerge }
        .map { transaction ->
            val stock = stocksByKey[transaction.toStockKey().cacheKey()]
            val dateLabel = dateLabels.getOrPut(transaction.date) {
                dateFormatter.format(Date(transaction.date))
            }
            PreparedTransactionRow(
                uiState = TransactionUiState(
                    transaction = transaction,
                    stockName = stock?.name ?: "",
                    market = stock?.market ?: transaction.market,
                    accountName = accountNamesById[transaction.accountId] ?: ""
                ),
                searchableDate = dateLabel
            )
        }
        .toList()
}

internal fun filterPreparedTransactionRows(
    rows: List<PreparedTransactionRow>,
    dateRange: LongRange?,
    query: String
): List<PreparedTransactionRow> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (dateRange == null && terms.isEmpty()) return rows

    return rows.filter { row ->
        val tx = row.uiState.transaction
        val matchesDate = dateRange == null || tx.date in dateRange
        if (!matchesDate) return@filter false
        if (terms.isEmpty()) return@filter true

        terms.all { term ->
            tx.stockCode.contains(term, ignoreCase = true) ||
                row.uiState.stockName.contains(term, ignoreCase = true) ||
                tx.type.contains(term, ignoreCase = true) ||
                tx.note.contains(term, ignoreCase = true) ||
                row.searchableDate.contains(term, ignoreCase = true) ||
                row.uiState.accountName.contains(term, ignoreCase = true)
        }
    }
}

internal fun buildDateSectionsFromRows(
    rows: List<PreparedTransactionRow>
): List<TransactionDateSection> {
    if (rows.isEmpty()) return emptyList()
    return rows
        .groupBy { it.searchableDate }
        .map { (date, grouped) ->
            val uiRows = grouped.map { it.uiState }
            TransactionDateSection(
                date = date,
                transactions = uiRows,
                cashFlowTotals = uiRows.cashFlowTotals()
            )
        }
}

internal fun buildGroupSectionsFromRows(
    rows: List<PreparedTransactionRow>,
    groupMode: TransactionGroupMode,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<TransactionGroupSection> {
    if (rows.isEmpty() || groupMode == TransactionGroupMode.NONE) return emptyList()

    val dateCache = mutableMapOf<Long, LocalDate>()
    fun localDateOf(millis: Long): LocalDate = dateCache.getOrPut(millis) {
        Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate()
    }

    val grouped = linkedMapOf<String, Pair<String, MutableList<TransactionUiState>>>()
    rows.forEach { row ->
        val localDate = localDateOf(row.uiState.transaction.date)
        val (groupId, title) = when (groupMode) {
            TransactionGroupMode.YEAR -> {
                val y = localDate.year
                "Y:$y" to y.toString()
            }
            TransactionGroupMode.MONTH -> {
                val y = localDate.year
                val m = localDate.monthValue
                val mStr = m.toString().padStart(2, '0')
                "M:$y-$mStr" to "$y/$mStr"
            }
            TransactionGroupMode.DAY -> {
                val y = localDate.year
                val mStr = localDate.monthValue.toString().padStart(2, '0')
                val dStr = localDate.dayOfMonth.toString().padStart(2, '0')
                "D:$y-$mStr-$dStr" to "$y/$mStr/$dStr"
            }
            TransactionGroupMode.NONE -> error("Handled above")
        }
        val bucket = grouped.getOrPut(groupId) { title to mutableListOf() }
        bucket.second.add(row.uiState)
    }

    return grouped.map { (groupId, pair) ->
        val (title, transactions) = pair
        TransactionGroupSection(
            groupId = groupId,
            title = title,
            summary = calculateTransactionSummary(transactions),
            transactions = transactions
        )
    }
}
