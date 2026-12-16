package com.rsps1008.stockify.data

private const val OPEN_POSITION_EPSILON = 1e-6

/**
 * Returns the market-qualified stocks that still have a position requiring a
 * current quote. Historical transactions that have been completely closed
 * are intentionally excluded.
 */
internal fun openStockKeysAt(
    transactions: List<StockTransaction>,
    valuationDate: Long,
    includeFutureTransactions: Boolean = false
): Set<String> {
    return transactions
        .groupBy { it.toStockKey().cacheKey() }
        .filterValues { it.hasOpenPositionAt(valuationDate, includeFutureTransactions) }
        .keys
}

internal fun List<StockTransaction>.hasOpenPositionAt(
    valuationDate: Long,
    includeFutureTransactions: Boolean = false
): Boolean {
    val transactionCutoffMillis = TransactionDateSupport.effectiveTransactionCutoffMillis(
        valuationDateMillis = valuationDate,
        context = TransactionValuationContext.CURRENT,
        includeFutureTransactions = includeFutureTransactions
    )
    val longSummary = HoldingCalculationSupport.replayLongPosition(this, transactionCutoffMillis)
    if (longSummary.shares > OPEN_POSITION_EPSILON) return true

    val marginSummary = MarginCalculationSupport.calculate(
        transactions = this,
        valuationDate = valuationDate,
        transactionCutoffMillis = transactionCutoffMillis
    )
    if (marginSummary.outstandingPrincipal > OPEN_POSITION_EPSILON ||
        marginSummary.accruedInterest > OPEN_POSITION_EPSILON
    ) {
        return true
    }

    return ShortSellingCalculationSupport
        .calculate(
            transactions = this,
            valuationDate = valuationDate,
            transactionCutoffMillis = transactionCutoffMillis
        )
        .outstandingShares > OPEN_POSITION_EPSILON
}
