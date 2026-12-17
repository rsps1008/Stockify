package com.rsps1008.stockify.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.rsps1008.stockify.R
import com.rsps1008.stockify.StockifyApplication
import com.rsps1008.stockify.data.AccountFilter
import com.rsps1008.stockify.data.HoldingCalculationSupport
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.TransactionAccountFilterMode
import com.rsps1008.stockify.data.TransactionDateFilterMode
import com.rsps1008.stockify.data.TransactionGroupMode
import com.rsps1008.stockify.data.TransactionSortOrder
import com.rsps1008.stockify.data.formatMarketAmount
import com.rsps1008.stockify.data.formatShareCount
import com.rsps1008.stockify.ui.navigation.Screen
import com.rsps1008.stockify.ui.theme.StockifyAppTheme
import com.rsps1008.stockify.ui.viewmodel.DateRangeFilter
import com.rsps1008.stockify.ui.viewmodel.TransactionDateCashFlowTotal
import com.rsps1008.stockify.ui.viewmodel.TransactionGroupSection
import com.rsps1008.stockify.ui.viewmodel.TransactionMarketSummary
import com.rsps1008.stockify.ui.viewmodel.TransactionSummary
import com.rsps1008.stockify.ui.viewmodel.TransactionsUiState
import com.rsps1008.stockify.ui.viewmodel.TransactionsViewModel
import com.rsps1008.stockify.ui.viewmodel.ViewModelFactory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun TransactionsScreen(navController: NavController) {
    val application = LocalContext.current.applicationContext as StockifyApplication
    val viewModel: TransactionsViewModel = viewModel(
        factory = ViewModelFactory(
            stockDao = application.database.stockDao(),
            settingsDataStore = application.settingsDataStore,
            transactionListRepository = application.transactionListRepository
        )
    )
    val uiState by viewModel.uiState.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()

    TransactionsContent(
        uiState = uiState,
        searchQuery = searchQuery,
        onSearchQueryChange = viewModel::updateSearchQuery,
        onAddTransaction = { navController.navigate(Screen.AddTransaction.createRoute()) },
        onTransactionClick = { navController.navigate(Screen.TransactionDetail.createRoute(it)) },
        onApplyAccountFilter = viewModel::applyAccountFilter,
        onApplyDateRangeFilter = viewModel::applyDateRangeFilter,
        onSelectGroupMode = viewModel::selectGroupMode,
        onSelectSortOrder = viewModel::selectSortOrder,
        onToggleGroupExpanded = viewModel::toggleGroupExpanded,
        onExpandAllGroups = viewModel::expandAllGroups,
        onCollapseAllGroups = viewModel::collapseAllGroups,
        onRetry = viewModel::retry
    )
}

@Composable
internal fun TransactionsContent(
    uiState: TransactionsUiState,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddTransaction: () -> Unit,
    onTransactionClick: (Int) -> Unit,
    onApplyAccountFilter: (TransactionAccountFilterMode, Set<Int>) -> Unit = { _, _ -> },
    onApplyDateRangeFilter: (DateRangeFilter) -> Unit = {},
    onSelectGroupMode: (TransactionGroupMode) -> Unit = {},
    onSelectSortOrder: (TransactionSortOrder) -> Unit = {},
    onToggleGroupExpanded: (String) -> Unit = {},
    onExpandAllGroups: () -> Unit = {},
    onCollapseAllGroups: () -> Unit = {},
    onRetry: () -> Unit = {}
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TransactionsBody(
            uiState = uiState,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            onAddTransaction = onAddTransaction,
            onTransactionClick = onTransactionClick,
            onApplyAccountFilter = onApplyAccountFilter,
            onApplyDateRangeFilter = onApplyDateRangeFilter,
            onSelectGroupMode = onSelectGroupMode,
            onSelectSortOrder = onSelectSortOrder,
            onToggleGroupExpanded = onToggleGroupExpanded,
            onExpandAllGroups = onExpandAllGroups,
            onCollapseAllGroups = onCollapseAllGroups,
            onRetry = onRetry,
            compactLayout = maxHeight < 400.dp
        )
    }
}

