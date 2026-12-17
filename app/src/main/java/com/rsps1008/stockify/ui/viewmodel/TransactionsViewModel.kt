package com.rsps1008.stockify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.AccountFilter
import com.rsps1008.stockify.data.MultiAccountTransactionSnapshot
import com.rsps1008.stockify.data.SettingsDataStore
import com.rsps1008.stockify.data.StockDao
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.TransactionAccountFilterMode
import com.rsps1008.stockify.data.TransactionAccountFilterPreference
import com.rsps1008.stockify.data.TransactionGroupMode
import com.rsps1008.stockify.data.TransactionListRepository
import com.rsps1008.stockify.data.TransactionListSnapshot
import com.rsps1008.stockify.data.TransactionSortOrder
import com.rsps1008.stockify.data.isAccountMerge
import com.rsps1008.stockify.data.retryWithBoundedBackoff
import com.rsps1008.stockify.data.toStockKey
import com.rsps1008.stockify.data.valuationClockFlow
import com.rsps1008.stockify.ui.screens.TransactionUiState
import com.rsps1008.stockify.ui.screens.transactionCashFlowAmount
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TransactionDateSection(
    val date: String,
    val transactions: List<TransactionUiState>,
    val cashFlowTotals: List<TransactionDateCashFlowTotal> = emptyList()
)

data class TransactionDateCashFlowTotal(
    val market: String,
    val income: Double,
    val expense: Double
)

data class TransactionsUiState(
    val accountId: Int = 0,
    val query: String = "",
    val isLoading: Boolean = true,
    val hasError: Boolean = false,
    val sections: List<TransactionDateSection> = emptyList(),
    val totalCount: Int = 0,
    val resultCount: Int = 0,
    val accountFilter: AccountFilter = AccountFilter.FollowHoldings,
    val holdingsActiveAccountId: Int = 0,
    val savedCustomAccountIds: Set<Int> = emptySet(),
    val accounts: List<Account> = emptyList(),
    val isMultiAccount: Boolean = false,
    val dateRangeFilter: DateRangeFilter = DateRangeFilter(),
    val groupMode: TransactionGroupMode = TransactionGroupMode.NONE,
    val sortOrder: TransactionSortOrder = TransactionSortOrder.DATE_DESC,
    val summary: TransactionSummary = TransactionSummary(),
    val groupSections: List<TransactionGroupSection> = emptyList(),
    val expandedGroupIds: Set<String> = emptySet()
)

internal fun buildTransactionDateSections(
    snapshot: TransactionListSnapshot,
    activeAccountId: Int,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault()
): List<TransactionDateSection> {
    if (snapshot.accountId != activeAccountId) return emptyList()

    val dateFormatter = SimpleDateFormat("yyyy/MM/dd (E)", locale).apply {
        this.timeZone = timeZone
    }
    val stocksByKey = snapshot.stocks.associateBy { it.toStockKey().cacheKey() }
    val dateLabels = mutableMapOf<Long, String>()
    return snapshot.transactions
        .filterNot { it.isAccountMerge }
        .map { transaction ->
            val stock = stocksByKey[transaction.toStockKey().cacheKey()]
            TransactionUiState(
                transaction = transaction,
                stockName = stock?.name ?: "",
                market = stock?.market ?: transaction.market
            )
        }
        .groupBy {
            dateLabels.getOrPut(it.transaction.date) {
                dateFormatter.format(Date(it.transaction.date))
            }
        }
        .map { (date, transactions) ->
            TransactionDateSection(
                date = date,
                transactions = transactions,
                cashFlowTotals = transactions.cashFlowTotals()
            )
        }
}

internal fun List<TransactionUiState>.cashFlowTotals(): List<TransactionDateCashFlowTotal> =
    asSequence()
        .mapNotNull { row ->
            transactionCashFlowAmount(row.transaction)
                ?.takeIf { kotlin.math.abs(it) >= 1e-6 }
                ?.let { amount -> StockMarket.normalize(row.market) to amount }
        }
        .groupBy({ it.first }, { it.second })
        .entries
        .sortedBy { (market, _) -> if (market == StockMarket.TW) 0 else 1 }
        .map { (market, amounts) ->
            val expenses = amounts.filter { it < 0.0 }.sum()
            TransactionDateCashFlowTotal(
                market = market,
                income = amounts.filter { it > 0.0 }.sum(),
                expense = if (expenses == 0.0) 0.0 else -expenses
            )
        }

