package com.rsps1008.stockify

import com.rsps1008.stockify.data.StockDao
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionListRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class TransactionListRepositoryTest {

    @Test
    fun snapshotUsesRoomQueryForSelectedAccountAndAllAccounts() = runBlocking {
        val allTransactions = listOf(
            StockTransaction(id = 1, stockCode = "2330", accountId = 1, date = 1L, recordTime = 1L, type = "買進"),
            StockTransaction(id = 2, stockCode = "2330", accountId = 2, date = 2L, recordTime = 2L, type = "買進")
        )
        val accountTransactions = mapOf(2 to listOf(allTransactions[1]))
        val accountIdsQueried = mutableListOf<Int>()
        val activeAccountId = MutableStateFlow(2)
        val stockDao = proxyStockDao(
            allTransactions = flowOf(allTransactions),
            accountTransactions = accountTransactions,
            accountIdsQueried = accountIdsQueried
        )
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val repository = TransactionListRepository(stockDao, activeAccountId, scope)
            assertFalse(repository.snapshot.value.isLoaded)

            val selectedSnapshot = withTimeout(1_000L) {
                repository.snapshot.first { it.isLoaded && it.accountId == 2 }
            }
            assertEquals(accountTransactions[2], selectedSnapshot.transactions)
            assertEquals(listOf(2), accountIdsQueried)

            activeAccountId.value = 0
            val allSnapshot = withTimeout(1_000L) {
                repository.snapshot.first { it.isLoaded && it.accountId == 0 }
            }
            assertEquals(allTransactions, allSnapshot.transactions)
        } finally {
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test
    fun emptyRoomResultIsLoadedAndLaterInsertsAndDeletesStayObservable() = runBlocking {
        val transactions = MutableStateFlow(emptyList<StockTransaction>())
        val stockDao = proxyStockDao(transactions, emptyMap(), mutableListOf())
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val repository = TransactionListRepository(stockDao, flowOf(0), scope)
            val empty = withTimeout(1_000) { repository.snapshot.first { it.isLoaded } }
            assertTrue(empty.transactions.isEmpty())

            transactions.value = listOf(
                StockTransaction(id = 1, stockCode = "2330", date = 0L, recordTime = 1L, type = "買進")
            )
            withTimeout(1_000) { repository.snapshot.first { it.transactions.size == 1 } }
            transactions.value = emptyList()
            val cleared = withTimeout(1_000) { repository.snapshot.first { it.isLoaded && it.transactions.isEmpty() } }
            assertTrue(cleared.isLoaded)
        } finally {
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test
    fun observeTransactionsForAccountsQueriesSingleMultiAndAllAccounts() = runBlocking {
        val t1 = StockTransaction(id = 1, stockCode = "2330", accountId = 1, date = 1L, recordTime = 1L, type = "買進")
        val t2 = StockTransaction(id = 2, stockCode = "2317", accountId = 2, date = 2L, recordTime = 2L, type = "買進")
        val t3 = StockTransaction(id = 3, stockCode = "0050", accountId = 3, date = 3L, recordTime = 3L, type = "買進")
        val allTransactions = listOf(t1, t2, t3)
        val accountIdsFlow = MutableStateFlow<Set<Int>?>(setOf(1, 3))
        val multiAccountQueries = mutableListOf<List<Int>>()
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getHeldStocks" -> flowOf(emptyList<com.rsps1008.stockify.data.Stock>())
                "getAllTransactions" -> flowOf(allTransactions)
                "getTransactionsForAccount" -> {
                    val id = args!![0] as Int
                    flowOf(allTransactions.filter { it.accountId == id })
                }
                "getTransactionsForAccounts" -> {
                    @Suppress("UNCHECKED_CAST")
                    val ids = args!![0] as List<Int>
                    multiAccountQueries += ids
                    flowOf(allTransactions.filter { it.accountId in ids })
                }
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val repository = TransactionListRepository(stockDao, flowOf(0), scope)
            val flow = repository.observeTransactionsForAccounts(accountIdsFlow)

            val multi = withTimeout(1_000L) { flow.first { it.isLoaded && it.accountIds == setOf(1, 3) } }
            assertEquals(listOf(t1, t3), multi.transactions)
            assertEquals(listOf(listOf(1, 3)), multiAccountQueries)

            accountIdsFlow.value = null
            val all = withTimeout(1_000L) { flow.first { it.isLoaded && it.accountIds == null } }
            assertEquals(allTransactions, all.transactions)

            accountIdsFlow.value = emptySet()
            val empty = withTimeout(1_000L) { flow.first { it.isLoaded && it.accountIds == emptySet<Int>() } }
            assertTrue(empty.transactions.isEmpty())
        } finally {
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test
    fun observeTransactionsForAccountsPropagatesErrorAndRecoversOnAccountChange() = runBlocking {
        val t2 = StockTransaction(id = 2, stockCode = "2317", accountId = 2, date = 2L, recordTime = 2L, type = "買進")
        val accountIdsFlow = MutableStateFlow<Set<Int>?>(setOf(1))
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getHeldStocks" -> flowOf(emptyList<com.rsps1008.stockify.data.Stock>())
                "getAllTransactions" -> flowOf(listOf(t2))
                "getTransactionsForAccount" -> {
                    val id = args!![0] as Int
                    if (id == 1) {
                        kotlinx.coroutines.flow.flow<List<StockTransaction>> {
                            throw IllegalStateException("DB read error")
                        }
                    } else {
                        flowOf(listOf(t2))
                    }
                }
                "getTransactionsForAccounts" -> flowOf(listOf(t2))
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val repository = TransactionListRepository(
                stockDao = stockDao,
                activeAccountIdFlow = flowOf(0),
                applicationScope = scope,
                maxRetries = 1,
                retryBaseDelayMillis = 0L
            )
            val flow = repository.observeTransactionsForAccounts(accountIdsFlow)

            val errored = withTimeout(1_000L) {
                flow.first { it.isLoaded && it.accountIds == setOf(1) }
            }
            assertTrue(errored.hasError)
            assertTrue(errored.transactions.isEmpty())

            accountIdsFlow.value = setOf(2)
            val recovered = withTimeout(1_000L) {
                flow.first { it.isLoaded && it.accountIds == setOf(2) && !it.hasError }
            }
            assertEquals(listOf(t2), recovered.transactions)
        } finally {
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test
    fun transientDbFailureRetriesAutomaticallyAndManualRetryRecoversSameAccount() = runBlocking {
        val t1 = StockTransaction(id = 1, stockCode = "2330", accountId = 1, date = 1L, recordTime = 1L, type = "買進")
        var attempts = 0
        var shouldFail = true
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getHeldStocks" -> flowOf(emptyList<com.rsps1008.stockify.data.Stock>())
                "getAllTransactions" -> flowOf(listOf(t1))
                "getTransactionsForAccount" -> kotlinx.coroutines.flow.flow<List<StockTransaction>> {
                    attempts++
                    if (shouldFail) {
                        throw IllegalStateException("Transient DB error #$attempts")
                    }
                    emit(listOf(t1))
                }
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val repository = TransactionListRepository(
            stockDao = stockDao,
            activeAccountIdFlow = flowOf(1),
            applicationScope = scope,
            maxRetries = 2,
            retryBaseDelayMillis = 0L
        )
        val states = Channel<com.rsps1008.stockify.data.MultiAccountTransactionSnapshot>(Channel.UNLIMITED)
        val collectorJob = scope.launch {
            repository.observeTransactionsForAccounts(flowOf(setOf(1))).collect { states.send(it) }
        }
        suspend fun next(
            predicate: (com.rsps1008.stockify.data.MultiAccountTransactionSnapshot) -> Boolean
        ): com.rsps1008.stockify.data.MultiAccountTransactionSnapshot = withTimeout(1_000L) {
            var state = states.receive()
            while (!predicate(state)) state = states.receive()
            state
        }
        try {
            // Single continuous subscription: exhausts initial + 2 retries = 3 attempts -> emits hasError = true
            val failed = next { it.isLoaded && it.hasError }
            assertEquals(3, attempts)
            assertTrue(failed.transactions.isEmpty())

            // Without calling retry(), the same subscription stays in error and does not re-query
            delay(50)
            assertTrue(states.tryReceive().isFailure)
            assertEquals(3, attempts)

            // Manual retry on the SAME active subscription and SAME account recovers
            shouldFail = false
            repository.retry()
            val recovered = next { it.isLoaded && !it.hasError }
            assertEquals(listOf(t1), recovered.transactions)
            assertEquals(4, attempts)
        } finally {
            collectorJob.cancel()
            states.cancel()
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test
    fun heldStocksFailureSetsHasErrorOnLegacyAndMultiAccountSnapshots() = runBlocking {
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getHeldStocks" -> kotlinx.coroutines.flow.flow<List<com.rsps1008.stockify.data.Stock>> {
                    throw IllegalStateException("Held stocks query failed")
                }
                "getAllTransactions" -> flowOf(emptyList<StockTransaction>())
                "getTransactionsForAccount" -> flowOf(emptyList<StockTransaction>())
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val repository = TransactionListRepository(
                stockDao = stockDao,
                activeAccountIdFlow = flowOf(0),
                applicationScope = scope,
                maxRetries = 1,
                retryBaseDelayMillis = 0L
            )
            val legacy = withTimeout(1_000L) { repository.snapshot.first { it.isLoaded } }
            assertTrue(legacy.hasError)
            val multi = withTimeout(1_000L) { repository.multiAccountSnapshot.first { it.isLoaded } }
            assertTrue(multi.hasError)
        } finally {
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Test
    fun synchronousThrowWhenCreatingDaoFlowIsRetriedAndRecovered() = runBlocking {
        val t1 = StockTransaction(id = 1, stockCode = "2330", accountId = 1, date = 1L, recordTime = 1L, type = "買進")
        var txCalls = 0
        var heldCalls = 0
        val stockDao = Proxy.newProxyInstance(
            StockDao::class.java.classLoader,
            arrayOf(StockDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getHeldStocks" -> {
                    heldCalls++
                    if (heldCalls == 1) throw IllegalStateException("Sync throw on getHeldStocks")
                    flowOf(emptyList<com.rsps1008.stockify.data.Stock>())
                }
                "getAllTransactions" -> flowOf(listOf(t1))
                "getTransactionsForAccount" -> {
                    txCalls++
                    if (txCalls == 1) throw IllegalStateException("Sync throw on getTransactionsForAccount")
                    flowOf(listOf(t1))
                }
                else -> error("Unexpected StockDao method: ${method.name}")
            }
        } as StockDao

        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        try {
            val repository = TransactionListRepository(
                stockDao = stockDao,
                activeAccountIdFlow = flowOf(1),
                applicationScope = scope,
                maxRetries = 1,
                retryBaseDelayMillis = 0L
            )
            val snap = withTimeout(1_000L) { repository.snapshot.first { it.isLoaded && !it.hasError } }
            assertEquals(listOf(t1), snap.transactions)
            assertEquals(2, heldCalls)
            assertEquals(2, txCalls)
        } finally {
            scope.coroutineContext[Job]?.cancel()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun proxyStockDao(
        allTransactions: Flow<List<StockTransaction>>,
        accountTransactions: Map<Int, List<StockTransaction>>,
        accountIdsQueried: MutableList<Int>
    ): StockDao = Proxy.newProxyInstance(
        StockDao::class.java.classLoader,
        arrayOf(StockDao::class.java)
    ) { _, method, args ->
        when (method.name) {
            "getHeldStocks" -> flowOf(emptyList<com.rsps1008.stockify.data.Stock>())
            "getAllTransactions" -> allTransactions
            "getTransactionsForAccount" -> {
                val accountId = args!![0] as Int
                accountIdsQueried += accountId
                flowOf(accountTransactions[accountId].orEmpty())
            }
            else -> error("Unexpected StockDao method: ${method.name}")
        }
    } as StockDao
}