@Composable
private fun TransactionsBody(
    uiState: TransactionsUiState,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddTransaction: () -> Unit,
    onTransactionClick: (Int) -> Unit,
    onApplyAccountFilter: (TransactionAccountFilterMode, Set<Int>) -> Unit,
    onApplyDateRangeFilter: (DateRangeFilter) -> Unit,
    onSelectGroupMode: (TransactionGroupMode) -> Unit,
    onSelectSortOrder: (TransactionSortOrder) -> Unit,
    onToggleGroupExpanded: (String) -> Unit,
    onExpandAllGroups: () -> Unit,
    onCollapseAllGroups: () -> Unit,
    onRetry: () -> Unit,
    compactLayout: Boolean
) {
    val focusManager = LocalFocusManager.current
    var showAccountSheet by remember { mutableStateOf(false) }
    var showDateSheet by remember { mutableStateOf(false) }
    var isSummaryExpanded by rememberSaveable { mutableStateOf(true) }

    val accountFilterText = resolveAccountFilterDisplayText(uiState)
    val dateFilterText = resolveDateFilterDisplayText(uiState.dateRangeFilter)

    Column(modifier = Modifier.fillMaxSize()) {
        if (!compactLayout) {
            TransactionsTopHeader(
                sortOrder = uiState.sortOrder,
                onSelectSortOrder = onSelectSortOrder
            )
            Spacer(modifier = Modifier.height(6.dp))
            FilterChipsRow(
                accountText = accountFilterText,
                dateText = dateFilterText,
                onAccountClick = { showAccountSheet = true },
                onDateClick = { showDateSheet = true }
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else {
            Spacer(modifier = Modifier.height(8.dp))
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = {
                Text(
                    text = stringResource(R.string.transactions_search_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.transactions_search_clear_cd)
                        )
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )

        if (!compactLayout) {
            Spacer(modifier = Modifier.height(6.dp))
            GroupModeSegmentedRow(
                selectedMode = uiState.groupMode,
                onSelectMode = onSelectGroupMode
            )
            if (!uiState.isLoading && !uiState.hasError) {
                Spacer(modifier = Modifier.height(6.dp))
                GlobalSummaryCard(
                    summary = uiState.summary,
                    isExpanded = isSummaryExpanded,
                    onToggleExpanded = { isSummaryExpanded = !isSummaryExpanded },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            if (!uiState.isLoading && !uiState.hasError &&
                uiState.groupMode != TransactionGroupMode.NONE &&
                uiState.groupSections.isNotEmpty()
            ) {
                GroupExpandCollapseBar(
                    groupCount = uiState.groupSections.size,
                    onExpandAll = onExpandAllGroups,
                    onCollapseAll = onCollapseAllGroups
                )
            }
        }

        val hasItems = if (uiState.groupMode == TransactionGroupMode.NONE) {
            uiState.sections.isNotEmpty()
        } else {
            uiState.groupSections.isNotEmpty()
        }

        if (uiState.isLoading || uiState.hasError || !hasItems) {
            if (compactLayout) {
                TransactionsTopHeader(
                    sortOrder = uiState.sortOrder,
                    onSelectSortOrder = onSelectSortOrder
                )
                Spacer(modifier = Modifier.height(6.dp))
                FilterChipsRow(
                    accountText = accountFilterText,
                    dateText = dateFilterText,
                    onAccountClick = { showAccountSheet = true },
                    onDateClick = { showDateSheet = true }
                )
                Spacer(modifier = Modifier.height(6.dp))
                GroupModeSegmentedRow(
                    selectedMode = uiState.groupMode,
                    onSelectMode = onSelectGroupMode
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val isPlainAccountEmpty = !uiState.isLoading &&
                        !uiState.hasError &&
                        uiState.totalCount == 0 &&
                        uiState.accountFilter == AccountFilter.FollowHoldings &&
                        uiState.dateRangeFilter.mode == TransactionDateFilterMode.ALL &&
                        uiState.query.isBlank()
                    Text(
                        text = when {
                            uiState.isLoading -> stringResource(R.string.transactions_loading)
                            uiState.hasError -> stringResource(R.string.transactions_error)
                            isPlainAccountEmpty -> stringResource(R.string.transactions_empty_account)
                            else -> stringResource(R.string.transactions_empty_filtered)
                        },
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (uiState.hasError) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = {
                            focusManager.clearFocus()
                            onRetry()
                        }) {
                            Text(stringResource(R.string.transactions_action_retry))
                        }
                    } else if (!uiState.isLoading) {
                        Spacer(modifier = Modifier.height(8.dp))
                        when {
                            isPlainAccountEmpty -> {
                                TextButton(onClick = {
                                    focusManager.clearFocus()
                                    onAddTransaction()
                                }) {
                                    Text(stringResource(R.string.transactions_action_add))
                                }
                            }
                            uiState.query.isNotBlank() -> {
                                TextButton(onClick = {
                                    focusManager.clearFocus()
                                    onSearchQueryChange("")
                                }) {
                                    Text(stringResource(R.string.transactions_action_clear_search))
                                }
                            }
                            else -> {
                                TextButton(onClick = {
                                    focusManager.clearFocus()
                                    onApplyDateRangeFilter(DateRangeFilter())
                                    onApplyAccountFilter(
                                        TransactionAccountFilterMode.FOLLOW_HOLDINGS,
                                        uiState.savedCustomAccountIds
                                    )
                                }) {
                                    Text(stringResource(R.string.transactions_action_clear_filters))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (!compactLayout && uiState.groupMode == TransactionGroupMode.NONE) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    TransactionsListHeader()
                }
            }
            val effectiveScopeHoldingsId = if (uiState.accountFilter == AccountFilter.FollowHoldings) {
                uiState.holdingsActiveAccountId
            } else {
                0
            }
            val listKey = remember(
                uiState.accountFilter,
                effectiveScopeHoldingsId,
                uiState.dateRangeFilter,
                uiState.query,
                uiState.groupMode,
                uiState.sortOrder
            ) {
                "${uiState.accountFilter}:$effectiveScopeHoldingsId:${uiState.dateRangeFilter}:${uiState.query}:${uiState.groupMode}:${uiState.sortOrder}"
            }
            key(listKey) {
                val listState = rememberLazyListState()
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp)
                ) {
                    if (compactLayout) {
                        item(key = "compact_controls", contentType = "compact_controls") {
                            Column(modifier = Modifier.padding(top = 8.dp)) {
                                TransactionsTopHeader(
                                    sortOrder = uiState.sortOrder,
                                    onSelectSortOrder = onSelectSortOrder,
                                    horizontalPadding = 0.dp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                FilterChipsRow(
                                    accountText = accountFilterText,
                                    dateText = dateFilterText,
                                    onAccountClick = { showAccountSheet = true },
                                    onDateClick = { showDateSheet = true },
                                    horizontalPadding = 0.dp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                GroupModeSegmentedRow(
                                    selectedMode = uiState.groupMode,
                                    onSelectMode = onSelectGroupMode,
                                    horizontalPadding = 0.dp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                GlobalSummaryCard(
                                    summary = uiState.summary,
                                    isExpanded = isSummaryExpanded,
                                    onToggleExpanded = { isSummaryExpanded = !isSummaryExpanded }
                                )
                                if (uiState.groupMode != TransactionGroupMode.NONE && uiState.groupSections.isNotEmpty()) {
                                    GroupExpandCollapseBar(
                                        groupCount = uiState.groupSections.size,
                                        onExpandAll = onExpandAllGroups,
                                        onCollapseAll = onCollapseAllGroups,
                                        horizontalPadding = 0.dp
                                    )
                                }
                                if (uiState.groupMode == TransactionGroupMode.NONE) {
                                    TransactionsListHeader()
                                }
                            }
                        }
                    }

                    if (uiState.groupMode == TransactionGroupMode.NONE) {
                        uiState.sections.forEach { section ->
                            item(key = "date:${section.date}", contentType = "date") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = section.date,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    DailyCashFlowTotals(section.cashFlowTotals)
                                }
                            }
                            items(
                                items = section.transactions,
                                key = { it.transaction.id },
                                contentType = { "transaction" }
                            ) { transaction ->
                                TransactionRow(
                                    transaction = transaction,
                                    showAccountName = uiState.isMultiAccount
                                ) {
                                    focusManager.clearFocus()
                                    onTransactionClick(it)
                                }
                            }
                        }
                    } else {
                        uiState.groupSections.forEach { group ->
                            val isExpanded = group.groupId in uiState.expandedGroupIds
                            item(key = "group:${group.groupId}", contentType = "group_header") {
                                GroupSectionHeaderCard(
                                    group = group,
                                    isExpanded = isExpanded,
                                    onToggle = { onToggleGroupExpanded(group.groupId) }
                                )
                            }
                            if (isExpanded) {
                                val showTxDate = uiState.groupMode == TransactionGroupMode.YEAR ||
                                    uiState.groupMode == TransactionGroupMode.MONTH
                                items(
                                    items = group.transactions,
                                    key = { "${group.groupId}:${it.transaction.id}" },
                                    contentType = { "group_transaction" }
                                ) { transaction ->
                                    TransactionRow(
                                        transaction = transaction,
                                        showAccountName = uiState.isMultiAccount,
                                        showDate = showTxDate
                                    ) {
                                        focusManager.clearFocus()
                                        onTransactionClick(it)
                                    }
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAccountSheet) {
        AccountFilterBottomSheet(
            currentFilter = uiState.accountFilter,
            savedCustomAccountIds = uiState.savedCustomAccountIds,
            holdingsActiveAccountId = uiState.holdingsActiveAccountId,
            accounts = uiState.accounts,
            onApply = onApplyAccountFilter,
            onDismiss = { showAccountSheet = false }
        )
    }

    if (showDateSheet) {
        DateRangeFilterBottomSheet(
            currentFilter = uiState.dateRangeFilter,
            onApply = onApplyDateRangeFilter,
            onDismiss = { showDateSheet = false }
        )
    }
}

@Composable
private fun TransactionsTopHeader(
    sortOrder: TransactionSortOrder,
    onSelectSortOrder: (TransactionSortOrder) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp
) {
    var showSortMenu by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.transactions_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Box {
            IconButton(onClick = { showSortMenu = true }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Sort,
                    contentDescription = stringResource(R.string.transactions_sort_desc_cd)
                )
            }
            DropdownMenu(
                expanded = showSortMenu,
                onDismissRequest = { showSortMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.transactions_sort_date_desc)) },
                    trailingIcon = {
                        if (sortOrder == TransactionSortOrder.DATE_DESC) {
                            Icon(Icons.Default.Check, contentDescription = null)
                        }
                    },
                    onClick = {
                        onSelectSortOrder(TransactionSortOrder.DATE_DESC)
                        showSortMenu = false
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.transactions_sort_date_asc)) },
                    trailingIcon = {
                        if (sortOrder == TransactionSortOrder.DATE_ASC) {
                            Icon(Icons.Default.Check, contentDescription = null)
                        }
                    },
                    onClick = {
                        onSelectSortOrder(TransactionSortOrder.DATE_ASC)
                        showSortMenu = false
                    }
                )
            }
        }
    }
}

@Composable
private fun FilterChipsRow(
    accountText: String,
    dateText: String,
    onAccountClick: () -> Unit,
    onDateClick: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterSelectorBox(
            label = stringResource(R.string.transactions_filter_account_label),
            value = accountText,
            onClick = onAccountClick,
            modifier = Modifier.weight(1f)
        )
        FilterSelectorBox(
            label = stringResource(R.string.transactions_filter_date_label),
            value = dateText,
            onClick = onDateClick,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FilterSelectorBox(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GroupModeSegmentedRow(
    selectedMode: TransactionGroupMode,
    onSelectMode: (TransactionGroupMode) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp
) {
    val options = listOf(
        TransactionGroupMode.NONE to R.string.transactions_mode_list,
        TransactionGroupMode.YEAR to R.string.transactions_mode_year,
        TransactionGroupMode.MONTH to R.string.transactions_mode_month,
        TransactionGroupMode.DAY to R.string.transactions_mode_day
    )
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
    ) {
        options.forEachIndexed { index, (mode, labelRes) ->
            val shape = when (index) {
                0 -> RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)
                options.lastIndex -> RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)
                else -> RoundedCornerShape(0.dp)
            }
            SegmentedButton(
                shape = shape,
                selected = selectedMode == mode,
                onClick = { onSelectMode(mode) },
                icon = {},
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                modifier = Modifier.defaultMinSize(minHeight = 32.dp)
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun GlobalSummaryCard(
    summary: TransactionSummary,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(durationMillis = 280))
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = if (isExpanded) 10.dp else 4.dp
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(
                        R.string.transactions_summary_matching_count,
                        summary.transactionCount
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (isExpanded) {
                        Icons.Default.ArrowDropUp
                    } else {
                        Icons.Default.ArrowDropDown
                    },
                    contentDescription = stringResource(
                        if (isExpanded) {
                            R.string.transactions_group_collapse_cd
                        } else {
                            R.string.transactions_group_expand_cd
                        }
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isExpanded) {
                Spacer(modifier = Modifier.height(6.dp))
                SummaryAmountsBlock(marketSummaries = summary.marketSummaries)
            }
        }
    }
}

@Composable
private fun SummaryAmountsBlock(
    marketSummaries: List<TransactionMarketSummary>
) {
    val displayRows = if (marketSummaries.isEmpty()) {
        listOf(TransactionMarketSummary(StockMarket.TW, 0.0, 0.0, 0.0))
    } else {
        marketSummaries
    }
    val showMarketTag = displayRows.size > 1

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val useStackedRows = maxWidth < 320.dp || LocalDensity.current.fontScale > 1.2f
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (useStackedRows) {
                displayRows.forEach { marketSummary ->
                    val prefix = when {
                        marketSummary.market == StockMarket.US -> "US$"
                        showMarketTag -> "NT$"
                        else -> "$"
                    }
                    SummaryKeyValueRow(
                        label = stringResource(R.string.transactions_summary_buy_amount),
                        value = "$prefix${formatMarketAmount(marketSummary.buyAmount, marketSummary.market)}"
                    )
                    SummaryKeyValueRow(
                        label = stringResource(R.string.transactions_summary_sell_amount),
                        value = "$prefix${formatMarketAmount(marketSummary.sellAmount, marketSummary.market)}"
                    )
                    SummaryKeyValueRow(
                        label = stringResource(R.string.transactions_summary_dividend_income),
                        value = "$prefix${formatMarketAmount(marketSummary.dividendIncome, marketSummary.market)}"
                    )
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.transactions_summary_buy_amount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.transactions_summary_sell_amount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.transactions_summary_dividend_income),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
                displayRows.forEach { marketSummary ->
                    val prefix = when {
                        marketSummary.market == StockMarket.US -> "US$"
                        showMarketTag -> "NT$"
                        else -> "$"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AutoResizeSummaryAmountText(
                            text = "$prefix${formatMarketAmount(marketSummary.buyAmount, marketSummary.market)}",
                            modifier = Modifier.weight(1f)
                        )
                        AutoResizeSummaryAmountText(
                            text = "$prefix${formatMarketAmount(marketSummary.sellAmount, marketSummary.market)}",
                            modifier = Modifier.weight(1f)
                        )
                        AutoResizeSummaryAmountText(
                            text = "$prefix${formatMarketAmount(marketSummary.dividendIncome, marketSummary.market)}",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryKeyValueRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            softWrap = true,
            maxLines = Int.MAX_VALUE
        )
    }
}

@Composable
private fun AutoResizeSummaryAmountText(
    text: String,
    modifier: Modifier = Modifier,
    maxTextSize: Float = 14f,
    minTextSize: Float = 9.5f
) {
    var textSize by remember(text) { mutableStateOf(maxTextSize) }

    Text(
        text = text,
        fontSize = textSize.sp,
        fontWeight = FontWeight.Medium,
        maxLines = if (textSize <= minTextSize) Int.MAX_VALUE else 1,
        softWrap = textSize <= minTextSize,
        overflow = TextOverflow.Visible,
        modifier = modifier,
        onTextLayout = { result ->
            if (result.didOverflowWidth && textSize > minTextSize) {
                textSize = (textSize - 0.5f).coerceAtLeast(minTextSize)
            }
        }
    )
}

@Composable
private fun GroupExpandCollapseBar(
    groupCount: Int,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.transactions_group_count, groupCount),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onExpandAll) {
            Text(stringResource(R.string.transactions_group_expand_all))
        }
        TextButton(onClick = onCollapseAll) {
            Text(stringResource(R.string.transactions_group_collapse_all))
        }
    }
}

@Composable
private fun GroupSectionHeaderCard(
    group: TransactionGroupSection,
    isExpanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            R.string.transactions_group_tx_count,
                            group.summary.transactionCount
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (isExpanded) {
                        Icons.Default.KeyboardArrowUp
                    } else {
                        Icons.Default.KeyboardArrowDown
                    },
                    contentDescription = stringResource(
                        if (isExpanded) {
                            R.string.transactions_group_collapse_cd
                        } else {
                            R.string.transactions_group_expand_cd
                        }
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            SummaryAmountsBlock(marketSummaries = group.summary.marketSummaries)
        }
    }
}

@Composable
private fun resolveAccountFilterDisplayText(uiState: TransactionsUiState): String {
    val allLabel = stringResource(R.string.transactions_filter_account_all)
    val defaultName = stringResource(R.string.transactions_filter_account_default_name)
    return when (val filter = uiState.accountFilter) {
        AccountFilter.FollowHoldings -> {
            val targetName = if (uiState.holdingsActiveAccountId <= 0) {
                allLabel
            } else {
                uiState.accounts.find { it.id == uiState.holdingsActiveAccountId }?.name
                    ?: defaultName
            }
            stringResource(R.string.transactions_filter_account_follow_format, targetName)
        }
        AccountFilter.All -> allLabel
        is AccountFilter.Selected -> {
            when (filter.accountIds.size) {
                0 -> allLabel
                1 -> {
                    val id = filter.accountIds.first()
                    uiState.accounts.find { it.id == id }?.name ?: defaultName
                }
                else -> stringResource(
                    R.string.transactions_filter_account_selected_count,
                    filter.accountIds.size
                )
            }
        }
    }
}

@Composable
private fun resolveDateFilterDisplayText(filter: DateRangeFilter): String {
    val formatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    return when (filter.mode) {
        TransactionDateFilterMode.ALL -> stringResource(R.string.transactions_filter_date_all)
        TransactionDateFilterMode.THIS_MONTH -> stringResource(R.string.transactions_filter_date_this_month)
        TransactionDateFilterMode.LAST_MONTH -> stringResource(R.string.transactions_filter_date_last_month)
        TransactionDateFilterMode.THIS_YEAR -> stringResource(R.string.transactions_filter_date_this_year)
        TransactionDateFilterMode.LAST_YEAR -> stringResource(R.string.transactions_filter_date_last_year)
        TransactionDateFilterMode.CUSTOM -> {
            val start = filter.customStartMillis
            val end = filter.customEndMillis
            if (start != null && end != null) {
                val zoneId = ZoneId.systemDefault()
                val startText = Instant.ofEpochMilli(start).atZone(zoneId).toLocalDate().format(formatter)
                val endText = Instant.ofEpochMilli(end).atZone(zoneId).toLocalDate().format(formatter)
                "$startText - $endText"
            } else {
                stringResource(R.string.transactions_filter_date_custom)
            }
        }
    }
}

@Composable
private fun DailyCashFlowTotals(totals: List<TransactionDateCashFlowTotal>) {
    if (totals.isEmpty()) return

    Column(horizontalAlignment = Alignment.End) {
        totals.forEach { total ->
            val currencyPrefix = if (total.market == "US") "\$" else ""
            val summary = buildList {
                if (total.income > 0.0) {
                    add("收入: $currencyPrefix${formatMarketAmount(total.income, total.market)}")
                }
                if (total.expense > 0.0) {
                    add("支出: $currencyPrefix${formatMarketAmount(total.expense, total.market)}")
                }
            }.joinToString("　")
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End
            )
        }
    }
}

@Composable
private fun TransactionsListHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = "股票", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1.5f))
        Text(text = "交易", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1.5f), textAlign = TextAlign.Center)
        Text(text = "股價", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        Text(text = "收支", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
    }
}

@Composable
private fun TransactionRow(
    transaction: TransactionUiState,
    showAccountName: Boolean = false,
    showDate: Boolean = false,
    onTransactionClick: (Int) -> Unit
) {
    val dividendAmount = HoldingCalculationSupport.resolveDividendIncome(transaction.transaction)
    val amountText = when (transaction.transaction.type) {
        "買進" -> formatMarketAmount(-transaction.transaction.expense, transaction.market)
        "融資買進" -> {
            val selfFunded = if (transaction.transaction.marginSelfFundedOverridden) {
                transaction.transaction.marginSelfFunded
            } else {
                transaction.transaction.expense - transaction.transaction.marginPrincipal
            }
            formatMarketAmount(-selfFunded, transaction.market)
        }
        "賣出" -> formatMarketAmount(
            transaction.transaction.income - transaction.transaction.marginRepayment - transaction.transaction.marginActualInterest,
            transaction.market
        )
        "融券賣出" -> formatMarketAmount(transaction.transaction.income, transaction.market)
        "買券還券" -> formatMarketAmount(-transaction.transaction.expense, transaction.market)
        "融券補償" -> formatMarketAmount(-transaction.transaction.shortCompensation, transaction.market)
        "配息" -> formatMarketAmount(dividendAmount, transaction.market)
        "配股" -> "0"
        "減資" -> String.format(Locale.US, "%,.0f", transaction.transaction.cashReturned)
        "分割" -> "-"
        "融資還款" -> formatMarketAmount(
            -(transaction.transaction.marginRepayment + transaction.transaction.marginActualInterest),
            transaction.market
        )
        else -> ""
    }

    val cashFlowAmount = transactionCashFlowAmount(transaction.transaction)
    val amountColor = when {
        cashFlowAmount == null || kotlin.math.abs(cashFlowAmount) < 1e-6 ->
            Color.Unspecified
        cashFlowAmount < 0.0 -> StockifyAppTheme.stockColors.loss
        else -> StockifyAppTheme.stockColors.gain
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTransactionClick(transaction.transaction.id) }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1.5f)) {
            Text(
                text = transaction.stockName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = buildList {
                if (showDate) {
                    val dateText = transaction.shortDateText.ifEmpty {
                        Instant.ofEpochMilli(transaction.transaction.date)
                            .atZone(ZoneId.systemDefault())
                            .toLocalDate()
                            .format(DateTimeFormatter.ofPattern("MM/dd"))
                    }
                    add(dateText)
                }
                add(transaction.transaction.stockCode)
                if (showAccountName && transaction.accountName.isNotBlank()) {
                    add(transaction.accountName)
                }
            }.joinToString(" · ")
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        val transactionText = when (transaction.transaction.type) {
            "買進" -> "買${formatShareCount(transaction.transaction.buyShares)}股"
            "融資買進" -> "融資買${formatShareCount(transaction.transaction.buyShares)}股"
            "賣出" -> if (transaction.transaction.marginRepaymentLotId.isNotBlank()) {
                "賣${formatShareCount(transaction.transaction.sellShares)}股／還融資"
            } else {
                "賣${formatShareCount(transaction.transaction.sellShares)}股"
            }
            "配息" -> "配息${formatMarketAmount(dividendAmount, transaction.market)}元"
            "配股" -> "配股${formatShareCount(transaction.transaction.dividendShares)}股"
            "減資" -> "減資${String.format(Locale.US, "%.1f", transaction.transaction.capitalReductionRatio)}%"
            "分割" -> "分割(1→${transaction.transaction.stockSplitRatio.toInt()})"
            "融資還款" -> if (transaction.transaction.marginRepayment > 0.0) {
                "還融資${formatMarketAmount(transaction.transaction.marginRepayment, transaction.market)}"
            } else {
                "付融資利息${formatMarketAmount(transaction.transaction.marginActualInterest, transaction.market)}"
            }
            "融券賣出" -> "融券賣${formatShareCount(transaction.transaction.sellShares)}股"
            "買券還券" -> "買券還${formatShareCount(transaction.transaction.shortCoverShares)}股"
            "融券補償" -> "融券補償${formatMarketAmount(transaction.transaction.shortCompensation, transaction.market)}"
            else -> transaction.transaction.type
        }
        Text(
            text = transactionText,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1.5f),
            textAlign = TextAlign.Center
        )

        val priceText = when (transaction.transaction.type) {
            "買進", "融資買進", "買券還券" -> String.format(Locale.US, "%,.2f", transaction.transaction.buyPrice)
            "賣出", "融券賣出" -> String.format(Locale.US, "%,.2f", transaction.transaction.sellPrice)
            else -> "-"
        }
        Text(
            text = priceText,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center
        )

        Text(
            text = amountText,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            color = amountColor,
            textAlign = TextAlign.End
        )
    }
}
