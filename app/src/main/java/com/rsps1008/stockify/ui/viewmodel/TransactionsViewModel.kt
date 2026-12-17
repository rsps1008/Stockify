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
import com.rsps1008.stockify.data.toStockKey
import com.rsps1008.stockify.ui.screens.TransactionUiState
import com.rsps1008.stockify.ui.screens.transactionCashFlowAmount
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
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

private data class PreparedAccountScopeState(
    val isLoading: Boolean,
    val hasError: Boolean = false,
    val accountFilter: AccountFilter,
    val holdingsActiveAccountId: Int,
    val savedCustomAccountIds: Set<Int>,
    val accounts: List<Account>,
    val isMultiAccount: Boolean,
    val sortOrder: TransactionSortOrder,
    val preparedRows: List<PreparedTransactionRow>
)

private data class FilterPresentationParams(
    val dateRangeFilter: DateRangeFilter,
    val query: String,
    val groupMode: TransactionGroupMode,
    val expandedGroupIds: Set<String>
)

internal fun transactionsScreenUiStates(
    snapshots: Flow<MultiAccountTransactionSnapshot>,
    accountFilterPrefs: Flow<TransactionAccountFilterPreference>,
    holdingsActiveAccountIds: Flow<Int>,
    accountsFlow: Flow<List<Account>>,
    dateRangeFilters: Flow<DateRangeFilter>,
    searchQueries: Flow<String>,
    groupModes: Flow<TransactionGroupMode>,
    sortOrders: Flow<TransactionSortOrder>,
    expandedGroupIds: Flow<Set<String>>
): Flow<TransactionsUiState> {
    val upstream = combine(
        snapshots,
        accountFilterPrefs,
        holdingsActiveAccountIds,
        accountsFlow,
        sortOrders
    ) { snapshot, pref, holdingsAccountId, accounts, sortOrder ->
        val accountFilter = pref.toAccountFilter()
        val effectiveIds = resolveEffectiveAccountIds(accountFilter, holdingsAccountId)
        val isMulti = isMultiAccountScope(accountFilter, holdingsAccountId, accounts.size)
        if (!snapshot.isLoaded || snapshot.accountIds != effectiveIds) {
            PreparedAccountScopeState(
                isLoading = true,
                accountFilter = accountFilter,
                holdingsActiveAccountId = holdingsAccountId,
                savedCustomAccountIds = pref.selectedAccountIds,
                accounts = accounts,
                isMultiAccount = isMulti,
                sortOrder = sortOrder,
                preparedRows = emptyList()
            )
        } else {
            val sortedTransactions = sortTransactions(snapshot.transactions, sortOrder)
            val rows = prepareTransactionRows(
                snapshot = snapshot.copy(transactions = sortedTransactions),
                accounts = accounts
            )
            PreparedAccountScopeState(
                isLoading = false,
                accountFilter = accountFilter,
                holdingsActiveAccountId = holdingsAccountId,
                savedCustomAccountIds = pref.selectedAccountIds,
                accounts = accounts,
                isMultiAccount = isMulti,
                sortOrder = sortOrder,
                preparedRows = rows
            )
        }
    }.catch {
        emit(
            PreparedAccountScopeState(
                isLoading = false,
                hasError = true,
                accountFilter = AccountFilter.FollowHoldings,
                holdingsActiveAccountId = 0,
                savedCustomAccountIds = emptySet(),
                accounts = emptyList(),
                isMultiAccount = false,
                sortOrder = TransactionSortOrder.DATE_DESC,
                preparedRows = emptyList()
            )
        )
    }

    val filterParams = combine(
        dateRangeFilters,
        searchQueries,
        groupModes,
        expandedGroupIds
    ) { dateRangeFilter, query, groupMode, expandedIds ->
        FilterPresentationParams(
            dateRangeFilter = dateRangeFilter,
            query = query,
            groupMode = groupMode,
            expandedGroupIds = expandedIds
        )
    }

    return combine(upstream, filterParams) { prepared, params ->
        if (prepared.isLoading || prepared.hasError) {
            TransactionsUiState(
                accountId = prepared.holdingsActiveAccountId,
                query = params.query,
                isLoading = prepared.isLoading,
                hasError = prepared.hasError,
                accountFilter = prepared.accountFilter,
                holdingsActiveAccountId = prepared.holdingsActiveAccountId,
                savedCustomAccountIds = prepared.savedCustomAccountIds,
                accounts = prepared.accounts,
                isMultiAccount = prepared.isMultiAccount,
                dateRangeFilter = params.dateRangeFilter,
                groupMode = params.groupMode,
                sortOrder = prepared.sortOrder,
                expandedGroupIds = emptySet()
            )
        } else {
            val dateBounds = resolveDateRangeBounds(params.dateRangeFilter)
            val filteredRows = filterPreparedTransactionRows(
                rows = prepared.preparedRows,
                dateRange = dateBounds,
                query = params.query
            )
            val summary = calculateTransactionSummary(filteredRows.map { it.uiState })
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
            val validGroupIds = groupSections.mapTo(mutableSetOf()) { it.groupId }
            val activeExpandedIds = params.expandedGroupIds.intersect(validGroupIds)

            TransactionsUiState(
                accountId = prepared.holdingsActiveAccountId,
                query = params.query,
                isLoading = false,
                hasError = false,
                sections = dateSections,
                totalCount = prepared.preparedRows.size,
                resultCount = filteredRows.size,
                accountFilter = prepared.accountFilter,
                holdingsActiveAccountId = prepared.holdingsActiveAccountId,
                savedCustomAccountIds = prepared.savedCustomAccountIds,
                accounts = prepared.accounts,
                isMultiAccount = prepared.isMultiAccount,
                dateRangeFilter = params.dateRangeFilter,
                groupMode = params.groupMode,
                sortOrder = prepared.sortOrder,
                summary = summary,
                groupSections = groupSections,
                expandedGroupIds = activeExpandedIds
            )
        }
    }.flowOn(Dispatchers.Default)
}

class TransactionsViewModel(
    stockDao: StockDao,
    transactionListRepository: TransactionListRepository,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    private val accountsFlow = stockDao.getAllAccountsFlow()
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            replay = 1
        )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _dateRangeFilter = MutableStateFlow(DateRangeFilter())
    private val _expandedGroupIds = MutableStateFlow<Set<String>>(emptySet())

    init {
        viewModelScope.launch {
            combine(
                accountsFlow,
                settingsDataStore.transactionsAccountFilterPreferenceFlow
            ) { accountList, pref ->
                accountList to pref
            }.collect { (accountList, pref) ->
                val validIds = accountList.mapTo(mutableSetOf()) { it.id }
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

    val uiState: StateFlow<TransactionsUiState> = transactionsScreenUiStates(
        snapshots = transactionListRepository.multiAccountSnapshot,
        accountFilterPrefs = settingsDataStore.transactionsAccountFilterPreferenceFlow,
        holdingsActiveAccountIds = settingsDataStore.activeAccountIdFlow,
        accountsFlow = accountsFlow,
        dateRangeFilters = _dateRangeFilter,
        searchQueries = searchQuery,
        groupModes = settingsDataStore.transactionsGroupModeFlow,
        sortOrders = settingsDataStore.transactionsSortOrderFlow,
        expandedGroupIds = _expandedGroupIds
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = TransactionsUiState()
    )
}
