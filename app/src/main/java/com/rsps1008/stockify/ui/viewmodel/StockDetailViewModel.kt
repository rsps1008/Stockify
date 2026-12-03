package com.rsps1008.stockify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rsps1008.stockify.data.RealtimeStockDataService
import com.rsps1008.stockify.data.StockDao
import com.rsps1008.stockify.data.StockRepository
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.TwseStockHistoryService
import com.rsps1008.stockify.data.SettingsDataStore
import com.rsps1008.stockify.data.ReturnRateMode
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.StockHistoryPoint
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.CashFlow
import com.rsps1008.stockify.data.HoldingCalculationSupport
import com.rsps1008.stockify.data.HistoricalLongPositionTimeline
import com.rsps1008.stockify.data.HistoricalTransactionCashFlowTimeline
import com.rsps1008.stockify.data.LongPositionReplaySummary
import com.rsps1008.stockify.data.MarginCalculationSupport
import com.rsps1008.stockify.data.MarginSummary
import com.rsps1008.stockify.data.ReturnRateCalculator
import com.rsps1008.stockify.data.ShortSellingCalculationSupport
import com.rsps1008.stockify.data.ShortSellingSummary
import com.rsps1008.stockify.data.HistoryChartCalculationSupport
import com.rsps1008.stockify.data.TransactionDateSupport
import com.rsps1008.stockify.data.TransactionCostSupport
import com.rsps1008.stockify.data.AccountFeeSettings
import com.rsps1008.stockify.data.accountFeeSettings
import com.rsps1008.stockify.ui.screens.HoldingInfo
import com.rsps1008.stockify.ui.screens.TransactionUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import com.rsps1008.stockify.data.isAccountMerge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HistoryRange {
    ONE_MONTH, SIX_MONTHS, ONE_YEAR
}

@kotlinx.serialization.Serializable
data class PersonalHistoryPoint(
    val date: String,          // "YYYY-MM-DD"
    val price: Double,         // Stock price
    val shares: Double,        // Shares held at that date
    val marketValue: Double,   // Shares * Price
    val totalPL: Double,       // Market value - Cost basis
    val totalPLPercentage: Double // Return percentage
)

sealed interface HistoryState {
    object Idle : HistoryState
    data class Loading(val progress: Float, val statusText: String) : HistoryState
    data class Success(val range: HistoryRange, val points: List<PersonalHistoryPoint>) : HistoryState
    data class Empty(val range: HistoryRange, val message: String) : HistoryState
    data class Error(val message: String) : HistoryState
}

sealed interface DetailHistoryStateInternal {
    object Idle : DetailHistoryStateInternal
    data class Loading(val progress: Float, val statusText: String) : DetailHistoryStateInternal
    data class Success(val range: HistoryRange, val rawPoints: List<StockHistoryPoint>) : DetailHistoryStateInternal
    data class Error(val message: String) : DetailHistoryStateInternal
}

sealed interface DeleteTransactionsScope {
    object AllAccounts : DeleteTransactionsScope
    data class ActiveAccount(val accountId: Int) : DeleteTransactionsScope
}

sealed interface DeleteTransactionsState {
    object Hidden : DeleteTransactionsState
    data class Confirming(val scope: DeleteTransactionsScope) : DeleteTransactionsState
    data class Deleting(val scope: DeleteTransactionsScope) : DeleteTransactionsState
    data class Error(val scope: DeleteTransactionsScope, val message: String) : DeleteTransactionsState
    object Success : DeleteTransactionsState
}

private data class DetailSettingsBundle(
    val preDeductSellFees: Boolean,
    val feeSettingsByAccount: Map<Int, AccountFeeSettings>,
    val sharedFeeSettings: AccountFeeSettings,
    val minFeeRegular: Int,
    val minFeeOddLot: Int,
    val returnRateMode: ReturnRateMode,
    val marginDayCount: Int,
    val excludeDividendIncomeFromReturns: Boolean
)

