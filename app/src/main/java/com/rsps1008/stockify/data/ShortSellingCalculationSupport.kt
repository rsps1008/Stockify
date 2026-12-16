package com.rsps1008.stockify.data

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class ShortLotSummary(
    val lotId: String,
    val openedAt: Long,
    val annualRate: Double,
    val originalShares: Double,
    val remainingShares: Double,
    val originalPrincipal: Double,
    val accruedBorrowFee: Double
)

data class ShortSellingSummary(
    val outstandingShares: Double = 0.0,
    val accruedBorrowFee: Double = 0.0,
    val compensationExpense: Double = 0.0,
    val lots: List<ShortLotSummary> = emptyList(),
    val openedPrincipal: Double = 0.0,
    val cumulativeOpenedPrincipal: Double = 0.0
)

/** Replays short-sale lots. Rates are user-entered estimates, not broker settlement values. */
object ShortSellingCalculationSupport {
    private data class LotKey(val market: String, val stockCode: String, val accountId: Int, val lotId: String)

    private data class LotState(
        val replayKey: TransactionReplayKey,
        val id: String, val openedAt: Long, val annualRate: Double,
        var originalShares: Double, val originalPrincipal: Double,
        var remainingShares: Double, var accruedBorrowFee: Double, var lastAccrualDate: Long
    )

    private data class XirrLotState(
        val replayKey: TransactionReplayKey,
        var originalShares: Double,
        var remainingShares: Double,
        val originalPrincipal: Double,
        val openingIncome: Double
    )

    /**
     * Calculates short-selling state. When [transactionsAreOrdered] is true,
     * the caller must provide ascending date, record time, and id order.
     */
    fun calculate(
        transactions: List<StockTransaction>,
        valuationDate: Long,
        dayCount: Int = 365,
        transactionsAreOrdered: Boolean = false,
        transactionCutoffMillis: Long = valuationDate
    ): ShortSellingSummary = HistoricalTimeline(
        transactions = transactions,
        dayCount = dayCount,
        transactionsAreOrdered = transactionsAreOrdered
    ).advanceTo(valuationDate, transactionCutoffMillis)

    /**
     * Replays each ordered transaction once and accrues open short lots only
     * between successive valuation dates. Historical chart callers must
     * advance dates monotonically.
     */
    internal class HistoricalTimeline(
        transactions: List<StockTransaction>,
        dayCount: Int = 365,
        transactionsAreOrdered: Boolean = false
    ) {
        private val denominator = if (dayCount == 360) 360 else 365
        private val orderedTransactions = if (transactionsAreOrdered) {
            transactions
        } else {
            transactions.sortedWith(
                compareBy<StockTransaction> { it.date }
                    .thenBy { it.recordTime }
                    .thenBy { it.id }
            )
        }
        private val lots = linkedMapOf<LotKey, LotState>()
        private val replayGroups = TransactionReplayGroups()
        private var nextIndex = 0
        private var lastValuationDate = Long.MIN_VALUE
        private var compensationExpense = 0.0
        private var cumulativeOpenedPrincipal = 0.0

        fun advanceTo(
            valuationDate: Long,
            transactionCutoffMillis: Long = valuationDate
        ): ShortSellingSummary {
            require(valuationDate >= lastValuationDate) {
                "融券歷史回放日期必須遞增"
            }
            while (nextIndex < orderedTransactions.size && orderedTransactions[nextIndex].date <= transactionCutoffMillis) {
                apply(orderedTransactions[nextIndex], valuationDate)
                nextIndex++
            }
            lots.values.forEach { accrue(it, valuationDate) }
            lastValuationDate = valuationDate
            return summary()
        }

        private fun apply(tx: StockTransaction, valuationDate: Long) {
            lots.values.forEach { accrue(it, minOf(tx.date, valuationDate)) }
            when (tx.type) {
                ACCOUNT_MERGE_TYPE -> replayGroups.merge(tx)
                "融券賣出" -> {
                    val shares = tx.sellShares.coerceAtLeast(0.0)
                    val principal = tx.shortBorrowPrincipal.takeIf { it > 0.0 } ?: tx.sellPrice * shares
                    if (shares > 0.0) {
                        val id = tx.shortLotId.ifBlank { "legacy-short-${tx.id}" }
                        lots[tx.toLotKey(id)] = LotState(
                            tx.rawReplayKey(),
                            id,
                            tx.date,
                            tx.shortBorrowAnnualRate,
                            shares,
                            principal,
                            shares,
                            0.0,
                            tx.date
                        )
                        cumulativeOpenedPrincipal += principal
                    }
                }
                "買券還券" -> if (tx.shortCoverLotId.isNotBlank() && tx.shortCoverShares > 0.0) {
                    lots[tx.toLotKey(tx.shortCoverLotId)]?.let {
                        it.remainingShares = (it.remainingShares - tx.shortCoverShares).coerceAtLeast(0.0)
                        it.lastAccrualDate = tx.date
                    }
                }
                "融券補償" -> compensationExpense += tx.shortCompensation.coerceAtLeast(0.0)
                "分割", "減資" -> {
                    val factor = shareAdjustmentFactor(tx)
                    if (factor > 0.0 && factor != 1.0) {
                        val eventKey = replayGroups.key(tx)
                        lots.values.forEach { lot ->
                            if (replayGroups.resolve(lot.replayKey) == eventKey) {
                                lot.originalShares *= factor
                                lot.remainingShares *= factor
                            }
                        }
                    }
                }
            }
        }

        private fun accrue(lot: LotState, date: Long) {
            if (date <= lot.lastAccrualDate || lot.remainingShares <= 0.0) return
            val days = daysBetween(lot.lastAccrualDate, date)
            val principal = lot.originalPrincipal * lot.remainingShares / lot.originalShares
            lot.accruedBorrowFee += principal * lot.annualRate / 100.0 * days / denominator
            lot.lastAccrualDate = date
        }

        private fun summary(): ShortSellingSummary = ShortSellingSummary(
            outstandingShares = lots.values.sumOf { it.remainingShares },
            accruedBorrowFee = lots.values.sumOf { it.accruedBorrowFee },
            compensationExpense = compensationExpense,
            openedPrincipal = lots.values
                .filter { it.remainingShares > 0.0 }
                .sumOf { it.originalPrincipal * (it.remainingShares / it.originalShares) },
            cumulativeOpenedPrincipal = cumulativeOpenedPrincipal,
            lots = lots.values.filter { it.remainingShares > 0.0 }.map {
                ShortLotSummary(
                    it.id,
                    it.openedAt,
                    it.annualRate,
                    it.originalShares,
                    it.remainingShares,
                    it.originalPrincipal,
                    it.accruedBorrowFee
                )
            }
        )
    }

