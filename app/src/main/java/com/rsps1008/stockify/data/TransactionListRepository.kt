package com.rsps1008.stockify.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class TransactionListSnapshot(
    val stocks: List<Stock> = emptyList(),
    val transactions: List<StockTransaction> = emptyList(),
    val accountId: Int = 0,
    val isLoaded: Boolean = false,
    val hasError: Boolean = false,
    val retryGeneration: Long = 0L
)

data class MultiAccountTransactionSnapshot(
    val stocks: List<Stock> = emptyList(),
    val transactions: List<StockTransaction> = emptyList(),
    val accountIds: Set<Int>? = null,
    val isLoaded: Boolean = false,
    val hasError: Boolean = false,
    val retryGeneration: Long = 0L
)

internal fun <T> Flow<T>.retryWithBoundedBackoff(
    maxRetries: Int = 2,
    baseDelayMillis: Long = 300L
): Flow<T> = retryWhen { cause, attempt ->
    if (cause is CancellationException) throw cause
    if (attempt >= maxRetries) {
        false
    } else {
        if (baseDelayMillis > 0L) {
            delay(baseDelayMillis * (attempt + 1))
        }
        true
    }
}

private data class ScopedQueryResult<Scope, Value>(
    val scope: Scope,
    val value: Value,
    val isLoaded: Boolean,
    val hasError: Boolean,
    val retryGeneration: Long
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
        flowOf(TransactionAccountFilterPreference()),
    private val maxRetries: Int = 2,
    private val retryBaseDelayMillis: Long = 300L
) {
    private val retryGeneration = MutableStateFlow(0L)

    fun retry(): Long = retryGeneration.updateAndGet { it + 1L }

    private fun <T> MutableStateFlow<T>.updateAndGet(transform: (T) -> T): T {
        while (true) {
            val prev = value
            val next = transform(prev)
            if (compareAndSet(prev, next)) return next
        }
    }

    private val heldStocksStatusFlow: StateFlow<ScopedQueryResult<Unit, List<Stock>>> = retryGeneration
        .flatMapLatest { gen ->
            flow {
                if (gen > 0L) {
                    emit(ScopedQueryResult(Unit, emptyList(), isLoaded = false, hasError = false, retryGeneration = gen))
                }
                emitAll(
                    flow { emitAll(stockDao.getHeldStocks()) }
                        .map { ScopedQueryResult(Unit, it, isLoaded = true, hasError = false, retryGeneration = gen) }
                        .retryWithBoundedBackoff(maxRetries, retryBaseDelayMillis)
                        .catch { cause ->
                            if (cause is CancellationException) throw cause
                            emit(ScopedQueryResult(Unit, emptyList(), isLoaded = true, hasError = true, retryGeneration = gen))
                        }
                )
            }
        }
        .stateIn(
            scope = applicationScope,
            started = SharingStarted.WhileSubscribed(
                stopTimeoutMillis = 5_000L,
                replayExpirationMillis = 0L
            ),
            initialValue = ScopedQueryResult(Unit, emptyList(), isLoaded = false, hasError = false, retryGeneration = 0L)
        )

    private val accountScopedTransactions = combine(
        activeAccountIdFlow.distinctUntilChanged(),
        retryGeneration
    ) { accountId, gen -> accountId to gen }
        .flatMapLatest { (accountId, gen) ->
            flow {
                if (gen > 0L) {
                    emit(ScopedQueryResult(accountId, emptyList(), isLoaded = false, hasError = false, retryGeneration = gen))
                }
                emitAll(
                    flow {
                        val transactions = if (accountId == 0) {
                            stockDao.getAllTransactions()
                        } else {
                            stockDao.getTransactionsForAccount(accountId)
                        }
                        emitAll(transactions)
                    }
                        .map { ScopedQueryResult(accountId, it, isLoaded = true, hasError = false, retryGeneration = gen) }
                        .retryWithBoundedBackoff(maxRetries, retryBaseDelayMillis)
                        .catch { cause ->
                            if (cause is CancellationException) throw cause
                            emit(ScopedQueryResult(accountId, emptyList(), isLoaded = true, hasError = true, retryGeneration = gen))
                        }
                )
            }
        }

    val snapshot: StateFlow<TransactionListSnapshot> = combine(
        heldStocksStatusFlow,
        accountScopedTransactions
    ) { stocksResult, scopedTransactions ->
        val isLoaded = stocksResult.isLoaded && scopedTransactions.isLoaded
        TransactionListSnapshot(
            stocks = stocksResult.value,
            transactions = scopedTransactions.value,
            accountId = scopedTransactions.scope,
            isLoaded = isLoaded,
            hasError = isLoaded && (stocksResult.hasError || scopedTransactions.hasError),
            retryGeneration = minOf(stocksResult.retryGeneration, scopedTransactions.retryGeneration)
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
        val scopedTransactions = combine(
            accountIdsFlow.distinctUntilChanged(),
            retryGeneration
        ) { accountIds, gen -> accountIds to gen }
            .flatMapLatest { (accountIds, gen) ->
                flow {
                    if (gen > 0L) {
                        emit(ScopedQueryResult(accountIds, emptyList(), isLoaded = false, hasError = false, retryGeneration = gen))
                    }
                    emitAll(
                        flow {
                            val transactions = when {
                                accountIds == null -> stockDao.getAllTransactions()
                                accountIds.isEmpty() -> flowOf(emptyList())
                                accountIds.size == 1 -> stockDao.getTransactionsForAccount(accountIds.first())
                                else -> stockDao.getTransactionsForAccounts(accountIds.sorted())
                            }
                            emitAll(transactions)
                        }
                            .map { ScopedQueryResult(accountIds, it, isLoaded = true, hasError = false, retryGeneration = gen) }
                            .retryWithBoundedBackoff(maxRetries, retryBaseDelayMillis)
                            .catch { cause ->
                                if (cause is CancellationException) throw cause
                                emit(ScopedQueryResult(accountIds, emptyList(), isLoaded = true, hasError = true, retryGeneration = gen))
                            }
                    )
                }
            }

        return combine(
            heldStocksStatusFlow,
            scopedTransactions
        ) { stocksResult, scoped ->
            val isLoaded = stocksResult.isLoaded && scoped.isLoaded
            MultiAccountTransactionSnapshot(
                stocks = stocksResult.value,
                transactions = scoped.value,
                accountIds = scoped.scope,
                isLoaded = isLoaded,
                hasError = isLoaded && (stocksResult.hasError || scoped.hasError),
                retryGeneration = minOf(stocksResult.retryGeneration, scoped.retryGeneration)
            )
        }
    }
}