private data class HistoricalPointCalculationResult(
    val point: PersonalHistoryPoint,
    val xirrGuessRate: Double?
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StockDetailViewModel(
    private val stockCode: String,
    private val market: String = StockMarket.inferFromCode(stockCode),
    private val stockDao: StockDao,
    stockRepository: StockRepository,
    val realtimeStockDataService: RealtimeStockDataService,
    private val twseStockHistoryService: TwseStockHistoryService,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    private val normalizedMarket = StockMarket.normalize(market)

    val activeAccountId: StateFlow<Int> = settingsDataStore.activeAccountIdFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val holdingInfo: StateFlow<HoldingInfo?> = activeAccountId.flatMapLatest { accountId ->
        stockRepository.getHoldingInfo(stockCode, accountId, normalizedMarket)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    private val replayTransactions: StateFlow<List<TransactionUiState>> = activeAccountId.flatMapLatest { accountId ->
        stockRepository.getTransactionsForStock(stockCode, accountId, normalizedMarket)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val transactions: StateFlow<List<TransactionUiState>> = replayTransactions
        .map { rows -> rows.filterNot { it.transaction.isAccountMerge } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val historyStock: StateFlow<Stock?> = stockDao.getStockByCodeFlow(stockCode, normalizedMarket)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val realtimeStockInfo = realtimeStockDataService.realtimeStockInfo

    private val _deleteTransactionsState = MutableStateFlow<DeleteTransactionsState>(DeleteTransactionsState.Hidden)
    val deleteTransactionsState: StateFlow<DeleteTransactionsState> = _deleteTransactionsState.asStateFlow()

    private val _historyStateInternal = MutableStateFlow<DetailHistoryStateInternal>(DetailHistoryStateInternal.Idle)
    private var historyFetchJob: Job? = null
    private var historyRequestVersion = 0L

    val detailHistoryChartExpanded: StateFlow<Boolean> = settingsDataStore.detailHistoryChartExpandedFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)

    private val baseSettingsCombined = combine(
        settingsDataStore.preDeductSellFeesFlow,
        settingsDataStore.feeDiscountFlow,
        settingsDataStore.minFeeRegularFlow,
        settingsDataStore.returnRateModeFlow,
        settingsDataStore.marginDayCountFlow
    ) { preDeduct, sharedFeeDiscount, minFeeRegular, mode, marginDayCount ->
        DetailSettingsBundle(
            preDeductSellFees = preDeduct,
            feeSettingsByAccount = emptyMap(),
            sharedFeeSettings = AccountFeeSettings(sharedFeeDiscount, minFeeRegular, 0),
            minFeeRegular = minFeeRegular,
            minFeeOddLot = 0,
            returnRateMode = mode,
            marginDayCount = marginDayCount,
            excludeDividendIncomeFromReturns = false
        )
    }

    private val settingsCombined = baseSettingsCombined
        .combine(settingsDataStore.excludeDividendIncomeFromReturnsFlow) { settings, exclude ->
            settings.copy(excludeDividendIncomeFromReturns = exclude)
        }
        .combine(settingsDataStore.minFeeOddLotFlow) { settings, minFeeOddLot ->
            settings.copy(minFeeOddLot = minFeeOddLot)
        }
        .combine(stockDao.getAllAccountsFlow()) { settings, accounts ->
            settings.copy(
                feeSettingsByAccount = accountFeeSettings(
                    accounts,
                    settings.sharedFeeSettings.feeDiscount,
                    settings.minFeeRegular,
                    settings.minFeeOddLot
                ),
                sharedFeeSettings = AccountFeeSettings(
                    settings.sharedFeeSettings.feeDiscount,
                    settings.minFeeRegular,
                    settings.minFeeOddLot
                )
            )
        }

    val historyState: StateFlow<HistoryState> = combine(
        _historyStateInternal,
        replayTransactions,
        settingsCombined,
        historyStock
    ) { historyInternal, txList, settings, stock ->
        if (historyInternal is DetailHistoryStateInternal.Success) {
            val stockTransactions = txList.map { it.transaction }
                .sortedWith(compareBy<StockTransaction> { it.date }.thenBy { it.recordTime }.thenBy { it.id })
            if (stockTransactions.isEmpty()) {
                return@combine HistoryState.Empty(
                    range = historyInternal.range,
                    message = "此股票在所選期間沒有可用的歷史股價。"
                )
            }
            val firstTxTime = stockTransactions.minOfOrNull { it.date }
            val personalPoints = mutableListOf<PersonalHistoryPoint>()
            val stockType = stock?.stockType ?: ""
            val market = stock?.market ?: StockMarket.inferFromCode(stockCode)

            val rawPoints = historyInternal.rawPoints.sortedBy { it.date }
            val xirrZoneId = HistoryChartCalculationSupport.zoneIdForMarket(market)
            val transactionDateMapper: (Long) -> Long = { transactionDate ->
                TransactionDateSupport.moveToZoneDateStartMillis(transactionDate, xirrZoneId)
            }
            val timeline = HistoricalLongPositionTimeline(stockTransactions, transactionsAreOrdered = true)
            val marginTimeline = if (timeline.hasMarginActivity) {
                MarginCalculationSupport.HistoricalTimeline(
                    transactions = stockTransactions,
                    dayCount = settings.marginDayCount,
                    transactionsAreOrdered = true
                )
            } else {
                null
            }
            val shortTimeline = if (timeline.hasShortActivity) {
                ShortSellingCalculationSupport.HistoricalTimeline(
                    transactions = stockTransactions,
                    dayCount = settings.marginDayCount,
                    transactionsAreOrdered = true
                )
            } else {
                null
            }
            val historicalCashFlowTimeline = if (settings.returnRateMode == ReturnRateMode.XIRR) {
                HistoricalTransactionCashFlowTimeline(
                    transactions = stockTransactions,
                    transactionDateMapper = transactionDateMapper,
                    transactionsAreOrdered = true,
                    includeDividendIncome = !settings.excludeDividendIncomeFromReturns
                )
            } else {
                null
            }
            val historicalShortXirrTimeline = if (settings.returnRateMode == ReturnRateMode.XIRR) {
                ShortSellingCalculationSupport.HistoricalXirrTimeline(
                    transactions = stockTransactions,
                    transactionDateMapper = transactionDateMapper,
                    transactionsAreOrdered = true
                )
            } else {
                null
            }
            var previousXirrGuessRate: Double? = null

            for (pt in rawPoints) {
                val dayEnd = HistoryChartCalculationSupport.valuationDateEndMillis(pt.date, market)
                    ?: continue
                val transactionCutoff = TransactionDateSupport.replayCutoffMillis(pt.date)
                    ?: continue

                if (firstTxTime != null && transactionCutoff < firstTxTime) {
                    continue
                }

                // The points are chronological, so each transaction is applied once
                // and only the already-replayed prefix is passed to later calculations.
                val replay = timeline.advanceTo(transactionCutoff)
                val marginSummary = marginTimeline?.advanceTo(transactionCutoff) ?: MarginSummary()
                val shortSummary = shortTimeline?.advanceTo(transactionCutoff) ?: ShortSellingSummary()
                val result = calculateHistoricalHoldingAt(
                    ptDateStr = pt.date,
                    ptPrice = pt.price,
                    transactions = timeline.transactionsAtCurrentDate(),
                    valuationDate = transactionCutoff,
                    replay = replay,
                    preDeductSellFees = settings.preDeductSellFees,
                    excludeDividendIncomeFromReturns = settings.excludeDividendIncomeFromReturns,
                    returnRateMode = settings.returnRateMode,
                    feeSettingsByAccount = settings.feeSettingsByAccount,
                    sharedFeeSettings = settings.sharedFeeSettings,
                    market = market,
                    stockType = stockType,
                    dayEnd = dayEnd,
                    transactionCutoff = transactionCutoff,
                    xirrGuessRate = previousXirrGuessRate,
                    shortIncome = timeline.shortIncome,
                    shortCoverExpense = timeline.shortCoverExpense,
                    hasMarginPurchase = timeline.hasMarginPurchase,
                    marginSummary = marginSummary,
                    shortSummary = shortSummary,
                    historicalCashFlowTimeline = historicalCashFlowTimeline,
                    historicalShortXirrTimeline = historicalShortXirrTimeline
                )
                personalPoints.add(result.point)
                previousXirrGuessRate = result.xirrGuessRate ?: previousXirrGuessRate
            }

            if (personalPoints.isEmpty()) {
                HistoryState.Empty(
                    range = historyInternal.range,
                    message = "此股票在所選期間沒有可用的歷史股價。"
                )
            } else {
                HistoryState.Success(historyInternal.range, personalPoints)
            }
        } else {
            when (historyInternal) {
                is DetailHistoryStateInternal.Idle -> HistoryState.Idle
                is DetailHistoryStateInternal.Loading -> HistoryState.Loading(historyInternal.progress, historyInternal.statusText)
                is DetailHistoryStateInternal.Error -> HistoryState.Error(historyInternal.message)
            }
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), HistoryState.Idle)

    init {
        if (StockMarket.isTw(normalizedMarket) || normalizedMarket == StockMarket.US) {
            fetchStockHistory(HistoryRange.ONE_MONTH)
        }
    }

    fun fetchStockHistory(range: HistoryRange) {
        historyFetchJob?.cancel()
        val requestVersion = ++historyRequestVersion
        historyFetchJob = viewModelScope.launch {
            fun isCurrentRequest(): Boolean = requestVersion == historyRequestVersion

            val rangeMonths = when (range) {
                HistoryRange.ONE_MONTH -> 1
                HistoryRange.SIX_MONTHS -> 6
                HistoryRange.ONE_YEAR -> 12
            }
            val market = historyStock.value?.market ?: normalizedMarket

            val cachedPoints = twseStockHistoryService.getCachedHistory(stockCode, rangeMonths, normalizedMarket)
            val hasCompleteCachedHistory = HistoryChartCalculationSupport.hasHistoryCoverage(cachedPoints, rangeMonths)
            if (!isCurrentRequest()) return@launch

            if (hasCompleteCachedHistory) {
                _historyStateInternal.value = DetailHistoryStateInternal.Success(range, cachedPoints)
            } else {
                _historyStateInternal.value = DetailHistoryStateInternal.Loading(0f, "準備下載歷史股價...")
            }

            try {
                val rawPoints = twseStockHistoryService.fetchHistory(stockCode, rangeMonths, normalizedMarket) { step, total ->
                    val progress = step.toFloat() / total.toFloat()
                    val statusText = if (StockMarket.isUs(market)) {
                        "正在載入美股歷史股價..."
                    } else {
                        "正在載入第 $step/$total 個月..."
                    }
                    if (!hasCompleteCachedHistory && isCurrentRequest()) {
                        _historyStateInternal.value = DetailHistoryStateInternal.Loading(progress, statusText)
                    }
                }

                if (!isCurrentRequest()) return@launch

                if (rawPoints.isEmpty()) {
                    if (!hasCompleteCachedHistory) {
                        _historyStateInternal.value = DetailHistoryStateInternal.Error("歷史股價回傳資料為空，請稍後重試。")
                    }
                    return@launch
                }

                _historyStateInternal.value = DetailHistoryStateInternal.Success(range, rawPoints)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!hasCompleteCachedHistory && isCurrentRequest()) {
                    _historyStateInternal.value = DetailHistoryStateInternal.Error("載入失敗: ${e.localizedMessage}")
                }
            }
        }
    }

    private fun calculateHistoricalHoldingAt(
        ptDateStr: String,
        ptPrice: Double,
        transactions: List<StockTransaction>,
        valuationDate: Long,
        replay: LongPositionReplaySummary,
        preDeductSellFees: Boolean,
        excludeDividendIncomeFromReturns: Boolean,
        returnRateMode: ReturnRateMode,
        feeSettingsByAccount: Map<Int, AccountFeeSettings>,
        sharedFeeSettings: AccountFeeSettings,
        market: String,
        stockType: String,
        dayEnd: Long,
        transactionCutoff: Long,
        xirrGuessRate: Double?,
        shortIncome: Double,
        shortCoverExpense: Double,
        hasMarginPurchase: Boolean,
        marginSummary: MarginSummary,
        shortSummary: ShortSellingSummary,
        historicalCashFlowTimeline: HistoricalTransactionCashFlowTimeline?,
        historicalShortXirrTimeline: ShortSellingCalculationSupport.HistoricalXirrTimeline?
    ): HistoricalPointCalculationResult {
        val txs = transactions
        val shares = replay.shares
        val totalBuyExpense = replay.totalBuyExpense
        val totalSellIncome = replay.totalSellIncome
        val totalSellNetIncome = replay.totalSellNetIncome
        val sellAmountBeforeFee = replay.sellAmountBeforeFee
        val totalDividendIncome = replay.totalDividendIncome
        val costBasis = HoldingCalculationSupport.performanceCostBasis(
            totalBuyExpense,
            totalSellIncome,
            totalDividendIncome,
            excludeDividendIncomeFromReturns
        )
        val totalSellFeeAndTax = (sellAmountBeforeFee - totalSellNetIncome).coerceAtLeast(0.0)
        val longInvestment = if (hasMarginPurchase) {
            marginSummary.selfFundedCapital + totalSellFeeAndTax
        } else {
            totalBuyExpense + totalSellFeeAndTax
        }
        val investmentBasis = HoldingCalculationSupport.positionInvestmentBasis(
            shares = shares,
            costBasis = costBasis,
            longInvestment = longInvestment,
            financedRemainingInvestment = if (hasMarginPurchase) {
                val performanceCashBalance = HoldingCalculationSupport.performanceMarginCashBalance(
                    marginSummary.cashBalance,
                    totalDividendIncome,
                    excludeDividendIncomeFromReturns
                )
                (-performanceCashBalance).coerceAtLeast(0.0)
            } else {
                null
            },
            marginDebt = marginSummary.outstandingPrincipal + marginSummary.accruedInterest,
            shortOutstandingShares = shortSummary.outstandingShares,
            shortRemainingInvestment = shortSummary.openedPrincipal,
            shortCumulativeInvestment = shortSummary.cumulativeOpenedPrincipal
        )
        val marketValue = shares * ptPrice
        var totalPL = marketValue - costBasis
        totalPL -= marginSummary.totalInterestExpense
        totalPL += shortIncome - shortCoverExpense - shortSummary.outstandingShares * ptPrice - shortSummary.accruedBorrowFee - shortSummary.compensationExpense

        if (preDeductSellFees && marketValue > 0.0 && StockMarket.isTw(market)) {
            val sellFee = estimateTaiwanSellFee(
                transactions = txs,
                currentPrice = ptPrice,
                feeSettingsByAccount = feeSettingsByAccount,
                sharedFeeSettings = sharedFeeSettings,
                valuationDate = valuationDate
            )
            val taxRate = if (stockType == "ETF") 0.001 else 0.003
            val sellTax = marketValue * taxRate
            totalPL -= (sellFee + sellTax)
        }

        var nextXirrGuessRate: Double? = null
        val totalPLPercentage = when (returnRateMode) {
            ReturnRateMode.REMAINING_POSITION -> {
                val denominator = investmentBasis.remaining
                if (denominator > 0) (totalPL / denominator) * 100 else 0.0
            }
            ReturnRateMode.CUMULATIVE_INVESTMENT -> {
                val denominator = investmentBasis.cumulative
                if (denominator > 0) (totalPL / denominator) * 100 else 0.0
            }
            ReturnRateMode.XIRR -> {
                val xirrRate = ReturnRateCalculator.calculateXirrRate(
                    cashFlows = buildHistoricalCashFlows(
                        transactions = txs,
                        shares = shares,
                        price = ptPrice,
                        terminalDateMillis = dayEnd,
                        transactionCutoffMillis = transactionCutoff,
                        marginSummary = marginSummary,
                        shortSummary = shortSummary,
                        historicalCashFlowTimeline = historicalCashFlowTimeline,
                        historicalShortXirrTimeline = historicalShortXirrTimeline,
                        includeDividendIncome = !excludeDividendIncomeFromReturns
                    ),
                    guess = xirrGuessRate ?: 0.1,
                    zoneId = HistoryChartCalculationSupport.zoneIdForMarket(market)
                )
                nextXirrGuessRate = xirrRate
                xirrRate?.times(100.0) ?: 0.0
            }
        }

        return HistoricalPointCalculationResult(
            point = PersonalHistoryPoint(
                date = ptDateStr,
                price = ptPrice,
                shares = shares,
                marketValue = marketValue,
                totalPL = totalPL,
                totalPLPercentage = totalPLPercentage
            ),
            xirrGuessRate = nextXirrGuessRate
        )
    }

    private fun buildHistoricalCashFlows(
        transactions: List<StockTransaction>,
        shares: Double,
        price: Double,
        terminalDateMillis: Long,
        transactionCutoffMillis: Long,
        marginSummary: MarginSummary,
        shortSummary: ShortSellingSummary,
        historicalCashFlowTimeline: HistoricalTransactionCashFlowTimeline?,
        historicalShortXirrTimeline: ShortSellingCalculationSupport.HistoricalXirrTimeline?,
        includeDividendIncome: Boolean
    ): List<CashFlow> {
        val cashFlows = historicalCashFlowTimeline
            ?.cashFlowsAt(transactionCutoffMillis)
            ?.toMutableList()
            ?: transactions.mapNotNull { transaction ->
                when (transaction.type) {
                    "買進" -> CashFlow(transaction.date, -transaction.expense)
                    "融資買進" -> CashFlow(
                        transaction.date,
                        -(if (transaction.marginSelfFundedOverridden) transaction.marginSelfFunded else transaction.expense - transaction.marginPrincipal)
                    )
                    "賣出" -> CashFlow(
                        transaction.date,
                        transaction.income - transaction.marginRepayment - transaction.marginActualInterest
                    )
                    "融資還款" -> CashFlow(
                        transaction.date,
                        -(transaction.marginRepayment + transaction.marginActualInterest)
                    )
                    "配息" -> if (includeDividendIncome) {
                        CashFlow(
                            transaction.date,
                            HoldingCalculationSupport.resolveDividendIncome(transaction)
                        )
                    } else {
                        null
                    }
                    "減資" -> CashFlow(transaction.date, transaction.cashReturned)
                    else -> null
                }
            }.toMutableList()

        historicalShortXirrTimeline?.cashFlowsAt(
            valuationDate = transactionCutoffMillis,
            currentPrice = price,
            shortSummary = shortSummary,
            terminalDate = terminalDateMillis
        )?.let { cashFlows += it }

        val hasValuedPosition = shares > 0.0 && price > 0.0
        val hasMarginDebt = marginSummary.outstandingPrincipal > 0.0 || marginSummary.accruedInterest > 0.0
        if (hasValuedPosition || hasMarginDebt) {
            cashFlows.add(
                CashFlow(
                    terminalDateMillis,
                    shares * price - marginSummary.outstandingPrincipal - marginSummary.accruedInterest
                )
            )
        }

        return cashFlows
    }

    private fun estimateTaiwanSellFee(
        transactions: List<StockTransaction>,
        currentPrice: Double,
        feeSettingsByAccount: Map<Int, AccountFeeSettings>,
        sharedFeeSettings: AccountFeeSettings,
        valuationDate: Long
    ): Double = transactions
        .groupBy { it.accountId }
        .values
        .sumOf { accountTransactions ->
            val accountReplay = HoldingCalculationSupport.replayLongPosition(
                accountTransactions.sortedWith(
                    compareBy<StockTransaction> { it.date }
                        .thenBy { it.recordTime }
                        .thenBy { it.id }
                ),
                valuationDate = valuationDate,
                transactionsAreOrdered = true
            )
            val accountShares = accountReplay.shares
            if (accountShares <= 0.0) return@sumOf 0.0
            val feeSettings = feeSettingsByAccount[accountTransactions.first().accountId] ?: sharedFeeSettings
            val minimumFee = TransactionCostSupport.minimumTaiwanSellFee(
                shares = accountShares,
                minFeeRegular = feeSettings.minFeeRegular.toDouble(),
                minFeeOddLot = feeSettings.minFeeOddLot.toDouble()
            )
            (accountShares * currentPrice * 0.001425 *
                feeSettings.feeDiscount)
                .coerceAtLeast(minimumFee)
        }

    fun onDeleteTransactionsClicked() {
        val scope = activeAccountId.value.takeIf { it != 0 }
            ?.let(DeleteTransactionsScope::ActiveAccount)
            ?: DeleteTransactionsScope.AllAccounts
        _deleteTransactionsState.value = DeleteTransactionsState.Confirming(scope)
    }

    fun onDeleteTransactionsConfirmed() {
        val state = _deleteTransactionsState.value
        val scope = when (state) {
            is DeleteTransactionsState.Confirming -> state.scope
            is DeleteTransactionsState.Error -> state.scope
            else -> return
        }

        _deleteTransactionsState.value = DeleteTransactionsState.Deleting(scope)
        viewModelScope.launch {
            try {
                when (scope) {
                    DeleteTransactionsScope.AllAccounts -> {
                        stockDao.deleteTransactionsByStockCode(stockCode, normalizedMarket)
                    }
                    is DeleteTransactionsScope.ActiveAccount -> {
                        stockDao.deleteTransactionsByStockCodeAndAccountId(stockCode, normalizedMarket, scope.accountId)
                    }
                }
                _deleteTransactionsState.value = DeleteTransactionsState.Success
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _deleteTransactionsState.value = DeleteTransactionsState.Error(
                    scope = scope,
                    message = "刪除交易失敗，請稍後再試。"
                )
            }
        }
    }

    fun onDeleteTransactionsCancelled() {
        if (_deleteTransactionsState.value !is DeleteTransactionsState.Deleting) {
            _deleteTransactionsState.value = DeleteTransactionsState.Hidden
        }
    }

    fun setDetailHistoryChartExpanded(expanded: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setDetailHistoryChartExpanded(expanded)
        }
    }
}