internal fun filterTransactionDateSections(
    sections: List<TransactionDateSection>,
    query: String
): List<TransactionDateSection> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return sections

    return sections.mapNotNull { section ->
        val matches = section.transactions.filter { row ->
            terms.all { term ->
                row.transaction.stockCode.contains(term, ignoreCase = true) ||
                    row.stockName.contains(term, ignoreCase = true) ||
                    row.transaction.type.contains(term, ignoreCase = true) ||
                    row.transaction.note.contains(term, ignoreCase = true) ||
                    section.date.contains(term, ignoreCase = true)
            }
        }
        if (matches.isEmpty()) {
            null
        } else {
            section.copy(
                transactions = matches,
                cashFlowTotals = matches.cashFlowTotals()
            )
        }
    }
}

internal fun transactionListUiStates(
    snapshots: Flow<TransactionListSnapshot>,
    activeAccountIds: Flow<Int>,
    searchQueries: Flow<String>
): Flow<TransactionsUiState> = combine(snapshots, activeAccountIds) { snapshot, accountId ->
    if (!snapshot.isLoaded || snapshot.accountId != accountId) {
        TransactionsUiState(accountId = accountId)
    } else {
        TransactionsUiState(
            accountId = accountId,
            isLoading = false,
            sections = buildTransactionDateSections(snapshot, accountId),
            totalCount = snapshot.transactions.count { !it.isAccountMerge }
        )
    }
}.combine(searchQueries) { state, query ->
    // Typing only filters the prepared rows; stock lookups and date formatting stay upstream.
    val sections = filterTransactionDateSections(state.sections, query)
    state.copy(query = query, sections = sections, resultCount = sections.sumOf { it.transactions.size })
}.flowOn(Dispatchers.Default)

internal fun TransactionAccountFilterPreference.toAccountFilter(): AccountFilter = when (mode) {
    TransactionAccountFilterMode.FOLLOW_HOLDINGS -> AccountFilter.FollowHoldings
    TransactionAccountFilterMode.ALL -> AccountFilter.All
    TransactionAccountFilterMode.SELECTED -> AccountFilter.Selected(selectedAccountIds)
}

private data class EffectiveAccountScope(
    val accountFilter: AccountFilter,
    val savedCustomAccountIds: Set<Int>,
    val effectiveAccountIds: Set<Int>?
)

private data class PreparedAccountScopeState(
    val isLoading: Boolean,
    val hasError: Boolean = false,
    val accountFilter: AccountFilter,
    val savedCustomAccountIds: Set<Int>,
    val effectiveAccountIds: Set<Int>?,
    val accounts: List<Account>,
    val isMultiAccount: Boolean,
    val sortOrder: TransactionSortOrder,
    val preparedRows: List<PreparedTransactionRow>
)

private data class FilterPresentationParams(
    val resolvedDateFilter: ResolvedDateRangeFilter,
    val query: String,
    val groupMode: TransactionGroupMode
)

private data class ComputedTransactionsState(
    val uiState: TransactionsUiState,
    val computedEffectiveAccountIds: Set<Int>?
)

internal data class AccountsLoadState(
    val accounts: List<Account> = emptyList(),
    val isLoaded: Boolean = false,
    val hasError: Boolean = false
)

internal fun observeAccountsLoadState(
    stockDao: StockDao,
    retryGeneration: Flow<Long>,
    maxRetries: Int = 2,
    retryBaseDelayMillis: Long = 300L
): Flow<AccountsLoadState> =
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    retryGeneration.flatMapLatest { gen ->
        flow {
            if (gen > 0L) {
                emit(AccountsLoadState(isLoaded = false, hasError = false))
            }
            emitAll(
                flow { emitAll(stockDao.getAllAccountsFlow()) }
                    .map { AccountsLoadState(accounts = it, isLoaded = true, hasError = false) }
                    .retryWithBoundedBackoff(maxRetries, retryBaseDelayMillis)
                    .catch { cause ->
                        if (cause is CancellationException) throw cause
                        emit(AccountsLoadState(accounts = emptyList(), isLoaded = true, hasError = true))
                    }
            )
        }
    }

