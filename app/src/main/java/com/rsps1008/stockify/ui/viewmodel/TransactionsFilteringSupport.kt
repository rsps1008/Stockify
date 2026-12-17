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
import com.rsps1008.stockify.ui.screens.transactionCashFlowAmount
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

data class DateRangeFilter(
    val mode: TransactionDateFilterMode = TransactionDateFilterMode.ALL,
    val customStartMillis: Long? = null,
    val customEndMillis: Long? = null
)

internal data class ResolvedDateRangeFilter(
    val filter: DateRangeFilter,
    val today: LocalDate,
    val zoneId: ZoneId
) {
    companion object {
        fun normalize(
            filter: DateRangeFilter,
            today: LocalDate,
            zoneId: ZoneId
        ): ResolvedDateRangeFilter = when (filter.mode) {
            TransactionDateFilterMode.ALL ->
                ResolvedDateRangeFilter(filter, LocalDate.MIN, ZoneOffset.UTC)
            TransactionDateFilterMode.CUSTOM ->
                ResolvedDateRangeFilter(filter, LocalDate.MIN, zoneId)
            else ->
                ResolvedDateRangeFilter(filter, today, zoneId)
        }
    }
}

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

private class SummaryAccumulator {
    var count: Int = 0
    var hasTw: Boolean = false
    var twBuy: Double = 0.0
    var twSell: Double = 0.0
    var twDividend: Double = 0.0
    var hasUs: Boolean = false
    var usBuy: Double = 0.0
    var usSell: Double = 0.0
    var usDividend: Double = 0.0

    fun add(row: TransactionUiState) {
        count++
        val isUs = StockMarket.isUs(row.market)
        if (isUs) hasUs = true else hasTw = true
        val tx = row.transaction
        when (tx.type) {
            "買進", "融資買進", "買券還券" -> {
                if (isUs) usBuy += tx.expense else twBuy += tx.expense
            }
            "賣出", "融券賣出" -> {
                if (isUs) usSell += tx.income else twSell += tx.income
            }
            "配息" -> {
                val div = HoldingCalculationSupport.resolveDividendIncome(tx)
                if (isUs) usDividend += div else twDividend += div
            }
        }
    }

    fun toSummary(): TransactionSummary {
        if (count == 0) return TransactionSummary()
        val markets = ArrayList<TransactionMarketSummary>(2)
        if (hasTw) {
            markets += TransactionMarketSummary(StockMarket.TW, twBuy, twSell, twDividend)
        }
        if (hasUs) {
            markets += TransactionMarketSummary(StockMarket.US, usBuy, usSell, usDividend)
        }
        return TransactionSummary(transactionCount = count, marketSummaries = markets)
    }
}

internal fun calculateTransactionSummary(rows: List<TransactionUiState>): TransactionSummary {
    if (rows.isEmpty()) return TransactionSummary()
    val acc = SummaryAccumulator()
    for (row in rows) {
        acc.add(row)
    }
    return acc.toSummary()
}

internal fun calculatePreparedTransactionSummary(rows: List<PreparedTransactionRow>): TransactionSummary {
    if (rows.isEmpty()) return TransactionSummary()
    val acc = SummaryAccumulator()
    for (row in rows) {
        acc.add(row.uiState)
    }
    return acc.toSummary()
}

private fun compareTransactionDesc(a: StockTransaction, b: StockTransaction): Int {
    val d = b.date.compareTo(a.date)
    if (d != 0) return d
    val r = b.recordTime.compareTo(a.recordTime)
    if (r != 0) return r
    return b.id.compareTo(a.id)
}

private fun isAlreadySortedDesc(transactions: List<StockTransaction>): Boolean {
    for (i in 1 until transactions.size) {
        if (compareTransactionDesc(transactions[i - 1], transactions[i]) > 0) return false
    }
    return true
}

private fun isAlreadySortedAsc(transactions: List<StockTransaction>): Boolean {
    for (i in 1 until transactions.size) {
        if (compareTransactionDesc(transactions[i - 1], transactions[i]) < 0) return false
    }
    return true
}

internal fun sortTransactions(
    transactions: List<StockTransaction>,
    sortOrder: TransactionSortOrder
): List<StockTransaction> {
    if (transactions.size <= 1) return transactions
    return when (sortOrder) {
        TransactionSortOrder.DATE_DESC -> {
            if (isAlreadySortedDesc(transactions)) {
                transactions
            } else {
                transactions.sortedWith(::compareTransactionDesc)
            }
        }
        TransactionSortOrder.DATE_ASC -> {
            when {
                isAlreadySortedAsc(transactions) -> transactions
                isAlreadySortedDesc(transactions) -> transactions.asReversed()
                else -> transactions.sortedWith { a, b -> compareTransactionDesc(b, a) }
            }
        }
    }
}

internal data class PreparedTransactionRow(
    val uiState: TransactionUiState,
    val searchableDate: String,
    val localDate: LocalDate
)