    /** Incrementally builds short-selling cash flows for historical XIRR. */
    internal class HistoricalXirrTimeline(
        transactions: List<StockTransaction>,
        private val transactionDateMapper: (Long) -> Long = { it },
        transactionsAreOrdered: Boolean = false
    ) {
        private val orderedTransactions = if (transactionsAreOrdered) {
            transactions
        } else {
            transactions.sortedWith(
                compareBy<StockTransaction> { it.date }
                    .thenBy { it.recordTime }
                    .thenBy { it.id }
            )
        }
        private val lots = linkedMapOf<LotKey, XirrLotState>()
        private val replayGroups = TransactionReplayGroups()
        private val cashFlows = mutableListOf<CashFlow>()
        private var nextIndex = 0
        private var lastValuationDate = Long.MIN_VALUE

        fun cashFlowsAt(
            valuationDate: Long,
            currentPrice: Double,
            shortSummary: ShortSellingSummary,
            terminalDate: Long = valuationDate
        ): List<CashFlow> {
            require(valuationDate >= lastValuationDate) {
                "歷史 XIRR 現金流日期必須遞增"
            }
            while (nextIndex < orderedTransactions.size && orderedTransactions[nextIndex].date <= valuationDate) {
                apply(orderedTransactions[nextIndex])
                nextIndex++
            }

            val result = cashFlows.toMutableList()
            if (currentPrice > 0.0) {
                lots.values.filter { it.remainingShares > 0.0 }.forEach { lot ->
                    val remainingRatio = lot.remainingShares / lot.originalShares
                    result += CashFlow(
                        terminalDate,
                        lot.originalPrincipal * remainingRatio +
                            lot.openingIncome * remainingRatio -
                            currentPrice * lot.remainingShares
                    )
                }
            }
            if (shortSummary.accruedBorrowFee > 0.0) {
                result += CashFlow(terminalDate, -shortSummary.accruedBorrowFee)
            }
            lastValuationDate = valuationDate
            return result
        }

        private fun apply(transaction: StockTransaction) {
            when (transaction.type) {
                ACCOUNT_MERGE_TYPE -> replayGroups.merge(transaction)
                "融券賣出" -> {
                    val shares = transaction.sellShares.coerceAtLeast(0.0)
                    if (shares > 0.0) {
                        val principal = transaction.shortBorrowPrincipal.takeIf { it > 0.0 }
                            ?: transaction.sellPrice * shares
                        val lotId = transaction.shortLotId.ifBlank { "legacy-short-${transaction.id}" }
                        lots[transaction.toLotKey(lotId)] = XirrLotState(
                            replayKey = transaction.rawReplayKey(),
                            originalShares = shares,
                            remainingShares = shares,
                            originalPrincipal = principal,
                            openingIncome = transaction.income
                        )
                        cashFlows += CashFlow(transactionDateMapper(transaction.date), -principal)
                    }
                }
                "買券還券" -> {
                    val requestedShares = transaction.shortCoverShares.coerceAtLeast(0.0)
                    val lot = lots[transaction.toLotKey(transaction.shortCoverLotId)]
                    if (lot != null && requestedShares > 0.0 && lot.remainingShares > 0.0) {
                        val coveredShares = requestedShares.coerceAtMost(lot.remainingShares)
                        val coveredRatio = coveredShares / lot.originalShares
                        val allocatedCoverExpense = transaction.expense * (coveredShares / requestedShares)
                        val returnedAmount =
                            lot.originalPrincipal * coveredRatio +
                                lot.openingIncome * coveredRatio -
                                allocatedCoverExpense
                        cashFlows += CashFlow(transactionDateMapper(transaction.date), returnedAmount)
                        lot.remainingShares -= coveredShares
                    } else if (transaction.expense > 0.0) {
                        cashFlows += CashFlow(
                            transactionDateMapper(transaction.date),
                            -transaction.expense
                        )
                    }
                }
                "融券補償" -> if (transaction.shortCompensation > 0.0) {
                    cashFlows += CashFlow(
                        transactionDateMapper(transaction.date),
                        -transaction.shortCompensation
                    )
                }
                "分割", "減資" -> {
                    val factor = shareAdjustmentFactor(transaction)
                    if (factor > 0.0 && factor != 1.0) {
                        val eventKey = replayGroups.key(transaction)
                        lots.values.forEach { lot ->
                            if (replayGroups.resolve(lot.replayKey) == eventKey) {
                                lot.originalShares *= factor
                                lot.remainingShares *= factor
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Builds short-selling cash flows. When [transactionsAreOrdered] is true,
     * the caller must provide ascending date, record time, and id order.
     */
    fun buildXirrCashFlows(
        transactions: List<StockTransaction>,
        valuationDate: Long,
        currentPrice: Double,
        dayCount: Int = 365,
        shortSummary: ShortSellingSummary? = null,
        transactionDateMapper: (Long) -> Long = { it },
        transactionsAreOrdered: Boolean = false,
        transactionCutoffMillis: Long = valuationDate,
        terminalDate: Long = valuationDate
    ): List<CashFlow> {
        val summary = shortSummary ?: calculate(
            transactions = transactions,
            valuationDate = valuationDate,
            dayCount = dayCount,
            transactionsAreOrdered = transactionsAreOrdered,
            transactionCutoffMillis = transactionCutoffMillis
        )
        return HistoricalXirrTimeline(
            transactions = transactions,
            transactionDateMapper = transactionDateMapper,
            transactionsAreOrdered = transactionsAreOrdered
        ).cashFlowsAt(
            valuationDate = transactionCutoffMillis,
            currentPrice = currentPrice,
            shortSummary = summary,
            terminalDate = terminalDate
        )
    }

    /** Validates selected-lot covers without silently clamping excess shares. */
    fun hasValidCoverBalances(transactions: List<StockTransaction>): Boolean {
        val remainingByLot = mutableMapOf<LotKey, Double>()
        val groupByLot = mutableMapOf<LotKey, TransactionReplayKey>()
        val replayGroups = TransactionReplayGroups()

        transactions
            .sortedWith(compareBy<StockTransaction> { it.date }.thenBy { it.recordTime }.thenBy { it.id })
            .forEach { transaction ->
                if (transaction.isAccountMerge) replayGroups.merge(transaction)
                if (transaction.type == "融券賣出") {
                    val lotId = transaction.shortLotId.ifBlank { "legacy-short-${transaction.id}" }
                    val lotKey = transaction.toLotKey(lotId)
                    remainingByLot[lotKey] = transaction.sellShares.coerceAtLeast(0.0)
                    groupByLot[lotKey] = transaction.rawReplayKey()
                }

                if (transaction.shortCoverShares > 0.0) {
                    val lotKey = transaction.toLotKey(transaction.shortCoverLotId)
                    val remaining = remainingByLot[lotKey] ?: return false
                    if (transaction.shortCoverShares > remaining + BALANCE_EPSILON) return false
                    remainingByLot[lotKey] = (remaining - transaction.shortCoverShares).coerceAtLeast(0.0)
                }

                if (transaction.type == "融券補償") {
                    val remaining = remainingByLot[transaction.toLotKey(transaction.shortCompensationLotId)] ?: return false
                    if (remaining <= BALANCE_EPSILON) return false
                }

                if (transaction.type == "分割" || transaction.type == "減資") {
                    val factor = shareAdjustmentFactor(transaction)
                    if (factor > 0.0 && factor != 1.0) {
                        val eventKey = replayGroups.key(transaction)
                        remainingByLot.replaceAll { key, remaining ->
                            if (replayGroups.resolve(groupByLot.getValue(key)) == eventKey) remaining * factor else remaining
                        }
                    }
                }
            }

        return true
    }

    private fun StockTransaction.toLotKey(lotId: String): LotKey =
        LotKey(market = StockMarket.normalize(market), stockCode = stockCode, accountId = accountId, lotId = lotId)

    private fun daysBetween(start: Long, end: Long): Long = ChronoUnit.DAYS.between(
        Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate(),
        Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).toLocalDate()
    ).coerceAtLeast(0L)

    private fun shareAdjustmentFactor(transaction: StockTransaction): Double {
        return when (transaction.type) {
            "分割" -> HoldingCalculationSupport.splitShareFactor(transaction)
            "減資" -> HoldingCalculationSupport.capitalReductionShareFactor(transaction)
            else -> 1.0
        }
    }

    private const val BALANCE_EPSILON = 1e-6
}