internal fun transactionsScreenUiStates(
    snapshots: Flow<MultiAccountTransactionSnapshot>,
    accountFilterPrefs: Flow<TransactionAccountFilterPreference>,
    holdingsActiveAccountIds: Flow<Int>,
    accountsFlow: Flow<List<Account>>,
    dateRangeFilters: Flow<DateRangeFilter>,
    searchQueries: Flow<String>,
    groupModes: Flow<TransactionGroupMode>,
    sortOrders: Flow<TransactionSortOrder>,
    expandedGroupIds: Flow<Set<String>>,
    valuationClock: Flow<Long> = valuationClockFlow(),
    zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    onValidGroupIdsChanged: ((Set<String>) -> Unit)? = null,
    accountsLoadFlow: Flow<AccountsLoadState> = accountsFlow.map {
        AccountsLoadState(accounts = it, isLoaded = true, hasError = false)
    }
): Flow<TransactionsUiState> {
    // Only FollowHoldings reacts to holdingsActiveAccountIds; All and Selected stay isolated.
    val effectiveAccountScopeFlow = combine(
        accountFilterPrefs,
        holdingsActiveAccountIds
    ) { pref, holdingsAccountId ->
        val accountFilter = pref.toAccountFilter()
        EffectiveAccountScope(
            accountFilter = accountFilter,
            savedCustomAccountIds = pref.selectedAccountIds,
            effectiveAccountIds = resolveEffectiveAccountIds(accountFilter, holdingsAccountId)
        )
    }.distinctUntilChanged()

    val clockDatesFlow = valuationClock
        .map { millis ->
            val zone = zoneIdProvider()
            Instant.ofEpochMilli(millis).atZone(zone).toLocalDate() to zone
        }
        .distinctUntilChanged()

    // Re-prepare rows only when timezone actually changes, never on regular 60s clock ticks.
    val clockZoneFlow = clockDatesFlow
        .map { (_, zone) -> zone }
        .distinctUntilChanged()

    val upstream = combine(
        snapshots,
        effectiveAccountScopeFlow,
        accountsLoadFlow,
        sortOrders,
        clockZoneFlow
    ) { snapshot, scope, accountsState, sortOrder, zoneId ->
        val accounts = accountsState.accounts
        val isMulti = when (val ids = scope.effectiveAccountIds) {
            null -> accounts.size > 1
            else -> ids.size > 1
        }
        if (snapshot.hasError || accountsState.hasError) {
            PreparedAccountScopeState(
                isLoading = false,
                hasError = true,
                accountFilter = scope.accountFilter,
                savedCustomAccountIds = scope.savedCustomAccountIds,
                effectiveAccountIds = scope.effectiveAccountIds,
                accounts = accounts,
                isMultiAccount = isMulti,
                sortOrder = sortOrder,
                preparedRows = emptyList()
            )
        } else if (!snapshot.isLoaded || !accountsState.isLoaded || snapshot.accountIds != scope.effectiveAccountIds) {
            PreparedAccountScopeState(
                isLoading = true,
                accountFilter = scope.accountFilter,
                savedCustomAccountIds = scope.savedCustomAccountIds,
                effectiveAccountIds = scope.effectiveAccountIds,
                accounts = accounts,
                isMultiAccount = isMulti,
                sortOrder = sortOrder,
                preparedRows = emptyList()
            )
        } else {
            val sortedTransactions = sortTransactions(snapshot.transactions, sortOrder)
            val rows = prepareTransactionRows(
                snapshot = snapshot.copy(transactions = sortedTransactions),
                accounts = accounts,
                timeZone = TimeZone.getTimeZone(zoneId)
            )
            PreparedAccountScopeState(
                isLoading = false,
                accountFilter = scope.accountFilter,
                savedCustomAccountIds = scope.savedCustomAccountIds,
                effectiveAccountIds = scope.effectiveAccountIds,
                accounts = accounts,
                isMultiAccount = isMulti,
                sortOrder = sortOrder,
                preparedRows = rows
            )
        }
    }.catch { cause ->
        if (cause is CancellationException) throw cause
        emit(
            PreparedAccountScopeState(
                isLoading = false,
                hasError = true,
                accountFilter = AccountFilter.FollowHoldings,
                savedCustomAccountIds = emptySet(),
                effectiveAccountIds = null,
                accounts = emptyList(),
                isMultiAccount = false,
                sortOrder = TransactionSortOrder.DATE_DESC,
                preparedRows = emptyList()
            )
        )
    }

    val resolvedDateFilters = combine(dateRangeFilters, clockDatesFlow) { filter, (today, zoneId) ->
        ResolvedDateRangeFilter.normalize(filter, today, zoneId)
    }.distinctUntilChanged()

    val filterParams = combine(
        resolvedDateFilters,
        searchQueries,
        groupModes
    ) { resolvedDateFilter, query, groupMode ->
        FilterPresentationParams(
            resolvedDateFilter = resolvedDateFilter,
            query = query,
            groupMode = groupMode
        )
    }

    // Data computation is completely decoupled from expandedGroupIds and holdingsActiveAccountId metadata.
    val computedDataFlow = combine(upstream, filterParams) { prepared, params ->
        val uiState = if (prepared.isLoading || prepared.hasError) {
            TransactionsUiState(
                query = params.query,
                isLoading = prepared.isLoading,
                hasError = prepared.hasError,
                accountFilter = prepared.accountFilter,
                savedCustomAccountIds = prepared.savedCustomAccountIds,
                accounts = prepared.accounts,
                isMultiAccount = prepared.isMultiAccount,
                dateRangeFilter = params.resolvedDateFilter.filter,
                groupMode = params.groupMode,
                sortOrder = prepared.sortOrder
            )
        } else {
            val dateBounds = resolveDateRangeBounds(
                filter = params.resolvedDateFilter.filter,
                today = params.resolvedDateFilter.today,
                zoneId = params.resolvedDateFilter.zoneId
            )
            val filteredRows = filterPreparedTransactionRows(
                rows = prepared.preparedRows,
                dateRange = dateBounds,
                query = params.query
            )
            val summary = calculatePreparedTransactionSummary(filteredRows)
            val dateSections = if (params.groupMode == TransactionGroupMode.NONE) {
                buildDateSectionsFromRows(filteredRows)
            } else {
                emptyList()
            }
            val groupSections = if (params.groupMode != TransactionGroupMode.NONE) {
                buildGroupSectionsFromRows(filteredRows, params.groupMode)
            } else {
                emptyList()
            }

            TransactionsUiState(
                query = params.query,
                isLoading = false,
                hasError = false,
                sections = dateSections,
                totalCount = prepared.preparedRows.size,
                resultCount = filteredRows.size,
                accountFilter = prepared.accountFilter,
                savedCustomAccountIds = prepared.savedCustomAccountIds,
                accounts = prepared.accounts,
                isMultiAccount = prepared.isMultiAccount,
                dateRangeFilter = params.resolvedDateFilter.filter,
                groupMode = params.groupMode,
                sortOrder = prepared.sortOrder,
                summary = summary,
                groupSections = groupSections
            )
        }
        ComputedTransactionsState(
            uiState = uiState,
            computedEffectiveAccountIds = prepared.effectiveAccountIds
        )
    }
        .flowOn(Dispatchers.Default)
        .onEach { computedState ->
            val computed = computedState.uiState
            if (!computed.isLoading && !computed.hasError && onValidGroupIdsChanged != null) {
                val validGroupIds = if (computed.groupMode == TransactionGroupMode.NONE) {
                    emptySet()
                } else {
                    computed.groupSections.mapTo(mutableSetOf()) { it.groupId }
                }
                onValidGroupIdsChanged(validGroupIds)
            }
        }

    return combine(
        computedDataFlow,
        expandedGroupIds,
        holdingsActiveAccountIds
    ) { computedState, expandedIds, holdingsAccountId ->
        val computed = computedState.uiState
        val expectedEffectiveIds = resolveEffectiveAccountIds(computed.accountFilter, holdingsAccountId)
        if (!computed.isLoading && !computed.hasError && computedState.computedEffectiveAccountIds != expectedEffectiveIds) {
            TransactionsUiState(
                query = computed.query,
                isLoading = true,
                hasError = false,
                accountFilter = computed.accountFilter,
                holdingsActiveAccountId = holdingsAccountId,
                savedCustomAccountIds = computed.savedCustomAccountIds,
                accounts = computed.accounts,
                isMultiAccount = isMultiAccountScope(computed.accountFilter, holdingsAccountId, computed.accounts.size),
                dateRangeFilter = computed.dateRangeFilter,
                groupMode = computed.groupMode,
                sortOrder = computed.sortOrder,
                expandedGroupIds = emptySet()
            )
        } else {
            val activeExpanded = if (computed.isLoading || computed.hasError || computed.groupMode == TransactionGroupMode.NONE) {
                emptySet()
            } else {
                val validIds = computed.groupSections.mapTo(mutableSetOf()) { it.groupId }
                expandedIds.intersect(validIds)
            }
            computed.copy(
                accountId = holdingsAccountId,
                holdingsActiveAccountId = holdingsAccountId,
                expandedGroupIds = activeExpanded
            )
        }
    }
}

