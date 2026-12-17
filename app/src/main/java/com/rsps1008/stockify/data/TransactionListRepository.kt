package com.rsps1008.stockify.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class TransactionListSnapshot(
    val stocks: List<Stock> = emptyList(),
    val transactions: List<StockTransaction> = emptyList(),
    val accountId: Int = 0,
    val isLoaded: Boolean = false
)

data class MultiAccountTransactionSnapshot(
    val stocks: List<Stock> = emptyList(),
    val transactions: List<StockTransaction> = emptyList(),
    val accountIds: Set<Int>? = null,
    val isLoaded: Boolean = false,
    val hasError: Boolean = false
)

/**
 * Keeps the transaction-list source data available while the application process lives.
 * Room remains the source of truth; its observable queries refresh this snapshot after
 * every insert, update, delete, import, or clear operation.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TransactionListRepository(
    private val stockDao: StockDao,
    activeAccountIdFlow: Flow<Int>,
    applicationScope: CoroutineScope,
    transactionsAccountFilterPreferenceFlow: Flow<TransactionAccountFilterPreference> =
        flowOf(TransactionAccountFilterPreference())
) {
    private val heldStocksStatusFlow: StateFlow<Pair<List<Stock>, Boolean>> = stockDao.getHeldStocks()
        .map { it to false }
        .catch { emit(emptyList<Stock>() to true) }
        .stateIn(
            scope = applicationScope,
            started = SharingStarted.WhileSubscribed(
                stopTimeoutMillis = 5_000L,
                replayExpirationMillis = 0L
            ),
            initialValue = emptyList<Stock>() to false
        )

    private val accountScopedTransactions = activeAccountIdFlow
        .distinctUntilChanged()
        .flatMapLatest { accountId ->
            val transactions = if (accountId == 0) {
                stockDao.getAllTransactions()
            } else {
                stockDao.getTransactionsForAccount(accountId)
            }
            transactions.map { accountId to it }
        }

    val snapshot: StateFlow<TransactionListSnapshot> = combine(
        heldStocksStatusFlow,
        accountScopedTransactions
    ) { stocksResult, scopedTransactions ->
        TransactionListSnapshot(
            stocks = stocksResult.first,
            transactions = scopedTransactions.second,
            accountId = scopedTransactions.first,
            isLoaded = true
        )
    }.stateIn(
        scope = applicationScope,
        started = SharingStarted.WhileSubscribed(
            stopTimeoutMillis = 5_000L,
            replayExpirationMillis = 0L
        ),
        initialValue = TransactionListSnapshot()
    )

    private val multiAccountIdsFlow: Flow<Set<Int>?> = combine(
        transactionsAccountFilterPreferenceFlow,
        activeAccountIdFlow
    ) { pref, holdingsAccountId ->
        when (pref.mode) {
            TransactionAccountFilterMode.FOLLOW_HOLDINGS ->
                if (holdingsAccountId <= 0) null else setOf(holdingsAccountId)
            TransactionAccountFilterMode.ALL -> null
            TransactionAccountFilterMode.SELECTED -> pref.selectedAccountIds
        }
    }.distinctUntilChanged()

    val multiAccountSnapshot: StateFlow<MultiAccountTransactionSnapshot> =
        observeTransactionsForAccounts(multiAccountIdsFlow)
            .stateIn(
                scope = applicationScope,
                started = SharingStarted.WhileSubscribed(
                    stopTimeoutMillis = 5_000L,
                    replayExpirationMillis = 0L
                ),
                initialValue = MultiAccountTransactionSnapshot()
            )

    fun observeTransactionsForAccounts(
        accountIdsFlow: Flow<Set<Int>?>
    ): Flow<MultiAccountTransactionSnapshot> {
        val scopedTransactions = accountIdsFlow
            .distinctUntilChanged()
            .flatMapLatest { accountIds ->
                val transactions = when {
                    accountIds == null -> stockDao.getAllTransactions()
                    accountIds.isEmpty() -> flowOf(emptyList())
                    accountIds.size == 1 -> stockDao.getTransactionsForAccount(accountIds.first())
                    else -> stockDao.getTransactionsForAccounts(accountIds.sorted())
                }
                transactions
                    .map { Triple(accountIds, it, false) }
                    .catch { emit(Triple(accountIds, emptyList(), true)) }
            }

        return combine(
            heldStocksStatusFlow,
            scopedTransactions
        ) { stocksResult, scoped ->
            MultiAccountTransactionSnapshot(
                stocks = stocksResult.first,
                transactions = scoped.second,
                accountIds = scoped.first,
                isLoaded = true,
                hasError = stocksResult.second || scoped.third
            )
        }
    }
}
