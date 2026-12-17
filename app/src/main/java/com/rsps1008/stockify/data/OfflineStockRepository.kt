package com.rsps1008.stockify.data

import com.rsps1008.stockify.ui.screens.HoldingInfo
import com.rsps1008.stockify.ui.screens.AssetStockValue
import com.rsps1008.stockify.ui.screens.HoldingsUiState
import com.rsps1008.stockify.ui.screens.TransactionUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn

class OfflineStockRepository(
    private val stockDao: StockDao,
    private val realtimeStockDataService: RealtimeStockDataService,
    private val settingsDataStore: SettingsDataStore,
    private val exchangeRateService: UsdTwdExchangeRateService
) : StockRepository {

    private data class HoldingInfoSettings(
        val preDeductSellFees: Boolean,
        val excludeDividendIncomeFromReturns: Boolean,
        val includeFutureTransactions: Boolean,
        val returnRateMode: ReturnRateMode,
        val marginDayCount: Int,
        val feeSettingsByAccount: Map<Int, AccountFeeSettings>,
        val sharedFeeSettings: AccountFeeSettings
    )

    private val valuationClock = valuationClockFlow()

    override fun getHoldings(): Flow<HoldingsUiState> = flow {
        emitAll(holdingsFlow(HoldingCalculationCache()))
    }

    @Suppress("UNCHECKED_CAST")
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun holdingsFlow(holdingCache: HoldingCalculationCache): Flow<HoldingsUiState> {
        val transactionsFlow = settingsDataStore.activeAccountIdFlow.distinctUntilChanged().flatMapLatest { accountId ->
            if (accountId == 0) {
                stockDao.getAllTransactions()
            } else {
                stockDao.getTransactionsForAccount(accountId)
            }
        }

        val orderedTransactions = transactionsFlow.orderedTransactionsByStock()

        // Combine held stocks, all transactions, and real-time data to calculate holdings state
        return combine(
            stockDao.getHeldStocks().distinctUntilChanged(),
            orderedTransactions,
            realtimeStockDataService.realtimeStockInfo,
            settingsDataStore.preDeductSellFeesFlow.distinctUntilChanged(),
            exchangeRateService.usdToTwdRate,
            settingsDataStore.homeDisplayModeFlow.distinctUntilChanged(),
            settingsDataStore.returnRateModeFlow.distinctUntilChanged(),
            settingsDataStore.marginDayCountFlow.distinctUntilChanged(),
            settingsDataStore.feeDiscountFlow.distinctUntilChanged(),
            settingsDataStore.minFeeRegularFlow.distinctUntilChanged(),
            settingsDataStore.minFeeOddLotFlow.distinctUntilChanged(),
            stockDao.getAllAccountsFlow().distinctUntilChanged(),
            valuationClock,
            settingsDataStore.partialSalesAsRealizedFlow.distinctUntilChanged(),
            settingsDataStore.excludeDividendIncomeFromReturnsFlow.distinctUntilChanged(),
            settingsDataStore.includeFutureTransactionsFlow.distinctUntilChanged(),
        ) { values ->
            val stocks = values[0] as List<Stock>
            val transactionsByStock = values[1] as Map<String, List<StockTransaction>>
            val realTimeData = values[2] as Map<String, RealtimeStockInfo>
            val preDeductSellFees = values[3] as Boolean
            val usdToTwdRate = values[4] as Double
            val homeDisplayMode = values[5] as String
            val returnRateMode = values[6] as ReturnRateMode
            val marginDayCount = values[7] as Int
            val sharedFeeDiscount = values[8] as Double
            val minFeeRegular = values[9] as Int
            val minFeeOddLot = values[10] as Int
            val accounts = values[11] as List<Account>
            val currentDateMillis = values[12] as Long
            val partialSalesAsRealized = values[13] as Boolean
            val excludeDividendIncomeFromReturns = values[14] as Boolean
            val includeFutureTransactions = values[15] as Boolean
            val transactionCutoffMillis = TransactionDateSupport.effectiveTransactionCutoffMillis(
                valuationDateMillis = currentDateMillis,
                context = TransactionValuationContext.CURRENT,
                includeFutureTransactions = includeFutureTransactions
            )
            val sharedFeeSettings = AccountFeeSettings(sharedFeeDiscount, minFeeRegular, minFeeOddLot)
            val feeSettingsByAccount = accountFeeSettings(
                accounts,
                sharedFeeDiscount,
                minFeeRegular,
                minFeeOddLot
            )
            val mode = HomeDisplayMode.normalize(homeDisplayMode)
            val transactedStocks = stocks.filter { stock ->
                transactionsByStock[stock.toStockKey().cacheKey()]?.any { it.date <= transactionCutoffMillis } == true
            }

            val filteredStocks = when (mode) {
                HomeDisplayMode.TW -> transactedStocks.filter { StockMarket.isTw(it.market) }
                HomeDisplayMode.US -> transactedStocks.filter { StockMarket.isUs(it.market) }
                else -> transactedStocks
            }

            holdingCache.retainStocks(transactedStocks.map { it.toStockKey().cacheKey() }.toSet())
            fun calculateHoldingInfoFor(stock: Stock): HoldingInfo {
                val stockKey = stock.toStockKey().cacheKey()
                val realtime = realTimeData[stockKey]
                val stockTransactions = transactionsByStock[stockKey].orEmpty()
                val currentPrice = realTimeData[stockKey]?.currentPrice ?: 0.0
                val dailyChange = realTimeData[stockKey]?.change ?: 0.0
                val dailyChangePercentage = realTimeData[stockKey]?.changePercent ?: 0.0
                val limitState = realtime?.limitState ?: LimitState.NONE
                val inputs = HoldingCalculationInputs(
                    stock = stock,
                    transactions = stockTransactions,
                    currentPrice = currentPrice,
                    dailyChange = dailyChange,
                    dailyChangePercentage = dailyChangePercentage,
                    limitState = limitState,
                    preDeductSellFees = preDeductSellFees,
                    feeSettingsByAccount = feeSettingsByAccount,
                    sharedFeeSettings = sharedFeeSettings,
                    returnRateMode = returnRateMode,
                    currentDateMillis = currentDateMillis,
                    marginDayCount = marginDayCount,
                    includeProfitLossBreakdown = partialSalesAsRealized,
                    excludeDividendIncomeFromReturns = excludeDividendIncomeFromReturns,
                    includeFutureTransactions = includeFutureTransactions
                )
                return holdingCache.getOrCalculate(inputs, ::calculateHoldingInfo)
            }

            val allHoldingInfos = mutableListOf<HoldingInfo>()
            for (stock in transactedStocks) {
                allHoldingInfos += calculateHoldingInfoFor(stock)
            }
            val holdingInfos = allHoldingInfos.filter { holding ->
                when (mode) {
                    HomeDisplayMode.TW -> StockMarket.isTw(holding.stock.market)
                    HomeDisplayMode.US -> StockMarket.isUs(holding.stock.market)
                    else -> true
                }
            }

            val taiwanMarketValue = allHoldingInfos
                .filter { StockMarket.isTw(it.stock.market) }
                .sumOf { it.marketValue }
            val usMarketValue = allHoldingInfos
                .filter { StockMarket.isUs(it.stock.market) }
                .sumOf { it.marketValue * usdToTwdRate }
            val assetStockValues = allHoldingInfos.map { holding ->
                AssetStockValue(
                    stock = holding.stock,
                    marketValue = holding.marketValue * if (StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                )
            }

            val summaryIsCombined = mode == HomeDisplayMode.COMBINED
            val cumulativePL = holdingInfos.sumOf { holding ->
                val rate = if (summaryIsCombined && StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                holding.totalPL * rate
            }
            val marketValue = holdingInfos.sumOf { holding ->
                val rate = if (summaryIsCombined && StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                holding.marketValue * rate
            }
            val totalCost = holdingInfos.sumOf { holding ->
                val rate = if (summaryIsCombined && StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                (holding.averageCost * holding.shares) * rate
            }
            val totalInvestment = holdingInfos.sumOf { holding ->
                val rate = if (summaryIsCombined && StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                val basis = when (returnRateMode) {
                    ReturnRateMode.CUMULATIVE_INVESTMENT -> holding.totalInvestment
                    ReturnRateMode.REMAINING_POSITION -> holding.remainingPositionInvestment
                    ReturnRateMode.XIRR -> holding.averageCost * holding.shares
                }
                basis * rate
            }
            val cumulativePLPercentage = when (returnRateMode) {
                ReturnRateMode.REMAINING_POSITION,
                ReturnRateMode.CUMULATIVE_INVESTMENT -> if (totalInvestment > 0) (cumulativePL / totalInvestment) * 100 else 0.0
                ReturnRateMode.XIRR -> {
                    val xirrZoneId = HistoryChartCalculationSupport.zoneIdForHomeXirr(mode)
                    val transactionDateMapper: (Long) -> Long = { transactionDate ->
                        TransactionDateSupport.moveToZoneDateStartMillis(
                            transactionDate,
                            xirrZoneId
                        )
                    }
                    val holdingSharesByKey = holdingInfos.associate { it.stock.toStockKey().cacheKey() to it.shares }
                    val portfolioXirrTerminalDateMillis = if (includeFutureTransactions) {
                        filteredStocks
                            .asSequence()
                            .flatMap { stock ->
                                transactionsByStock[stock.toStockKey().cacheKey()].orEmpty().asSequence()
                            }
                            .filter { it.date <= transactionCutoffMillis }
                            .maxOfOrNull { transactionDateMapper(it.date) }
                            ?.let { maxOf(currentDateMillis, it) }
                            ?: currentDateMillis
                    } else {
                        currentDateMillis
                    }
                    val portfolioCashFlows = filteredStocks.flatMap { stock ->
                        val stockKey = stock.toStockKey().cacheKey()
                        val stockTransactions = transactionsByStock[stockKey].orEmpty()
                        val currentPrice = realTimeData[stockKey]?.currentPrice ?: 0.0
                        val shares = holdingSharesByKey[stockKey] ?: 0.0
                        val rate = if (summaryIsCombined && StockMarket.isUs(stock.market)) usdToTwdRate else 1.0
                        buildCashFlowsForStock(
                            transactions = stockTransactions,
                            currentPrice = currentPrice,
                            shares = shares,
                            currentDateMillis = currentDateMillis,
                            currencyRate = rate,
                            marginDayCount = marginDayCount,
                            includeDividendIncome = !excludeDividendIncomeFromReturns,
                            includeFutureTransactions = includeFutureTransactions,
                            transactionDateMapper = transactionDateMapper,
                            transactionsAreOrdered = true,
                            terminalDateMillis = portfolioXirrTerminalDateMillis
                        )
                    }
                    ReturnRateCalculator.calculateXirrPercentage(
                        cashFlows = portfolioCashFlows,
                        zoneId = xirrZoneId
                    ) ?: 0.0
                }
            }
            val dividendIncome = holdingInfos.sumOf { holding ->
                val rate = if (summaryIsCombined && StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                holding.dividendIncome * rate
            }
            val dailyPL = holdingInfos.sumOf { holding ->
                val rate = if (summaryIsCombined && StockMarket.isUs(holding.stock.market)) usdToTwdRate else 1.0
                holding.dailyChange * (holding.shares - holding.shortOutstandingShares) * rate
            }

            HoldingsUiState(
                holdings = holdingInfos, // Only show stocks currently held
                cumulativePL = cumulativePL,
                marketValue = marketValue,
                taiwanMarketValue = taiwanMarketValue,
                usMarketValue = usMarketValue,
                totalCost = totalCost,
                cumulativePLPercentage = cumulativePLPercentage,
                dividendIncome = dividendIncome,
                assetStockValues = assetStockValues,
                dailyPL = dailyPL
            )
        }.flowOn(Dispatchers.Default)
    }

    override fun getHoldingInfo(stockCode: String, accountId: Int, market: String): Flow<HoldingInfo?> {
        val normalizedMarket = StockMarket.normalize(market)
        val stockFlow = stockDao.getStockByCodeFlow(stockCode, normalizedMarket)
        val transactionsFlow = if (accountId == 0) {
            stockDao.getTransactionsForStock(stockCode, normalizedMarket)
        } else {
            stockDao.getTransactionsForStockAndAccount(stockCode, normalizedMarket, accountId)
        }

        val feeSettingsFlow = combine(
            settingsDataStore.feeDiscountFlow.distinctUntilChanged(),
            settingsDataStore.minFeeRegularFlow.distinctUntilChanged(),
            settingsDataStore.minFeeOddLotFlow.distinctUntilChanged()
        ) { sharedFeeDiscount, minFeeRegular, minFeeOddLot ->
            AccountFeeSettings(sharedFeeDiscount, minFeeRegular, minFeeOddLot)
        }

        val baseHoldingInfoSettingsFlow = combine(
            settingsDataStore.preDeductSellFeesFlow.distinctUntilChanged(),
            settingsDataStore.returnRateModeFlow.distinctUntilChanged(),
            settingsDataStore.marginDayCountFlow.distinctUntilChanged(),
            feeSettingsFlow,
            stockDao.getAllAccountsFlow().distinctUntilChanged()
        ) { preDeductSellFees, returnRateMode, marginDayCount, sharedFeeSettings, accounts ->
            HoldingInfoSettings(
                preDeductSellFees = preDeductSellFees,
                excludeDividendIncomeFromReturns = false,
                includeFutureTransactions = false,
                returnRateMode = returnRateMode,
                marginDayCount = marginDayCount,
                feeSettingsByAccount = accountFeeSettings(
                    accounts,
                    sharedFeeSettings.feeDiscount,
                    sharedFeeSettings.minFeeRegular,
                    sharedFeeSettings.minFeeOddLot
                ),
                sharedFeeSettings = sharedFeeSettings
            )
        }
        val holdingInfoSettingsFlow = baseHoldingInfoSettingsFlow
            .combine(settingsDataStore.excludeDividendIncomeFromReturnsFlow.distinctUntilChanged()) { settings, exclude ->
                settings.copy(excludeDividendIncomeFromReturns = exclude)
            }
            .combine(settingsDataStore.includeFutureTransactionsFlow.distinctUntilChanged()) { settings, includeFuture ->
                settings.copy(includeFutureTransactions = includeFuture)
            }

        return combine(
            stockFlow.distinctUntilChanged(),
            transactionsFlow.distinctUntilChanged(),
            realtimeStockDataService.realtimeStockInfo
                .map { it[stockCacheKey(normalizedMarket, stockCode)] }.distinctUntilChanged(),
            holdingInfoSettingsFlow.distinctUntilChanged(),
            valuationClock
        ) { stock, transactions, realtime, settings, currentDateMillis ->
            val preDeductSellFees = settings.preDeductSellFees
            val returnRateMode = settings.returnRateMode
            val marginDayCount = settings.marginDayCount
            val feeSettingsByAccount = settings.feeSettingsByAccount
            stock?.let {
                val currentPrice = realtime?.currentPrice ?: 0.0
                val dailyChange = realtime?.change ?: 0.0
                val dailyChangePercentage = realtime?.changePercent ?: 0.0
                val limitState = realtime?.limitState ?: LimitState.NONE
                calculateHoldingInfo(HoldingCalculationInputs(
                    stock = it,
                    transactions = transactions,
                    currentPrice = currentPrice,
                    dailyChange = dailyChange,
                    dailyChangePercentage = dailyChangePercentage,
                    limitState = limitState,
                    preDeductSellFees = preDeductSellFees,
                    feeSettingsByAccount = feeSettingsByAccount,
                    sharedFeeSettings = settings.sharedFeeSettings,
                    returnRateMode = returnRateMode,
                    currentDateMillis = currentDateMillis,
                    marginDayCount = marginDayCount,
                    excludeDividendIncomeFromReturns = settings.excludeDividendIncomeFromReturns,
                    includeFutureTransactions = settings.includeFutureTransactions
                ))
            }
        }.flowOn(Dispatchers.Default)
    }

    override fun getTransactionsForStock(stockCode: String, accountId: Int, market: String): Flow<List<TransactionUiState>> {
        val normalizedMarket = StockMarket.normalize(market)
        val transactionsFlow = if (accountId == 0) {
            stockDao.getTransactionsForStock(stockCode, normalizedMarket)
        } else {
            stockDao.getTransactionsForStockAndAccount(stockCode, normalizedMarket, accountId)
        }
        return transactionsFlow
            .combine(stockDao.getStockByCodeFlow(stockCode, normalizedMarket)) { transactions, stock ->
            transactions.map { transaction ->
                TransactionUiState(
                    transaction = transaction,
                    stockName = stock?.name ?: "Unknown",
                    market = stock?.market ?: ""
                )
            }
        }
    }

    private fun calculateHoldingInfo(inputs: HoldingCalculationInputs): HoldingInfo {
        val (stock, transactions, currentPrice, dailyChange, dailyChangePercentage, limitState,
            preDeductSellFees, feeSettingsByAccount, sharedFeeSettings, returnRateMode,
            currentDateMillis, marginDayCount, includeProfitLossBreakdown,
            excludeDividendIncomeFromReturns, includeFutureTransactions) = inputs
        val transactionCutoffMillis = TransactionDateSupport.effectiveTransactionCutoffMillis(
            valuationDateMillis = currentDateMillis,
            context = TransactionValuationContext.CURRENT,
            includeFutureTransactions = includeFutureTransactions
        )
        val effectiveTransactions = HoldingCalculationSupport.transactionsAtOrBefore(
            transactions,
            transactionCutoffMillis
        )
        val replay = HoldingCalculationSupport.replayLongPosition(
            effectiveTransactions,
            transactionCutoffMillis,
            transactionsAreOrdered = true
        )
        val shares = replay.shares
        val totalBuyExpense = replay.totalBuyExpense
        val totalSellIncome = replay.totalSellIncome
        val totalSellNetIncome = replay.totalSellNetIncome
        val sellSharesTotal = replay.sellSharesTotal
        val sellAmountBeforeFee = replay.sellAmountBeforeFee
        val totalDividendIncome = replay.totalDividendIncome
        val buySharesTotal = replay.buySharesTotal
        val buyCostTotal = replay.buyCostTotal
        val sellAverage = if (sellSharesTotal > 0) sellAmountBeforeFee / sellSharesTotal else 0.0
        val costBasis = HoldingCalculationSupport.performanceCostBasis(
            totalBuyExpense,
            totalSellIncome,
            totalDividendIncome,
            excludeDividendIncomeFromReturns
        )
        val totalSellFeeAndTax = (sellAmountBeforeFee - totalSellNetIncome).coerceAtLeast(0.0)
        val totalInvestment = totalBuyExpense + totalSellFeeAndTax
        val averageCost = if (shares > 0) costBasis / shares else 0.0
        val buyAverage = if (buySharesTotal > 0) buyCostTotal / buySharesTotal else 0.0
        val marketValue = shares * currentPrice
        val marginSummary = MarginCalculationSupport.calculate(
            transactions = effectiveTransactions,
            valuationDate = currentDateMillis,
            dayCount = marginDayCount,
            transactionsAreOrdered = true,
            transactionCutoffMillis = transactionCutoffMillis
        )
        val shortSummary = ShortSellingCalculationSupport.calculate(
            transactions = effectiveTransactions,
            valuationDate = currentDateMillis,
            dayCount = marginDayCount,
            transactionsAreOrdered = true,
            transactionCutoffMillis = transactionCutoffMillis
        )
        val shortMarketLiability = shortSummary.outstandingShares * currentPrice
        val hasMarginPurchase = effectiveTransactions.any { it.type == "融資買進" }
        val longInvestment = if (hasMarginPurchase) {
            marginSummary.selfFundedCapital + totalSellFeeAndTax
        } else {
            totalInvestment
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
        var totalPL = marketValue - costBasis
        var estimatedExitCost = 0.0

        if (preDeductSellFees && marketValue > 0.0 && !StockMarket.isUs(stock.market)) {
            val sellFee = estimateTaiwanSellFee(
                transactions = effectiveTransactions,
                currentPrice = currentPrice,
                feeSettingsByAccount = feeSettingsByAccount,
                sharedFeeSettings = sharedFeeSettings,
                valuationDate = transactionCutoffMillis,
            )
            val taxRate = if (stock.stockType == "ETF") 0.001 else 0.003
            val sellTax = marketValue * taxRate
            estimatedExitCost = sellFee + sellTax
            totalPL -= estimatedExitCost
        }

        val shortIncome = effectiveTransactions.filter { it.type == "融券賣出" }.sumOf { it.income }
        val shortCoverExpense = effectiveTransactions.filter { it.type == "買券還券" }.sumOf { it.expense }
        totalPL += shortIncome - shortCoverExpense - shortMarketLiability - shortSummary.accruedBorrowFee - shortSummary.compensationExpense
        totalPL -= marginSummary.totalInterestExpense

        val profitLossBreakdown = if (includeProfitLossBreakdown) {
            ProfitLossBreakdownSupport.calculate(
                transactions = effectiveTransactions,
                valuationDate = currentDateMillis,
                legacyTotalProfitLoss = totalPL,
                marginSummary = marginSummary,
                marginDayCount = marginDayCount,
                includeDividendIncome = !excludeDividendIncomeFromReturns,
                transactionCutoffMillis = transactionCutoffMillis
            )
        } else {
            null
        }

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
                val xirrZoneId = HistoryChartCalculationSupport.zoneIdForMarket(stock.market)
                val cashFlows = buildCashFlowsForStock(
                    effectiveTransactions,
                    currentPrice,
                    shares,
                    currentDateMillis,
                    marginDayCount = marginDayCount,
                    marginSummary = marginSummary,
                    shortSummary = shortSummary,
                    includeDividendIncome = !excludeDividendIncomeFromReturns,
                    includeFutureTransactions = includeFutureTransactions,
                    transactionDateMapper = { transactionDate ->
                        TransactionDateSupport.moveToZoneDateStartMillis(
                            transactionDate,
                            xirrZoneId
                        )
                    },
                    transactionsAreOrdered = true
                )
                ReturnRateCalculator.calculateXirrPercentage(
                    cashFlows = cashFlows,
                    zoneId = xirrZoneId
                ) ?: 0.0
            }
        }

        return HoldingInfo(
            stock = stock,
            shares = shares,
            averageCost = averageCost,
            buyAverage = buyAverage,
            totalInvestment = investmentBasis.cumulative,
            remainingPositionInvestment = investmentBasis.remaining,
            sellAverage = sellAverage,
            dividendIncome = totalDividendIncome,
            currentPrice = currentPrice,
            marketValue = marketValue,
            totalPL = totalPL,
            totalPLPercentage = totalPLPercentage,
            dailyChange = dailyChange,
            dailyChangePercentage = dailyChangePercentage,
            limitState = limitState
            ,marginOutstandingPrincipal = marginSummary.outstandingPrincipal
            ,marginAccruedInterest = marginSummary.accruedInterest
            ,marginNetEquity = marketValue - marginSummary.outstandingPrincipal - marginSummary.accruedInterest
            ,shortOutstandingShares = shortSummary.outstandingShares
            ,shortMarketLiability = shortMarketLiability
            ,shortAccruedBorrowFee = shortSummary.accruedBorrowFee
            ,shortCompensationExpense = shortSummary.compensationExpense
            ,profitLossBreakdown = profitLossBreakdown
        )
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
            val replay = HoldingCalculationSupport.replayLongPosition(
                accountTransactions.sortedWith(
                    compareBy<StockTransaction> { it.date }
                        .thenBy { it.recordTime }
                        .thenBy { it.id }
                ),
                valuationDate = valuationDate,
                transactionsAreOrdered = true
            )
            val shares = replay.shares
            if (shares <= 0.0) return@sumOf 0.0
            val marketValue = shares * currentPrice
            val feeSettings = feeSettingsByAccount[accountTransactions.first().accountId] ?: sharedFeeSettings
            val minimumFee = TransactionCostSupport.minimumTaiwanSellFee(
                shares = shares,
                minFeeRegular = feeSettings.minFeeRegular.toDouble(),
                minFeeOddLot = feeSettings.minFeeOddLot.toDouble()
            )
            (marketValue * 0.001425 * feeSettings.feeDiscount)
                .coerceAtLeast(minimumFee)
        }

    internal fun buildCashFlowsForStock(
        transactions: List<StockTransaction>,
        currentPrice: Double,
        shares: Double,
        currentDateMillis: Long,
        currencyRate: Double = 1.0,
        marginDayCount: Int = 365,
        marginSummary: MarginSummary? = null,
        shortSummary: ShortSellingSummary? = null,
        includeDividendIncome: Boolean = true,
        includeFutureTransactions: Boolean = false,
        transactionDateMapper: (Long) -> Long = { it },
        transactionsAreOrdered: Boolean = false,
        terminalDateMillis: Long? = null
    ): List<CashFlow> = buildStockCashFlowsForXirr(
        transactions = transactions,
        currentPrice = currentPrice,
        shares = shares,
        currentDateMillis = currentDateMillis,
        currencyRate = currencyRate,
        marginDayCount = marginDayCount,
        marginSummary = marginSummary,
        shortSummary = shortSummary,
        includeDividendIncome = includeDividendIncome,
        includeFutureTransactions = includeFutureTransactions,
        transactionDateMapper = transactionDateMapper,
        transactionsAreOrdered = transactionsAreOrdered,
        terminalDateMillis = terminalDateMillis
    )
}

internal fun buildStockCashFlowsForXirr(
    transactions: List<StockTransaction>,
    currentPrice: Double,
    shares: Double,
    currentDateMillis: Long,
    currencyRate: Double = 1.0,
    marginDayCount: Int = 365,
    marginSummary: MarginSummary? = null,
    shortSummary: ShortSellingSummary? = null,
    includeDividendIncome: Boolean = true,
    includeFutureTransactions: Boolean = false,
    transactionDateMapper: (Long) -> Long = { it },
    transactionsAreOrdered: Boolean = false,
    terminalDateMillis: Long? = null
): List<CashFlow> {
        val transactionCutoffMillis = TransactionDateSupport.effectiveTransactionCutoffMillis(
            valuationDateMillis = currentDateMillis,
            context = TransactionValuationContext.CURRENT,
            includeFutureTransactions = includeFutureTransactions
        )
        val effectiveTransactions = if (transactionsAreOrdered) {
            transactions.filter { it.date <= transactionCutoffMillis }
        } else {
            HoldingCalculationSupport.transactionsAtOrBefore(transactions, transactionCutoffMillis)
        }
        val xirrTerminalDateMillis = terminalDateMillis ?: if (includeFutureTransactions) {
            effectiveTransactions
                .maxOfOrNull { transactionDateMapper(it.date) }
                ?.let { maxOf(currentDateMillis, it) }
                ?: currentDateMillis
        } else {
            currentDateMillis
        }
        val cashFlows = effectiveTransactions.mapNotNull { transaction ->
            when (transaction.type) {
                "買進" -> CashFlow(transactionDateMapper(transaction.date), -transaction.expense * currencyRate)
                "融資買進" -> CashFlow(transactionDateMapper(transaction.date), -(if (transaction.marginSelfFundedOverridden) transaction.marginSelfFunded else transaction.expense - transaction.marginPrincipal) * currencyRate)
                "賣出" -> CashFlow(transactionDateMapper(transaction.date), (transaction.income - transaction.marginRepayment - transaction.marginActualInterest) * currencyRate)
                "融資還款" -> CashFlow(transactionDateMapper(transaction.date), -(transaction.marginRepayment + transaction.marginActualInterest) * currencyRate)
                "配息" -> if (includeDividendIncome) {
                    CashFlow(
                        transactionDateMapper(transaction.date),
                        HoldingCalculationSupport.resolveDividendIncome(transaction) * currencyRate
                    )
                } else {
                    null
                }
                "減資" -> CashFlow(transactionDateMapper(transaction.date), transaction.cashReturned * currencyRate)
                else -> null
            }
        }.toMutableList()

        val margin = marginSummary ?: MarginCalculationSupport.calculate(
            transactions = effectiveTransactions,
            valuationDate = currentDateMillis,
            dayCount = marginDayCount,
            transactionsAreOrdered = true,
            transactionCutoffMillis = transactionCutoffMillis
        )
        cashFlows += ShortSellingCalculationSupport.buildXirrCashFlows(
            transactions = effectiveTransactions,
            valuationDate = currentDateMillis,
            currentPrice = currentPrice,
            dayCount = marginDayCount,
            shortSummary = shortSummary,
            transactionDateMapper = transactionDateMapper,
            transactionsAreOrdered = true,
            transactionCutoffMillis = transactionCutoffMillis,
            terminalDate = xirrTerminalDateMillis
        ).map { it.copy(amount = it.amount * currencyRate) }

        val hasValuedPosition = shares > 0.0 && currentPrice > 0.0
        val hasMarginDebt = margin.outstandingPrincipal > 0.0 || margin.accruedInterest > 0.0
        if (hasValuedPosition || hasMarginDebt) {
            cashFlows.add(CashFlow(xirrTerminalDateMillis, (shares * currentPrice - margin.outstandingPrincipal - margin.accruedInterest) * currencyRate))
        }

        return cashFlows
    }

internal fun Flow<List<StockTransaction>>.orderedTransactionsByStock(): Flow<Map<String, List<StockTransaction>>> =
    distinctUntilChanged().map { transactions ->
        transactions.groupBy { it.toStockKey().cacheKey() }.mapValues { (_, rows) ->
            rows.sortedWith(compareBy<StockTransaction> { it.date }.thenBy { it.recordTime }.thenBy { it.id })
        }
    }.flowOn(Dispatchers.Default)