class TransactionsViewModel(
    stockDao: StockDao,
    private val transactionListRepository: TransactionListRepository,
    private val settingsDataStore: SettingsDataStore,
    valuationClock: Flow<Long> = valuationClockFlow(),
    zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    maxRetries: Int = 2,
    retryBaseDelayMillis: Long = 300L
) : ViewModel() {

    private val accountsRetryGeneration = MutableStateFlow(0L)

    private val accountsLoadStateFlow: StateFlow<AccountsLoadState> = observeAccountsLoadState(
        stockDao = stockDao,
        retryGeneration = accountsRetryGeneration,
        maxRetries = maxRetries,
        retryBaseDelayMillis = retryBaseDelayMillis
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = AccountsLoadState()
    )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _dateRangeFilter = MutableStateFlow(DateRangeFilter())
    private val _expandedGroupIds = MutableStateFlow<Set<String>>(emptySet())

    init {
        viewModelScope.launch {
            combine(
                accountsLoadStateFlow,
                settingsDataStore.transactionsAccountFilterPreferenceFlow
            ) { accountsState, pref ->
                accountsState to pref
            }.collect { (accountsState, pref) ->
                if (!accountsState.isLoaded || accountsState.hasError) return@collect
                val validIds = accountsState.accounts.mapTo(mutableSetOf()) { it.id }
                val prunedIds = pref.selectedAccountIds.intersect(validIds)
                val nextMode = if (
                    pref.mode == TransactionAccountFilterMode.SELECTED &&
                    prunedIds.isEmpty()
                ) {
                    TransactionAccountFilterMode.FOLLOW_HOLDINGS
                } else {
                    pref.mode
                }
                if (prunedIds != pref.selectedAccountIds || nextMode != pref.mode) {
                    settingsDataStore.setTransactionsAccountFilter(nextMode, prunedIds)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun applyAccountFilter(
        mode: TransactionAccountFilterMode,
        selectedAccountIds: Set<Int>
    ) {
        viewModelScope.launch {
            settingsDataStore.setTransactionsAccountFilter(mode, selectedAccountIds)
        }
    }

    fun applyDateRangeFilter(filter: DateRangeFilter) {
        _dateRangeFilter.value = filter
    }

    fun selectGroupMode(mode: TransactionGroupMode) {
        if (uiState.value.groupMode != mode) {
            _expandedGroupIds.value = emptySet()
        }
        viewModelScope.launch {
            settingsDataStore.setTransactionsGroupMode(mode)
        }
    }

    fun selectSortOrder(order: TransactionSortOrder) {
        viewModelScope.launch {
            settingsDataStore.setTransactionsSortOrder(order)
        }
    }

    fun toggleGroupExpanded(groupId: String) {
        _expandedGroupIds.update { current ->
            if (groupId in current) current - groupId else current + groupId
        }
    }

    fun expandAllGroups() {
        val allIds = uiState.value.groupSections.mapTo(mutableSetOf()) { it.groupId }
        _expandedGroupIds.value = allIds
    }

    fun collapseAllGroups() {
        _expandedGroupIds.value = emptySet()
    }

    fun retry() {
        accountsRetryGeneration.update { it + 1L }
        transactionListRepository.retry()
    }

    val uiState: StateFlow<TransactionsUiState> = transactionsScreenUiStates(
        snapshots = transactionListRepository.multiAccountSnapshot,
        accountFilterPrefs = settingsDataStore.transactionsAccountFilterPreferenceFlow,
        holdingsActiveAccountIds = settingsDataStore.activeAccountIdFlow,
        accountsFlow = accountsLoadStateFlow.map { it.accounts },
        dateRangeFilters = _dateRangeFilter,
        searchQueries = searchQuery,
        groupModes = settingsDataStore.transactionsGroupModeFlow,
        sortOrders = settingsDataStore.transactionsSortOrderFlow,
        expandedGroupIds = _expandedGroupIds,
        valuationClock = valuationClock,
        zoneIdProvider = zoneIdProvider,
        onValidGroupIdsChanged = { validIds ->
            _expandedGroupIds.update { current ->
                if (current.isEmpty()) current else current.intersect(validIds)
            }
        },
        accountsLoadFlow = accountsLoadStateFlow
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = TransactionsUiState()
    )
}
