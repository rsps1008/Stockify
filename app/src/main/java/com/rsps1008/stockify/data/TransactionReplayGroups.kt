package com.rsps1008.stockify.data

internal const val ACCOUNT_MERGE_TYPE = "帳戶合併"

internal data class TransactionReplayKey(
    val market: String,
    val stockCode: String,
    val accountId: Int,
    val group: String
)

/** Ownership is the current account. Replay groups retain separate positions up to each merge. */
internal class TransactionReplayGroups {
    private val mergers = mutableMapOf<TransactionReplayKey, TransactionReplayKey>()

    fun key(transaction: StockTransaction): TransactionReplayKey = resolve(transaction.rawReplayKey())

    fun resolve(key: TransactionReplayKey): TransactionReplayKey {
        var current = key
        while (true) {
            current = mergers[current] ?: return current
        }
    }

    fun merge(transaction: StockTransaction): Pair<TransactionReplayKey, TransactionReplayKey>? {
        val target = key(transaction)
        val source = target.copy(group = transaction.mergedReplayGroup)
        if (source.group.isEmpty() || source == target || source in mergers) return null
        mergers[source] = target
        return source to target
    }
}

internal fun StockTransaction.rawReplayKey() = TransactionReplayKey(
    StockMarket.normalize(market), stockCode, accountId, replayGroup
)

internal val StockTransaction.isAccountMerge: Boolean
    get() = type == ACCOUNT_MERGE_TYPE