internal fun prepareTransactionRows(
    snapshot: MultiAccountTransactionSnapshot,
    accounts: List<Account>,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault()
): List<PreparedTransactionRow> {
    if (snapshot.transactions.isEmpty()) return emptyList()

    val stocksByKey = HashMap<String, String>(snapshot.stocks.size * 2)
    val marketsByKey = HashMap<String, String>(snapshot.stocks.size * 2)
    for (stock in snapshot.stocks) {
        val key = stock.toStockKey().cacheKey()
        stocksByKey[key] = stock.name
        marketsByKey[key] = stock.market
    }

    val accountNamesById = HashMap<Int, String>(accounts.size * 2)
    for (account in accounts) {
        accountNamesById[account.id] = account.name
    }

    val zoneId = timeZone.toZoneId()
    val dateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd (E)", locale)
    val shortDateFormatter = DateTimeFormatter.ofPattern("MM/dd", locale)

    val localDateCache = HashMap<Long, LocalDate>()
    val dateLabelCache = HashMap<Long, String>()
    val shortDateCache = HashMap<Long, String>()

    val result = ArrayList<PreparedTransactionRow>(snapshot.transactions.size)
    for (transaction in snapshot.transactions) {
        if (transaction.isAccountMerge) continue
        val millis = transaction.date
        val localDate = localDateCache.getOrPut(millis) {
            Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate()
        }
        val dateLabel = dateLabelCache.getOrPut(millis) {
            localDate.format(dateFormatter)
        }
        val shortDate = shortDateCache.getOrPut(millis) {
            localDate.format(shortDateFormatter)
        }
        val stockKey = transaction.toStockKey().cacheKey()
        result.add(
            PreparedTransactionRow(
                uiState = TransactionUiState(
                    transaction = transaction,
                    stockName = stocksByKey[stockKey] ?: "",
                    market = marketsByKey[stockKey] ?: transaction.market,
                    accountName = accountNamesById[transaction.accountId] ?: "",
                    shortDateText = shortDate
                ),
                searchableDate = dateLabel,
                localDate = localDate
            )
        )
    }
    return result
}

internal fun filterPreparedTransactionRows(
    rows: List<PreparedTransactionRow>,
    dateRange: LongRange?,
    query: String
): List<PreparedTransactionRow> {
    val terms = if (query.isBlank()) {
        emptyList()
    } else {
        query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }
    if (dateRange == null && terms.isEmpty()) return rows

    val result = ArrayList<PreparedTransactionRow>(rows.size)
    for (row in rows) {
        val tx = row.uiState.transaction
        if (dateRange != null && tx.date !in dateRange) continue
        if (terms.isNotEmpty()) {
            var allMatch = true
            for (term in terms) {
                val matched = tx.stockCode.contains(term, ignoreCase = true) ||
                    row.uiState.stockName.contains(term, ignoreCase = true) ||
                    tx.type.contains(term, ignoreCase = true) ||
                    tx.note.contains(term, ignoreCase = true) ||
                    row.searchableDate.contains(term, ignoreCase = true) ||
                    row.uiState.accountName.contains(term, ignoreCase = true)
                if (!matched) {
                    allMatch = false
                    break
                }
            }
            if (!allMatch) continue
        }
        result.add(row)
    }
    return result
}

private class DateSectionBucket(val date: String) {
    val transactions = ArrayList<TransactionUiState>()
    var hasTw = false
    var twIncome = 0.0
    var twExpense = 0.0
    var hasUs = false
    var usIncome = 0.0
    var usExpense = 0.0

    fun add(uiState: TransactionUiState) {
        transactions.add(uiState)
        val amount = transactionCashFlowAmount(uiState.transaction) ?: return
        if (abs(amount) < 1e-6) return
        if (StockMarket.isUs(uiState.market)) {
            hasUs = true
            if (amount > 0.0) usIncome += amount else usExpense += -amount
        } else {
            hasTw = true
            if (amount > 0.0) twIncome += amount else twExpense += -amount
        }
    }

    fun toSection(): TransactionDateSection {
        val totals = ArrayList<TransactionDateCashFlowTotal>(2)
        if (hasTw) totals += TransactionDateCashFlowTotal(StockMarket.TW, twIncome, twExpense)
        if (hasUs) totals += TransactionDateCashFlowTotal(StockMarket.US, usIncome, usExpense)
        return TransactionDateSection(
            date = date,
            transactions = transactions,
            cashFlowTotals = totals
        )
    }
}

internal fun buildDateSectionsFromRows(
    rows: List<PreparedTransactionRow>
): List<TransactionDateSection> {
    if (rows.isEmpty()) return emptyList()
    val buckets = LinkedHashMap<String, DateSectionBucket>()
    for (row in rows) {
        val bucket = buckets.getOrPut(row.searchableDate) {
            DateSectionBucket(row.searchableDate)
        }
        bucket.add(row.uiState)
    }
    return buckets.values.map { it.toSection() }
}

private class GroupBucket(val groupId: String, val title: String) {
    val summary = SummaryAccumulator()
    val transactions = ArrayList<TransactionUiState>()

    fun add(uiState: TransactionUiState) {
        summary.add(uiState)
        transactions.add(uiState)
    }

    fun toSection(): TransactionGroupSection = TransactionGroupSection(
        groupId = groupId,
        title = title,
        summary = summary.toSummary(),
        transactions = transactions
    )
}

internal fun buildGroupSectionsFromRows(
    rows: List<PreparedTransactionRow>,
    groupMode: TransactionGroupMode,
    @Suppress("UNUSED_PARAMETER") zoneId: ZoneId = ZoneId.systemDefault()
): List<TransactionGroupSection> {
    if (rows.isEmpty() || groupMode == TransactionGroupMode.NONE) return emptyList()

    val buckets = LinkedHashMap<String, GroupBucket>()
    for (row in rows) {
        val localDate = row.localDate
        val (groupId, title) = when (groupMode) {
            TransactionGroupMode.YEAR -> {
                val y = localDate.year
                "Y:$y" to y.toString()
            }
            TransactionGroupMode.MONTH -> {
                val y = localDate.year
                val mStr = localDate.monthValue.toString().padStart(2, '0')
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
        val bucket = buckets.getOrPut(groupId) { GroupBucket(groupId, title) }
        bucket.add(row.uiState)
    }

    return buckets.values.map { it.toSection() }
}
