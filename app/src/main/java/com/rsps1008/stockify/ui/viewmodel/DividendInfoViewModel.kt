package com.rsps1008.stockify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rsps1008.stockify.data.SettingsDataStore
import com.rsps1008.stockify.data.StockRepository
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.TransactionDateSupport
import com.rsps1008.stockify.data.TransactionListSnapshot
import com.rsps1008.stockify.data.TransactionListRepository
import com.rsps1008.stockify.data.TransactionValuationContext
import com.rsps1008.stockify.data.valuationClockFlow
import com.rsps1008.stockify.data.stockCacheKey
import com.rsps1008.stockify.data.toStockKey
import com.rsps1008.stockify.data.dividend.DividendInfoCacheEntry
import com.rsps1008.stockify.data.dividend.YahooDividendRepository
import com.rsps1008.stockify.ui.screens.TransactionUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

data class DividendItemUiState(
    val stockCode: String,
    val stockName: String,
    val cashDividend: Double? = null,
    val cashDividendDate: String? = null,
    val stockDividend: Double? = null,
    val stockDividendDate: String? = null,
    val lastLocalCashDividend: Double? = null,
    val lastLocalCashDividendDate: String? = null,
    val lastLocalStockDividend: Double? = null,
    val lastLocalStockDividendDate: String? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

data class DividendInfoUiState(
    val items: List<DividendItemUiState> = emptyList(),
    val isLoading: Boolean = true,
    val hasError: Boolean = false
)

internal data class LocalDividendSummary(
    val lastCashDividend: Double? = null,
    val lastCashDividendDate: String? = null,
    val lastStockDividend: Double? = null,
    val lastStockDividendDate: String? = null
)

internal fun buildLocalDividendSummary(
    transactions: List<TransactionUiState>,
    valuationDateMillis: Long,
    includeFutureTransactions: Boolean,
    locale: Locale = Locale.getDefault()
): LocalDividendSummary {
    val cutoffMillis = TransactionDateSupport.effectiveTransactionCutoffMillis(
        valuationDateMillis = valuationDateMillis,
        context = TransactionValuationContext.CURRENT,
        includeFutureTransactions = includeFutureTransactions
    )
    val effectiveTransactions = transactions.filter { it.transaction.date <= cutoffMillis }
    val lastCashTx = effectiveTransactions
        .filter { it.transaction.type == "配息" }
        .maxByOrNull { it.transaction.date }
    val lastStockTx = effectiveTransactions
        .filter { it.transaction.type == "配股" }
        .maxByOrNull { it.transaction.date }

    val sdf = SimpleDateFormat("yyyy/MM/dd", locale)
    return LocalDividendSummary(
        lastCashDividend = lastCashTx?.transaction?.cashDividend,
        lastCashDividendDate = lastCashTx?.transaction?.date?.let { sdf.format(Date(it)) },
        lastStockDividend = lastStockTx?.transaction?.stockDividend,
        lastStockDividendDate = lastStockTx?.transaction?.date?.let { sdf.format(Date(it)) }
    )
}

internal data class TransactionRevisionKey(
    val id: Int,
    val stockCode: String,
    val date: Long,
    val recordTime: Long,
    val type: String,
    val cashDividend: Double?,
    val stockDividend: Double?
)

internal fun buildTransactionRevisionSignature(
    transactions: List<StockTransaction>,
    taiwanStockKeys: Set<String>
): List<TransactionRevisionKey> = transactions
    .filter { it.toStockKey().cacheKey() in taiwanStockKeys }
    .map {
        TransactionRevisionKey(
            id = it.id,
            stockCode = it.stockCode,
            date = it.date,
            recordTime = it.recordTime,
            type = it.type,
            cashDividend = it.cashDividend,
            stockDividend = it.stockDividend
        )
    }

internal fun getDividendFetchDateString(timeMillis: Long = System.currentTimeMillis()): String {
    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
    return sdf.format(Date(timeMillis))
}

internal data class TaiwanStockRef(
    val stockCode: String,
    val stockName: String
)

internal fun buildTaiwanStockRefs(
    snapshot: TransactionListSnapshot,
    accountId: Int,
    valuationDateMillis: Long,
    includeFutureTransactions: Boolean = false
): List<TaiwanStockRef> {
    val activeTransactions = if (accountId == 0) {
        snapshot.transactions
    } else {
        snapshot.transactions.filter { it.accountId == accountId }
    }
    val cutoffMillis = TransactionDateSupport.effectiveTransactionCutoffMillis(
        valuationDateMillis = valuationDateMillis,
        context = TransactionValuationContext.CURRENT,
        includeFutureTransactions = includeFutureTransactions
    )
    val activeStockKeys = activeTransactions
        .asSequence()
        .filter { it.date <= cutoffMillis }
        .map { it.toStockKey().cacheKey() }
        .toSet()

    return snapshot.stocks
        .asSequence()
        .filter { stock ->
            StockMarket.isTw(stock.market) && stock.toStockKey().cacheKey() in activeStockKeys
        }
        .map { stock -> TaiwanStockRef(stock.code, stock.name) }
        .distinctBy { it.stockCode }
        .toList()
}

class DividendInfoViewModel(
    private val stockRepository: StockRepository,
    private val transactionListRepository: TransactionListRepository,
    private val dividendRepository: YahooDividendRepository,
    private val settingsDataStore: SettingsDataStore,
    private val currentDateProvider: () -> String = { getDividendFetchDateString() },
    private val valuationClock: Flow<Long> = valuationClockFlow(),
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val currentTimeMillisProvider: () -> Long = System::currentTimeMillis,
    private val scopeOverride: CoroutineScope? = null
) : ViewModel() {

    private val activeScope: CoroutineScope
        get() = scopeOverride ?: viewModelScope

    private data class DividendValuationDate(
        val localDate: LocalDate,
        val zoneId: ZoneId,
        val valuationDateMillis: Long,
        val dateString: String
    )

    private val _uiState = MutableStateFlow(DividendInfoUiState())
    val uiState: StateFlow<DividendInfoUiState> = _uiState.asStateFlow()

    private val _dividendList = MutableStateFlow<List<DividendItemUiState>>(emptyList())
    val dividendList: StateFlow<List<DividendItemUiState>> = _dividendList.asStateFlow()

    private data class PendingManualRefresh(
        val generation: Long,
        val accountId: Int,
        val includeFutureTransactions: Boolean,
        val valuationDateMillis: Long,
        val currentDate: String,
        val targetRetryGeneration: Long?,
        val revisionSignature: List<TransactionRevisionKey>? = null
    )

    private var latestAccountId: Int = 0
    private var renderedAccountId: Int? = null
    private var currentGeneration: Long = 0L
    private var pendingManualRefresh: PendingManualRefresh? = null
    private var refreshJob: Job? = null
    private val yahooRequestSemaphore = Semaphore(permits = 3)
    private val cacheCommitMutex = Mutex()
    private val latestCommittedGenerations = mutableMapOf<String, Long>()

    private fun setUiState(next: DividendInfoUiState) {
        _uiState.value = next
        _dividendList.value = next.items
    }

    private inline fun updateItems(transform: (List<DividendItemUiState>) -> List<DividendItemUiState>) {
        val nextItems = transform(_uiState.value.items)
        val nextState = _uiState.value.copy(items = nextItems)
        _uiState.value = nextState
        _dividendList.value = nextItems
    }

    init {
        observeHoldingsAndRefresh()
    }

    private fun observeHoldingsAndRefresh() {
        val dateRolloverFlow = valuationClock
            .map { millis ->
                val zone = zoneIdProvider()
                val localDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
                DividendValuationDate(
                    localDate = localDate,
                    zoneId = zone,
                    valuationDateMillis = localDate.plusDays(1)
                        .atStartOfDay(zone)
                        .toInstant()
                        .toEpochMilli() - 1L,
                    dateString = currentDateProvider()
                )
            }
            .distinctUntilChanged { old, new ->
                old.localDate == new.localDate &&
                    old.zoneId == new.zoneId &&
                    old.dateString == new.dateString
            }

        activeScope.launch {
            combine(
                transactionListRepository.snapshot,
                settingsDataStore.activeAccountIdFlow.distinctUntilChanged(),
                settingsDataStore.includeFutureTransactionsFlow.distinctUntilChanged(),
                dateRolloverFlow
            ) { snapshot, activeAccountId, includeFutureTransactions, dateInfo ->
                when {
                    !snapshot.isLoaded || snapshot.accountId != activeAccountId -> DividendRefreshScope(
                        stocks = emptyList(),
                        accountId = activeAccountId,
                        includeFutureTransactions = includeFutureTransactions,
                        revisionSignature = emptyList(),
                        currentDate = dateInfo.dateString,
                        valuationDateMillis = dateInfo.valuationDateMillis,
                        retryGeneration = snapshot.retryGeneration,
                        isWaitingForSnapshot = true
                    )
                    snapshot.hasError -> DividendRefreshScope(
                        stocks = emptyList(),
                        accountId = activeAccountId,
                        includeFutureTransactions = includeFutureTransactions,
                        revisionSignature = emptyList(),
                        currentDate = dateInfo.dateString,
                        valuationDateMillis = dateInfo.valuationDateMillis,
                        retryGeneration = snapshot.retryGeneration,
                        hasSnapshotError = true
                    )
                    else -> {
                        val stocks = buildTaiwanStockRefs(
                            snapshot = snapshot,
                            accountId = activeAccountId,
                            valuationDateMillis = dateInfo.valuationDateMillis,
                            includeFutureTransactions = includeFutureTransactions
                        )
                        val taiwanStockKeys = stocks
                            .map { stockCacheKey(StockMarket.TW, it.stockCode) }
                            .toSet()
                        val revisionSignature = buildTransactionRevisionSignature(
                            snapshot.transactions,
                            taiwanStockKeys
                        )
                        DividendRefreshScope(
                            stocks = stocks,
                            accountId = activeAccountId,
                            includeFutureTransactions = includeFutureTransactions,
                            revisionSignature = revisionSignature,
                            currentDate = dateInfo.dateString,
                            valuationDateMillis = dateInfo.valuationDateMillis,
                            retryGeneration = snapshot.retryGeneration
                        )
                    }
                }
            }
                .distinctUntilChanged()
                .collect { scope ->
                    val accountChanged = latestAccountId != scope.accountId
                    latestAccountId = scope.accountId

                    val pending = pendingManualRefresh
                    val matchesPendingSettings = pending != null &&
                        !accountChanged &&
                        pending.generation == currentGeneration &&
                        pending.accountId == scope.accountId &&
                        pending.includeFutureTransactions == scope.includeFutureTransactions &&
                        pending.valuationDateMillis == scope.valuationDateMillis &&
                        pending.currentDate == scope.currentDate
                    if (matchesPendingSettings && scope.isWaitingForSnapshot) {
                        return@collect
                    }
                    if (matchesPendingSettings &&
                        scope.hasSnapshotError &&
                        pending.targetRetryGeneration != null &&
                        scope.retryGeneration < pending.targetRetryGeneration
                    ) {
                        return@collect
                    }
                    if (matchesPendingSettings &&
                        !scope.isWaitingForSnapshot &&
                        !scope.hasSnapshotError &&
                        (pending.targetRetryGeneration == null || scope.retryGeneration >= pending.targetRetryGeneration) &&
                        (pending.revisionSignature == null || pending.revisionSignature == scope.revisionSignature)
                    ) {
                        // refresh() initiated retry()/snapshot wait for this exact account, settings,
                        // date, and transaction revision; consume and avoid cancelling refreshJob.
                        pendingManualRefresh = null
                        return@collect
                    }

                    pendingManualRefresh = null
                    refreshJob?.cancel()

                    if (scope.isWaitingForSnapshot) {
                        ++currentGeneration
                        renderedAccountId = null
                        setUiState(DividendInfoUiState(items = emptyList(), isLoading = true, hasError = false))
                        return@collect
                    }

                    if (scope.hasSnapshotError) {
                        ++currentGeneration
                        renderedAccountId = null
                        setUiState(DividendInfoUiState(items = emptyList(), isLoading = false, hasError = true))
                        return@collect
                    }

                    if (scope.stocks.isEmpty()) {
                        ++currentGeneration
                        renderedAccountId = scope.accountId
                        setUiState(DividendInfoUiState(items = emptyList(), isLoading = false, hasError = false))
                        return@collect
                    }

                    renderedAccountId = scope.accountId
                    // Invalidate the previous account/transaction snapshot immediately;
                    // the next load will repopulate it from the current Room and cache data.
                    setUiState(
                        DividendInfoUiState(
                            items = scope.stocks.map { stock ->
                                DividendItemUiState(
                                    stockCode = stock.stockCode,
                                    stockName = stock.stockName
                                )
                            },
                            isLoading = true,
                            hasError = false
                        )
                    )

                    val generation = ++currentGeneration
                    refreshJob = activeScope.launch {
                        loadAndRefreshScope(
                            stocks = scope.stocks,
                            accountId = scope.accountId,
                            includeFutureTransactions = scope.includeFutureTransactions,
                            today = scope.currentDate,
                            valuationDateMillis = scope.valuationDateMillis,
                            generation = generation
                        )
                    }
                }
        }
    }

    private suspend fun fetchLocalDividends(
        stockCode: String,
        accountId: Int,
        includeFutureTransactions: Boolean,
        valuationDateMillis: Long
    ): Result<LocalDividendSummary> {
        return try {
            val transactions = stockRepository.getTransactionsForStock(stockCode, accountId).first()
            Result.success(
                buildLocalDividendSummary(
                    transactions = transactions,
                    valuationDateMillis = valuationDateMillis,
                    includeFutureTransactions = includeFutureTransactions
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun loadAndRefreshScope(
        stocks: List<TaiwanStockRef>,
        accountId: Int,
        includeFutureTransactions: Boolean,
        today: String,
        valuationDateMillis: Long,
        generation: Long
    ) {
        try {
            val cache = settingsDataStore.dividendInfoCacheFlow.first()

            if (generation != currentGeneration || accountId != latestAccountId) return

            // 1. Query latest local Room dividend transactions for each stock in parallel with error isolation
            val localDividends = coroutineScope {
                stocks.map { stock ->
                    async {
                        stock.stockCode to fetchLocalDividends(
                            stockCode = stock.stockCode,
                            accountId = accountId,
                            includeFutureTransactions = includeFutureTransactions,
                            valuationDateMillis = valuationDateMillis
                        )
                    }
                }.awaitAll().toMap()
            }

            if (generation != currentGeneration || accountId != latestAccountId) return

            // 2. Build initial UI items with fresh local Room data + cached Yahoo market data
            val items = stocks.map { stock ->
                val cached = cache[stock.stockCode]
                val localResult = localDividends[stock.stockCode]
                val local = localResult?.getOrNull()
                val localError = localResult?.exceptionOrNull()?.message
                val isYahooFreshToday = cached?.lastFetchedDate == today
                DividendItemUiState(
                    stockCode = stock.stockCode,
                    stockName = stock.stockName,
                    cashDividend = cached?.cashDividend,
                    cashDividendDate = cached?.cashDividendDate,
                    stockDividend = cached?.stockDividend,
                    stockDividendDate = cached?.stockDividendDate,
                    lastLocalCashDividend = local?.lastCashDividend,
                    lastLocalCashDividendDate = local?.lastCashDividendDate,
                    lastLocalStockDividend = local?.lastStockDividend,
                    lastLocalStockDividendDate = local?.lastStockDividendDate,
                    isLoading = !isYahooFreshToday,
                    errorMessage = localError
                )
            }
            setUiState(
                DividendInfoUiState(
                    items = sortItems(items),
                    isLoading = false,
                    hasError = false
                )
            )

            // 3. Only trigger Yahoo network fetch for stocks that haven't been fetched today
            val stocksToRefresh = stocks.filter { stock ->
                cache[stock.stockCode]?.lastFetchedDate != today
            }

            if (stocksToRefresh.isNotEmpty()) {
                coroutineScope {
                    stocksToRefresh.forEach { stock ->
                        launch {
                            fetchDividendForStock(
                                stock = stock,
                                accountId = accountId,
                                includeFutureTransactions = includeFutureTransactions,
                                today = today,
                                valuationDateMillis = valuationDateMillis,
                                generation = generation
                            )
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (generation != currentGeneration || accountId != latestAccountId) return
            val current = _uiState.value
            setUiState(
                current.copy(
                    items = current.items.map {
                        it.copy(isLoading = false, errorMessage = it.errorMessage ?: e.message ?: "載入失敗")
                    },
                    isLoading = false,
                    hasError = current.items.isEmpty() || current.hasError
                )
            )
        }
    }

    private suspend fun fetchDividendForStock(
        stock: TaiwanStockRef,
        accountId: Int,
        includeFutureTransactions: Boolean,
        today: String,
        valuationDateMillis: Long,
        generation: Long
    ) {
        val localResult = fetchLocalDividends(
            stockCode = stock.stockCode,
            accountId = accountId,
            includeFutureTransactions = includeFutureTransactions,
            valuationDateMillis = valuationDateMillis
        )
        val local = localResult.getOrNull()
        try {
            if (generation != currentGeneration || accountId != latestAccountId) return

            // Record strictly monotonic request sequence BEFORE issuing network request
            val requestSequence = SettingsDataStore.nextSequence()
            val requestStartTime = System.currentTimeMillis()

            // Yahoo Dividends (Network)
            val yahooDividends = yahooRequestSemaphore.withPermit {
                dividendRepository.fetchLatestDividends(stock.stockCode)
            }
            val cashResult = yahooDividends.cashDividend
            val stockResult = yahooDividends.stockDividend

            // Atomically guard and serialize cache commit
            cacheCommitMutex.withLock {
                val lastCommitted = latestCommittedGenerations[stock.stockCode] ?: 0L
                if (generation >= lastCommitted && generation == currentGeneration) {
                    latestCommittedGenerations[stock.stockCode] = generation
                    settingsDataStore.setDividendInfoCacheEntry(
                        stockCode = stock.stockCode,
                        entry = DividendInfoCacheEntry(
                            cashDividend = cashResult?.amount,
                            cashDividendDate = cashResult?.date,
                            stockDividend = stockResult?.amount,
                            stockDividendDate = stockResult?.date,
                            lastFetchedDate = today,
                            lastFetchedTimeMillis = requestStartTime,
                            requestSequence = requestSequence
                        )
                    )
                }
            }

            if (generation != currentGeneration || accountId != latestAccountId) return

            updateItems { list ->
                if (generation != currentGeneration || accountId != latestAccountId) return@updateItems list
                sortItems(
                    list.map { item ->
                        if (item.stockCode == stock.stockCode) {
                            item.copy(
                                cashDividend = cashResult?.amount,
                                cashDividendDate = cashResult?.date,
                                stockDividend = stockResult?.amount,
                                stockDividendDate = stockResult?.date,
                                lastLocalCashDividend = local?.lastCashDividend,
                                lastLocalCashDividendDate = local?.lastCashDividendDate,
                                lastLocalStockDividend = local?.lastStockDividend,
                                lastLocalStockDividendDate = local?.lastStockDividendDate,
                                isLoading = false,
                                errorMessage = localResult.exceptionOrNull()?.message
                            )
                        } else {
                            item
                        }
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (generation != currentGeneration || accountId != latestAccountId) return
            updateItems { list ->
                if (generation != currentGeneration || accountId != latestAccountId) return@updateItems list
                list.map { item ->
                    if (item.stockCode == stock.stockCode) {
                        item.copy(
                            lastLocalCashDividend = local?.lastCashDividend,
                            lastLocalCashDividendDate = local?.lastCashDividendDate,
                            lastLocalStockDividend = local?.lastStockDividend,
                            lastLocalStockDividendDate = local?.lastStockDividendDate,
                            isLoading = false,
                            errorMessage = e.message
                        )
                    } else {
                        item
                    }
                }
            }
        }
    }

    fun refresh() {
        refreshJob?.cancel()
        val generation = ++currentGeneration
        pendingManualRefresh = null

        refreshJob = activeScope.launch {
            val accountId = try {
                settingsDataStore.activeAccountIdFlow.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                latestAccountId
            }
            val includeFutureTransactions = try {
                settingsDataStore.includeFutureTransactionsFlow.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }

            if (generation != currentGeneration) return@launch
            latestAccountId = accountId

            if (renderedAccountId == accountId) {
                setUiState(
                    _uiState.value.copy(
                        items = _uiState.value.items.map { it.copy(isLoading = true, errorMessage = null) },
                        isLoading = true,
                        hasError = false
                    )
                )
            } else {
                renderedAccountId = null
                setUiState(DividendInfoUiState(items = emptyList(), isLoading = true, hasError = false))
            }

            val zone = zoneIdProvider()
            val localDate = Instant.ofEpochMilli(currentTimeMillisProvider()).atZone(zone).toLocalDate()
            val valuationDateMillis = localDate.plusDays(1)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli() - 1L
            val today = currentDateProvider()

            val currentSnapshot = transactionListRepository.snapshot.value
            val snapshot = if (currentSnapshot.hasError) {
                val targetRetryGen = transactionListRepository.retry()
                pendingManualRefresh = PendingManualRefresh(
                    generation = generation,
                    accountId = accountId,
                    includeFutureTransactions = includeFutureTransactions,
                    valuationDateMillis = valuationDateMillis,
                    currentDate = today,
                    targetRetryGeneration = targetRetryGen
                )
                transactionListRepository.snapshot.first {
                    it.retryGeneration >= targetRetryGen && it.isLoaded && it.accountId == accountId
                }
            } else if (!currentSnapshot.isLoaded || currentSnapshot.accountId != accountId) {
                pendingManualRefresh = PendingManualRefresh(
                    generation = generation,
                    accountId = accountId,
                    includeFutureTransactions = includeFutureTransactions,
                    valuationDateMillis = valuationDateMillis,
                    currentDate = today,
                    targetRetryGeneration = null
                )
                transactionListRepository.snapshot.first { it.isLoaded && it.accountId == accountId }
            } else {
                currentSnapshot
            }

            if (generation != currentGeneration) return@launch
            val currentActiveAccount = try {
                settingsDataStore.activeAccountIdFlow.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                accountId
            }
            if (currentActiveAccount != accountId || generation != currentGeneration) return@launch

            if (snapshot.hasError) {
                pendingManualRefresh = null
                renderedAccountId = null
                setUiState(DividendInfoUiState(items = emptyList(), isLoading = false, hasError = true))
                return@launch
            }

            val stocks = buildTaiwanStockRefs(
                snapshot = snapshot,
                accountId = accountId,
                valuationDateMillis = valuationDateMillis,
                includeFutureTransactions = includeFutureTransactions
            )
            val taiwanStockKeys = stocks.map { stockCacheKey(StockMarket.TW, it.stockCode) }.toSet()
            val revisionSignature = buildTransactionRevisionSignature(snapshot.transactions, taiwanStockKeys)
            pendingManualRefresh = pendingManualRefresh?.takeIf { it.generation == generation }?.copy(
                revisionSignature = revisionSignature
            )

            val previousRenderedAccount = renderedAccountId
            renderedAccountId = accountId

            if (stocks.isEmpty()) {
                setUiState(DividendInfoUiState(items = emptyList(), isLoading = false, hasError = false))
                return@launch
            }

            val existingByCode = if (previousRenderedAccount == accountId) {
                _uiState.value.items.associateBy { it.stockCode }
            } else {
                emptyMap()
            }
            setUiState(
                DividendInfoUiState(
                    items = stocks.map { stock ->
                        existingByCode[stock.stockCode]?.copy(
                            stockName = stock.stockName,
                            isLoading = true,
                            errorMessage = null
                        ) ?: DividendItemUiState(
                            stockCode = stock.stockCode,
                            stockName = stock.stockName,
                            isLoading = true
                        )
                    },
                    isLoading = false,
                    hasError = false
                )
            )

            // Manual refresh bypasses loadAndRefreshScope(), so explicitly read the
            // persisted cache first to advance the request sequence after restart
            // or a system-clock rollback.
            try {
                settingsDataStore.dividendInfoCacheFlow.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Preserve the existing manual-refresh behavior if cache reading fails;
                // the individual network/cache operation will report its own failure.
            }

            if (generation != currentGeneration || accountId != latestAccountId) return@launch

            coroutineScope {
                stocks.forEach { stock ->
                    launch {
                        fetchDividendForStock(
                            stock = stock,
                            accountId = accountId,
                            includeFutureTransactions = includeFutureTransactions,
                            today = today,
                            valuationDateMillis = valuationDateMillis,
                            generation = generation
                        )
                    }
                }
            }
        }
    }

    private fun getLatestDate(item: DividendItemUiState): String? {
        val dates = listOfNotNull(
            item.cashDividendDate,
            item.stockDividendDate,
            item.lastLocalCashDividendDate,
            item.lastLocalStockDividendDate
        ).filter { it.isNotBlank() && it != "-" }
        return dates.maxOrNull()
    }

    private fun sortItems(items: List<DividendItemUiState>): List<DividendItemUiState> {
        return items.sortedWith { a, b ->
            val dateA = getLatestDate(a)
            val dateB = getLatestDate(b)
            when {
                dateA == null && dateB == null -> 0
                dateA == null -> 1
                dateB == null -> -1
                else -> dateB.compareTo(dateA)
            }
        }
    }

    private data class DividendRefreshScope(
        val stocks: List<TaiwanStockRef>,
        val accountId: Int,
        val includeFutureTransactions: Boolean,
        val revisionSignature: List<TransactionRevisionKey>,
        val currentDate: String,
        val valuationDateMillis: Long,
        val retryGeneration: Long = 0L,
        val isWaitingForSnapshot: Boolean = false,
        val hasSnapshotError: Boolean = false
    )
}
