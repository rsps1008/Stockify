package com.rsps1008.stockify.ui.screens

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.rsps1008.stockify.StockifyApplication
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import com.rsps1008.stockify.ui.viewmodel.AddTransactionViewModel
import com.rsps1008.stockify.ui.viewmodel.EditTransactionState
import com.rsps1008.stockify.ui.viewmodel.calculateSupplementaryHealthInsurancePremium
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import com.rsps1008.stockify.ui.viewmodel.ViewModelFactory
import com.rsps1008.stockify.ui.viewmodel.TRANSACTION_SUBMISSION_IN_PROGRESS
import com.rsps1008.stockify.ui.navigation.Screen
import com.rsps1008.stockify.data.dividend.YahooDividendRepository
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.calculateStockDividendShares
import com.rsps1008.stockify.data.formatMarketAmount
import com.rsps1008.stockify.data.formatShareInputValue
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AddTransactionButtonShape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTransactionScreen(
    navController: NavController,
    transactionId: Int?,
    prefillStockCode: String? = null,
    prefillMarket: String? = null,
    prefillDate: Long? = null,
    hasInvalidTransactionId: Boolean = false
) {
    if (hasInvalidTransactionId) {
        EditTransactionMissingContent(
            onBack = { popBackStackOrNavigateToTransactions(navController) }
        )
        return
    }

    val application = LocalContext.current.applicationContext as StockifyApplication
    val locale = LocalConfiguration.current.locales[0]
    val viewModel: AddTransactionViewModel = viewModel(
        factory = ViewModelFactory(
            stockDao = application.database.stockDao(),
            settingsDataStore = application.settingsDataStore,
            transactionId = transactionId,
            application = application,
            appDatabase = application.database,
            realtimeStockDataService = application.realtimeStockDataService,
            dividendRepository = YahooDividendRepository(application.httpClient),
            exchangeRateService = application.exchangeRateService
        )
    )
    val context = LocalContext.current
    val stockSearchResults by viewModel.stockSearchResults.collectAsState()
    val transactionToEdit by viewModel.transactionToEdit.collectAsState()
    val editTransactionState by viewModel.editTransactionState.collectAsState()

    if (transactionId != null) {
        when (editTransactionState) {
            EditTransactionState.Loading -> {
                EditTransactionLoadingContent()
                return
            }
            EditTransactionState.Missing -> {
                EditTransactionMissingContent(
                    onBack = { popBackStackOrNavigateToTransactions(navController) }
                )
                return
            }
            else -> Unit
        }
    }

    val fee by viewModel.fee.collectAsState()
    val tax by viewModel.tax.collectAsState()
    val taxRate by viewModel.taxRate.collectAsState()
    val expense by viewModel.expense.collectAsState()
    val income by viewModel.income.collectAsState()
    val feeSettings by viewModel.feeSettings.collectAsState()
    val defaultDividendFee by viewModel.defaultDividendFee.collectAsState()
    val calculationRoundingMode by viewModel.calculationRoundingMode.collectAsState()
    val selectedAccountId by viewModel.selectedAccountId.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val marginFeatureEnabled by viewModel.marginFeatureEnabled.collectAsState()
    val marginLots by viewModel.marginLots.collectAsState()
    val defaultMarginAnnualRate by viewModel.defaultMarginAnnualRate.collectAsState()
    val shortSellingFeatureEnabled by viewModel.shortSellingFeatureEnabled.collectAsState()
    val shortLots by viewModel.shortLots.collectAsState()
    val defaultShortBorrowAnnualRate by viewModel.defaultShortBorrowAnnualRate.collectAsState()
    var dividendFee by remember { mutableStateOf("") }
    var supplementaryHealthInsurancePremium by remember { mutableStateOf("") }
    var dividendIncome by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    var stockName by remember { mutableStateOf("") }
    var stockCode by remember { mutableStateOf("") }
    var selectedStock by remember { mutableStateOf<Stock?>(null) }
    var date by remember { mutableStateOf(normalizeTransactionDateMillis(System.currentTimeMillis())) }
    var transactionType by remember { mutableStateOf("買進") }
    var previousTransactionType by remember { mutableStateOf("買進") }
    var price by remember { mutableStateOf("") } // Represents total amount for dividend, price per share for buy/sell
    var shares by remember { mutableStateOf("") } // Represents shares for buy/sell/stock_dividend
    var note by remember { mutableStateOf("") }
    var marginPrincipal by remember { mutableStateOf("") }
    var marginAnnualRate by remember { mutableStateOf("") }
    var marginRepaymentLotId by remember { mutableStateOf("") }
    var marginRepayment by remember { mutableStateOf("") }
    var marginSelfFunded by remember { mutableStateOf("") }
    var marginSelfFundedOverridden by remember { mutableStateOf(false) }
    var marginActualInterest by remember { mutableStateOf("") }
    var sellRepaysMargin by remember { mutableStateOf(false) }
    var marginLotMenuExpanded by remember { mutableStateOf(false) }
    var shortBorrowAnnualRate by remember { mutableStateOf("") }
    var shortLotId by remember { mutableStateOf("") }
    var shortLotMenuExpanded by remember { mutableStateOf(false) }
    var shortCompensation by remember { mutableStateOf("") }

    var showDatePicker by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var isSubmitting by remember(transactionId) { mutableStateOf(false) }

    // Optional fields for dividend calculation
    var cashDividend by remember { mutableStateOf("") }
    var exDividendShares by remember { mutableStateOf("") }
    var shouldAutoCalculateSupplementaryHealthInsurancePremium by remember(transactionId) {
        mutableStateOf(transactionId == null)
    }

    val defaultDividendFeeForStock = remember(stockCode, defaultDividendFee) {
        if (StockMarket.isUs(StockMarket.inferFromCode(stockCode))) {
            0
        } else {
            defaultDividendFee
        }
    }

    // Optional fields for stock dividend calculation
    var stockDividendRate by remember { mutableStateOf("") }
    var exRightsShares by remember { mutableStateOf("") }

    var isDayTrading by remember { mutableStateOf(false) }
    var hasUserEditedTradeInputs by remember(transactionId) {
        mutableStateOf(transactionId == null)
    }
    var hasInitializedEditState by remember(transactionId) { mutableStateOf(false) }

    // Capital Reduction fields
    var capitalReductionRatio by remember { mutableStateOf("") }
    var sharesBeforeReduction by remember { mutableStateOf("") }
    val sharesAfterReduction = remember(sharesBeforeReduction, capitalReductionRatio) {
        val before = sharesBeforeReduction.toDoubleOrNull() ?: 0.0
        val ratio = capitalReductionRatio.toDoubleOrNull() ?: 0.0
        if (before > 0 && ratio > 0) {
            formatShareInputValue(before * (1 - ratio / 100))
        } else {
            ""
        }
    }
    var cashReturned by remember { mutableStateOf("") }

    // Stock Split fields
    var stockSplitRatio by remember { mutableStateOf("") }
    var sharesBeforeSplit by remember { mutableStateOf("") }
    val sharesAfterSplit = remember(sharesBeforeSplit, stockSplitRatio) {
        val before = sharesBeforeSplit.toDoubleOrNull() ?: 0.0
        val ratio = stockSplitRatio.toDoubleOrNull() ?: 0.0
        if (before > 0 && ratio > 0) {
            formatShareInputValue(before * ratio)
        } else {
            ""
        }
    }

    val transactionMarket = StockMarket.normalize(
        selectedStock?.market ?: prefillMarket ?: StockMarket.inferFromCode(stockCode)
    )
    val isUsStock = StockMarket.isUs(transactionMarket)
    val isTwStock = StockMarket.isTw(transactionMarket)
    val shareStep = if (isUsStock) 1.0 else 1000.0
    val selectedMarginLot = marginLots.firstOrNull { it.lotId == marginRepaymentLotId }
    val selectedShortLot = shortLots.firstOrNull { it.lotId == shortLotId }
    val effectiveMarginRepayment = resolveSellMarginRepayment(marginRepayment, income)
    val onTradePriceChanged: (String) -> Unit = { value ->
        price = value
        hasUserEditedTradeInputs = true
    }
    val onTradeSharesChanged: (String) -> Unit = { value ->
        shares = value
        hasUserEditedTradeInputs = true
    }
    val selectTransactionType: (String) -> Unit = { type ->
        if (shouldApplyTransactionTypeChange(transactionType, type)) {
            transactionType = type
            hasUserEditedTradeInputs = true
            if (type != "賣出") isDayTrading = false
        }
    }

    LaunchedEffect(prefillStockCode, prefillMarket, prefillDate) {
        if (transactionId == null) {
            prefillDate?.let { date = normalizeTransactionDateMillis(it) }
            val stock = if (prefillStockCode != null) {
                viewModel.getStockByCode(prefillStockCode, prefillMarket ?: StockMarket.inferFromCode(prefillStockCode))
            } else {
                null
            }
            if (stock != null) {
                selectedStock = stock
                stockName = stock.name
                stockCode = stock.code
                expanded = false
            }
        }
    }

    LaunchedEffect(
        price,
        shares,
        transactionType,
        stockCode,
        feeSettings,
        calculationRoundingMode,
        isDayTrading,
        hasUserEditedTradeInputs
    ) {
        if (!shouldAutoCalculateTransactionCosts(transactionId, hasUserEditedTradeInputs)) {
            return@LaunchedEffect
        }
        val tradePrice = price.toDoubleOrNull() ?: 0.0
        val tradeShares = shares.toDoubleOrNull() ?: 0.0
        when (transactionType) {
            "買進", "融資買進" -> {
                if (tradePrice > 0.0 && tradeShares > 0.0) {
                    viewModel.calculateBuyCosts(tradePrice, tradeShares, transactionMarket)
                } else {
                    viewModel.resetCalculatedValues()
                }
            }
            "買券還券" -> {
                if (tradePrice > 0.0 && tradeShares > 0.0) {
                    viewModel.calculateBuyCosts(tradePrice, tradeShares, transactionMarket)
                } else {
                    viewModel.resetCalculatedValues()
                }
            }
            "賣出", "融券賣出" -> {
                if (tradePrice > 0.0 && tradeShares > 0.0) {
                    viewModel.calculateSellCosts(
                        tradePrice,
                        tradeShares,
                        transactionMarket,
                        selectedStock?.stockType ?: "",
                        isDayTrading = transactionType == "賣出" && isDayTrading,
                        isBondEtf = stockCode.endsWith("B", ignoreCase = true)
                    )
                } else {
                    viewModel.resetCalculatedValues()
                }
            }
            else -> viewModel.resetCalculatedValues()
        }
    }

    LaunchedEffect(transactionType, expense, marginPrincipal, marginSelfFundedOverridden) {
        if (transactionType == "融資買進" && !marginSelfFundedOverridden) {
            marginSelfFunded = autoCalculatedMarginSelfFundedText(expense, marginPrincipal)
        }
    }

    LaunchedEffect(stockCode, selectedAccountId, transactionType, date, transactionToEdit?.id, marginFeatureEnabled, shortSellingFeatureEnabled) {
        if ((marginFeatureEnabled || transactionId != null) &&
            stockCode.isNotBlank() &&
            (transactionType == "融資還款" || transactionType == "賣出")
        ) {
            viewModel.loadMarginLots(stockCode, date, transactionToEdit?.id, transactionMarket)
        }
        if ((shortSellingFeatureEnabled || transactionId != null) &&
            stockCode.isNotBlank() &&
            (transactionType == "買券還券" || transactionType == "融券補償")
        ) {
            viewModel.loadShortLots(stockCode, date, transactionToEdit?.id, transactionMarket)
        }
    }

    LaunchedEffect(stockName) {
        viewModel.updateStockSearchQuery(stockName)
        expanded = stockName.isNotBlank() && stockCode.isBlank()
    }

    // Load data when editing an existing transaction
    LaunchedEffect(transactionToEdit) {
        if (!hasInitializedEditState && transactionToEdit != null) {
            val it = transactionToEdit!!
            val stock = viewModel.getStockByCode(it.stockCode, it.market)
            selectedStock = stock
            stockName = stock?.name ?: ""
            stockCode = stock?.code ?: ""
            date = normalizeTransactionDateMillis(it.date)
            transactionType = it.type
            note = it.note

            when (it.type) {
                "買進" -> {
                    price = it.buyPrice.toString()
                    shares = formatShareInputValue(it.buyShares)
                }
                "賣出" -> {
                    price = it.sellPrice.toString()
                    shares = formatShareInputValue(it.sellShares)
                    sellRepaysMargin = it.marginRepaymentLotId.isNotBlank()
                    marginRepaymentLotId = it.marginRepaymentLotId
                    marginRepayment = if (it.marginRepayment > 0.0) it.marginRepayment.toString() else ""
                    marginActualInterest = if (it.marginActualInterest > 0.0) it.marginActualInterest.toString() else ""
                }
                "融資買進" -> {
                    price = it.buyPrice.toString()
                    shares = formatShareInputValue(it.buyShares)
                    marginPrincipal = it.marginPrincipal.toString()
                    marginAnnualRate = it.marginAnnualRate.toString()
                    marginSelfFundedOverridden = it.marginSelfFundedOverridden
                    marginSelfFunded = if (it.marginSelfFundedOverridden) it.marginSelfFunded.toString() else ""
                }
                "融資還款" -> {
                    marginRepaymentLotId = it.marginRepaymentLotId
                    marginRepayment = it.marginRepayment.toString()
                    marginActualInterest = it.marginActualInterest.toString()
                    price = it.marginRepayment.toString()
                }
                "融券賣出" -> {
                    price = it.sellPrice.toString()
                    shares = formatShareInputValue(it.sellShares)
                    shortBorrowAnnualRate = it.shortBorrowAnnualRate.toString()
                }
                "買券還券" -> {
                    price = it.buyPrice.toString()
                    shares = formatShareInputValue(it.shortCoverShares)
                    shortLotId = it.shortCoverLotId
                }
                "融券補償" -> {
                    shortLotId = it.shortCompensationLotId
                    shortCompensation = it.shortCompensation.toString()
                }
                "配息" -> {
                    cashDividend = if (it.cashDividend != 0.0) it.cashDividend.toString() else ""
                    exDividendShares = if (it.exDividendShares != 0.0) formatShareInputValue(it.exDividendShares) else ""
                    price = formatDividendAmountInput(it.income + it.fee + it.supplementaryHealthInsurancePremium, stock?.market)
                    dividendIncome = formatDividendAmountInput(it.income, stock?.market)
                    dividendFee = it.fee.toString()
                    supplementaryHealthInsurancePremium = formatDividendAmountInput(it.supplementaryHealthInsurancePremium, stock?.market)
                    shouldAutoCalculateSupplementaryHealthInsurancePremium = false
                }
                "配股" -> {
                    stockDividendRate = if (it.stockDividend != 0.0) it.stockDividend.toString() else ""
                    exRightsShares = if (it.exRightsShares != 0.0) formatShareInputValue(it.exRightsShares) else ""
                    shares = formatShareInputValue(it.dividendShares)
                }
                "減資" -> {
                    capitalReductionRatio = it.capitalReductionRatio.toString()
                    sharesBeforeReduction = it.sharesBeforeReduction.toString()
                    cashReturned = it.cashReturned.toString()
                }
                "分割" -> {
                    stockSplitRatio = it.stockSplitRatio.toString()
                    sharesBeforeSplit = it.sharesBeforeSplit.toString()
                }
            }
            hasInitializedEditState = true
        }
    }

    // Reset fields when transaction type changes for a new transaction
    LaunchedEffect(transactionType, defaultDividendFeeForStock) {
        if (transactionId == null) { // Only for new transactions
            val switchingBetweenBuyAndSell =
                (previousTransactionType == "買進" || previousTransactionType == "賣出") &&
                    (transactionType == "買進" || transactionType == "賣出") &&
                    previousTransactionType != transactionType

            if (!switchingBetweenBuyAndSell) {
                price = ""
                shares = ""
            }
            cashDividend = ""
            exDividendShares = ""
            stockDividendRate = ""
            exRightsShares = ""
            dividendFee = defaultDividendFeeForStock.toString()
            supplementaryHealthInsurancePremium = ""
            dividendIncome = ""
            capitalReductionRatio = ""
            sharesBeforeReduction = ""
            cashReturned = ""
            stockSplitRatio = ""
            sharesBeforeSplit = ""
            marginPrincipal = ""
            marginAnnualRate = ""
            marginRepaymentLotId = ""
            marginRepayment = ""
            marginSelfFunded = ""
            marginSelfFundedOverridden = false
            marginActualInterest = ""
            shortBorrowAnnualRate = ""
            shortLotId = ""
            shortCompensation = ""
            sellRepaysMargin = false
            previousTransactionType = transactionType
        }
    }

    LaunchedEffect(
        transactionType,
        marginAnnualRate,
        shortBorrowAnnualRate,
        defaultMarginAnnualRate,
        defaultShortBorrowAnnualRate
    ) {
        if (transactionType == "融資買進" && marginAnnualRate.isBlank()) {
            marginAnnualRate = annualRateInputText(defaultMarginAnnualRate)
        }
        if (transactionType == "融券賣出" && shortBorrowAnnualRate.isBlank()) {
            shortBorrowAnnualRate = annualRateInputText(defaultShortBorrowAnnualRate)
        }
    }

    LaunchedEffect(
        cashDividend,
        exDividendShares,
        transactionMarket,
        calculationRoundingMode,
        shouldAutoCalculateSupplementaryHealthInsurancePremium
    ) {
        if (transactionType == "配息" && shouldAutoCalculateSupplementaryHealthInsurancePremium) {
            val pps = cashDividend.toDoubleOrNull()
            val sharesForDividend = exDividendShares.toDoubleOrNull()
            if (pps != null && sharesForDividend != null) {
                val grossAmount = viewModel.roundCalculatedCurrency(pps * sharesForDividend, transactionMarket)
                supplementaryHealthInsurancePremium = formatDividendAmountInput(
                    calculateSupplementaryHealthInsurancePremium(grossAmount, transactionMarket),
                    transactionMarket
                )
            }
        }
    }

    // Auto-calculate total dividend amount.
    LaunchedEffect(
        cashDividend,
        exDividendShares,
        dividendFee,
        supplementaryHealthInsurancePremium,
        transactionMarket,
        calculationRoundingMode
    ) {
        if (transactionType == "配息") {
            val pps = cashDividend.toDoubleOrNull()
            val s = exDividendShares.toDoubleOrNull()
            if (pps != null && s != null) {
                val grossAmount = viewModel.roundCalculatedCurrency(pps * s, transactionMarket)
                price = formatDividendAmountInput(grossAmount, transactionMarket)
                val feeAmount = dividendFee.toDoubleOrNull() ?: 0.0
                val premiumAmount = supplementaryHealthInsurancePremium.toDoubleOrNull() ?: 0.0
                val netAmount = viewModel.roundCalculatedCurrency(
                    (grossAmount - feeAmount - premiumAmount).coerceAtLeast(0.0),
                    transactionMarket
                )
                dividendIncome = formatDividendAmountInput(netAmount, transactionMarket)
            }
        }
    }

    // Auto-calculate total stock dividend shares
    LaunchedEffect(stockDividendRate, exRightsShares, calculationRoundingMode, isUsStock) {
        if (transactionType == "配股") {
            val rate = stockDividendRate.toDoubleOrNull()
            val baseShares = exRightsShares.toDoubleOrNull()
            if (rate != null && baseShares != null) {
                val calculatedShares = calculateStockDividendShares(
                    stockDividend = rate,
                    exRightsShares = baseShares,
                    market = transactionMarket
                )
                shares = formatShareInputValue(
                    if (isUsStock) calculatedShares else viewModel.roundCalculatedAmount(calculatedShares)
                )
            }
        }
    }

    val isEditTargetReady = transactionId == null || editTransactionState is EditTransactionState.Ready
    val isFormValid = isEditTargetReady && when (transactionType) {
        "買進", "融資買進", "賣出", "融券賣出" ->
            stockName.isNotBlank() &&
            stockCode.isNotBlank() &&
            (price.toDoubleOrNull() ?: 0.0) > 0.0 &&
            (shares.toDoubleOrNull() ?: 0.0) > 0.0 &&
            (transactionType != "融資買進" || (
                isTwStock &&
                (marginPrincipal.toDoubleOrNull() ?: 0.0) > 0.0 &&
                    (marginPrincipal.toDoubleOrNull() ?: 0.0) <= expense &&
                    (marginAnnualRate.toDoubleOrNull() ?: -1.0) >= 0.0 &&
                    (marginSelfFunded.isBlank() ||
                        ((marginSelfFunded.toDoubleOrNull() ?: -1.0) in 0.0..expense)
                    )
                )) &&
            (transactionType != "融券賣出" || (isTwStock && (shortBorrowAnnualRate.toDoubleOrNull() ?: -1.0) >= 0.0)) &&
            (transactionType != "賣出" || !sellRepaysMargin || (
                selectedMarginLot != null &&
                    effectiveMarginRepayment != null &&
                    effectiveMarginRepayment > 0.0 &&
                    effectiveMarginRepayment <= selectedMarginLot.remainingPrincipal &&
                    (marginActualInterest.isBlank() || (marginActualInterest.toDoubleOrNull() ?: -1.0) >= 0.0)
                ))
        "買券還券" -> stockName.isNotBlank() && stockCode.isNotBlank() && isTwStock && selectedShortLot != null &&
            (price.toDoubleOrNull() ?: 0.0) > 0.0 && (shares.toDoubleOrNull() ?: 0.0) > 0.0 &&
            (shares.toDoubleOrNull() ?: 0.0) <= selectedShortLot.remainingShares
        "融券補償" -> stockName.isNotBlank() && stockCode.isNotBlank() && isTwStock && selectedShortLot != null && (shortCompensation.toDoubleOrNull() ?: 0.0) > 0.0
        "融資還款" ->
            stockName.isNotBlank() && stockCode.isNotBlank() && isTwStock && selectedMarginLot != null &&
                isValidMarginRepaymentAmounts(
                    repaymentText = marginRepayment,
                    actualInterestText = marginActualInterest,
                    remainingPrincipal = selectedMarginLot.remainingPrincipal
                )
        "配息" ->
            stockName.isNotBlank() &&
            stockCode.isNotBlank() &&
            ((price.toDoubleOrNull() ?: -1.0) >= 0.0 ||
                (dividendIncome.toDoubleOrNull() ?: -1.0) >= 0.0) &&
            (supplementaryHealthInsurancePremium.isBlank() ||
                (supplementaryHealthInsurancePremium.toDoubleOrNull() ?: -1.0) >= 0.0)
        "配股" ->
            stockName.isNotBlank() &&
            stockCode.isNotBlank() &&
            (shares.toDoubleOrNull() ?: 0.0) > 0.0
        "減資" ->
            stockName.isNotBlank() &&
            stockCode.isNotBlank() &&
            (capitalReductionRatio.toDoubleOrNull()?.let { it > 0.0 && it < 100.0 } == true) &&
            (sharesBeforeReduction.toDoubleOrNull() ?: 0.0) > 0.0 &&
            (cashReturned.toDoubleOrNull() ?: 0.0) >= 0.0
        "分割" ->
            stockName.isNotBlank() &&
            stockCode.isNotBlank() &&
            (stockSplitRatio.toDoubleOrNull() ?: 0.0) > 0.0 &&
            (sharesBeforeSplit.toDoubleOrNull() ?: 0.0) > 0.0
        else -> false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(text = "選擇帳戶", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        var accountDropdownExpanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { accountDropdownExpanded = true },
                modifier = Modifier.fillMaxWidth(),
                shape = AddTransactionButtonShape
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeAccount = accounts.find { it.id == selectedAccountId }
                    Text(text = activeAccount?.name ?: "預設帳戶")
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Dropdown"
                    )
                }
            }
            DropdownMenu(
                expanded = accountDropdownExpanded,
                onDismissRequest = { accountDropdownExpanded = false },
                modifier = Modifier.fillMaxWidth()
            ) {
                accounts.forEach { account ->
                    DropdownMenuItem(
                        text = { Text(account.name) },
                        onClick = {
                            if (financingLotScopeChanged(
                                    currentStockCode = stockCode,
                                    currentAccountId = selectedAccountId,
                                    newStockCode = stockCode,
                                    newAccountId = account.id
                                )
                            ) {
                                marginRepaymentLotId = ""
                                shortLotId = ""
                            }
                            viewModel.selectAccount(account.id)
                            accountDropdownExpanded = false
                        }
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        if (transactionId == null) {
            Text(text = "股票名稱或代號", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Box {
                OutlinedTextField(
                    value = stockName,
                    onValueChange = {
                        stockName = it
                        selectedStock = null
                        marginRepaymentLotId = ""
                        shortLotId = ""
                        stockCode = ""
                        hasUserEditedTradeInputs = true
                    },
                    placeholder = { Text("輸入股票名稱或代號搜尋") },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    },
                    colors = ExposedDropdownMenuDefaults.textFieldColors()
                )

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.fillMaxWidth(),
                    properties = PopupProperties(focusable = false)  // ✅ 讓選單不要搶焦點
                ) {
                    stockSearchResults.forEach { selectionOption ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "${selectionOption.market} ${selectionOption.code}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = selectionOption.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                if (transactionMarketChanged(
                                        currentStockCode = stockCode,
                                        newStockCode = selectionOption.code,
                                        currentMarket = transactionMarket,
                                        newMarket = selectionOption.market
                                    )
                                ) {
                                    viewModel.resetCalculatedValues()
                                }
                                if (financingLotScopeChanged(
                                        currentStockCode = stockCode,
                                        currentAccountId = selectedAccountId,
                                        newStockCode = selectionOption.code,
                                        newAccountId = selectedAccountId,
                                        currentMarket = transactionMarket,
                                        newMarket = selectionOption.market
                                    )
                                ) {
                                    marginRepaymentLotId = ""
                                    shortLotId = ""
                                }
                                stockName = selectionOption.name
                                stockCode = selectionOption.code
                                selectedStock = selectionOption
                                hasUserEditedTradeInputs = true
                                expanded = false
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            LabeledOutlinedTextField(
                label = "股票代號",
                value = formatStockCodeLabel(selectedStock),
                onValueChange = {},
                readOnly = true
            )
        } else {
            LabeledOutlinedTextField(
                label = "股票",
                value = formatStockDisplayLabel(selectedStock, stockCode, stockName),
                onValueChange = {},
                readOnly = true
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(text = "交易日期", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = { showDatePicker = true },
            shape = AddTransactionButtonShape
        ) {
            Text(text = SimpleDateFormat("yyyy/MM/dd", locale).format(Date(date)))
        }
        if (showDatePicker) {
            val datePickerState = rememberDatePickerState(
                initialSelectedDateMillis = transactionDateToDatePickerMillis(date)
            )
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(
                        onClick = {
                            date = datePickerState.selectedDateMillis
                                ?.let(::datePickerSelectionToTransactionDateMillis)
                                ?: date
                            showDatePicker = false
                        }
                    ) { Text("確定") }
                },
                dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("取消") } }
            ) {
                DatePicker(state = datePickerState)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(text = "交易類型", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            TransactionTypeChip("買進", transactionType == "買進") { selectTransactionType("買進") }
            TransactionTypeChip("賣出", transactionType == "賣出") { selectTransactionType("賣出") }
            TransactionTypeChip("配息", transactionType == "配息") { selectTransactionType("配息") }
            TransactionTypeChip("配股", transactionType == "配股") { selectTransactionType("配股") }
            TransactionTypeChip("減資", transactionType == "減資") { selectTransactionType("減資") }
            TransactionTypeChip("分割", transactionType == "分割") { selectTransactionType("分割") }
        }
        if (marginFeatureEnabled && !isUsStock) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                TransactionTypeChip("融資買進", transactionType == "融資買進") { selectTransactionType("融資買進") }
                TransactionTypeChip("還融資", transactionType == "融資還款") { selectTransactionType("融資還款") }
                TransactionTypeChip("融券賣出", transactionType == "融券賣出") { selectTransactionType("融券賣出") }
                TransactionTypeChip("買券還券", transactionType == "買券還券") { selectTransactionType("買券還券") }
                TransactionTypeChip("融券補償", transactionType == "融券補償") { selectTransactionType("融券補償") }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        when (transactionType) {
            "買進", "融資買進" -> {
                // 買進上面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        LabeledOutlinedTextField(
                            label = "買進價格",
                            value = price,
                            onValueChange = onTradePriceChanged,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ShareInputWithStepper(
                            label = "買進股數",
                            value = shares,
                            onValueChange = onTradeSharesChanged,
                            step = shareStep,
                            allowDecimal = isUsStock
                        )
                        if (transactionType == "融資買進") {
                            Spacer(modifier = Modifier.height(8.dp))
                            LabeledOutlinedTextField(
                                label = "融資本金",
                                value = marginPrincipal,
                                onValueChange = { marginPrincipal = it },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LabeledOutlinedTextField(
                                label = "年利率 (%)",
                                value = marginAnnualRate,
                                onValueChange = { marginAnnualRate = it },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LabeledOutlinedTextField(
                                label = "融資自備款（可覆寫自動推算）",
                                value = marginSelfFunded,
                                onValueChange = {
                                    marginSelfFunded = it
                                    marginSelfFundedOverridden = it.isNotBlank()
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                // 買進下面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        // 手續費
                        EditableTextStyled(
                            label = "手續費 (點擊數字修改)",
                            value = formatFeeDisplayValue(fee, transactionMarket),
                            onValueChange = { newFee ->
                                viewModel.updateFee(
                                    newFee = newFee.toDoubleOrNull() ?: 0.0,
                                    price = price.toDoubleOrNull() ?: 0.0,
                                    shares = shares.toDoubleOrNull() ?: 0.0,
                                    type = "買進",
                                    market = transactionMarket
                                )
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )
                        androidx.compose.material3.HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        // 支出金額
                        EditableTextStyled(
                            label = "支出金額 (點擊數字修改)",
                            value = if (expense > 0) formatMarketAmount(expense, transactionMarket) else "",
                            editValue = formatEditableAmountValue(expense, transactionMarket),
                            onValueChange = { newExpense ->
                                viewModel.updateExpense(newExpense.toDoubleOrNull() ?: 0.0)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            keyboardType = KeyboardType.Decimal
                        )
                        androidx.compose.material3.HorizontalDivider()
                    }
                }
            }
            "融資還款" -> {
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("選擇融資批次", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Box {
                            OutlinedButton(onClick = { marginLotMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(marginLots.firstOrNull { it.lotId == marginRepaymentLotId }?.label ?: "請選擇未償融資")
                            }
                            DropdownMenu(expanded = marginLotMenuExpanded, onDismissRequest = { marginLotMenuExpanded = false }) {
                                marginLots.forEach { lot ->
                                    DropdownMenuItem(text = { Text(lot.label) }, onClick = { marginRepaymentLotId = lot.lotId; marginLotMenuExpanded = false })
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(
                            label = "還款本金",
                            value = marginRepayment,
                            onValueChange = { marginRepayment = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(
                            label = "實際扣款利息（可留白）",
                            value = marginActualInterest,
                            onValueChange = { marginActualInterest = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                    }
                }
            }
            "買券還券" -> {
                androidx.compose.material3.Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("選擇融券批次", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Box {
                            OutlinedButton(onClick = { shortLotMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(shortLots.firstOrNull { it.lotId == shortLotId }?.label ?: "請選擇未償融券") }
                            DropdownMenu(expanded = shortLotMenuExpanded, onDismissRequest = { shortLotMenuExpanded = false }) {
                                shortLots.forEach { lot -> DropdownMenuItem(text = { Text(lot.label) }, onClick = { shortLotId = lot.lotId; shortLotMenuExpanded = false }) }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(label = "買券價格", value = price, onValueChange = onTradePriceChanged, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        Spacer(modifier = Modifier.height(8.dp))
                        ShareInputWithStepper(label = "還券股數", value = shares, onValueChange = onTradeSharesChanged, step = shareStep, allowDecimal = false)
                    }
                }
            }
            "融券補償" -> {
                androidx.compose.material3.Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("選擇融券批次", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Box {
                            OutlinedButton(onClick = { shortLotMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(shortLots.firstOrNull { it.lotId == shortLotId }?.label ?: "請選擇未償融券") }
                            DropdownMenu(expanded = shortLotMenuExpanded, onDismissRequest = { shortLotMenuExpanded = false }) {
                                shortLots.forEach { lot -> DropdownMenuItem(text = { Text(lot.label) }, onClick = { shortLotId = lot.lotId; shortLotMenuExpanded = false }) }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(label = "補償金額", value = shortCompensation, onValueChange = { shortCompensation = it }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                }
            }
            "賣出", "融券賣出" -> {
                // 賣出上面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {

                        // ★ 賣出價格 + 當沖 checkbox
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(text = if (transactionType == "融券賣出") "融券賣出價格" else "賣出價格", style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(4.dp))

                            Row(verticalAlignment = Alignment.CenterVertically) {

                                // 賣出價格輸入框
                                OutlinedTextField(
                                    value = price,
                                    onValueChange = onTradePriceChanged,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f)
                                )

                                Spacer(modifier = Modifier.width(8.dp))

                                // ★ 當沖僅適用一般現股賣出
                                if (transactionType == "賣出") {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = isDayTrading,
                                            onCheckedChange = {
                                                isDayTrading = it
                                                hasUserEditedTradeInputs = true
                                            }
                                        )
                                        Text("當沖")
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        ShareInputWithStepper(
                            label = if (transactionType == "融券賣出") "融券賣出股數" else "賣出股數",
                            value = shares,
                            onValueChange = onTradeSharesChanged,
                            step = shareStep,
                            allowDecimal = isUsStock
                        )
                        if (transactionType == "融券賣出") {
                            Spacer(modifier = Modifier.height(8.dp))
                            LabeledOutlinedTextField(label = "借券年費率 (%)", value = shortBorrowAnnualRate, onValueChange = { shortBorrowAnnualRate = it }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        }
                        if (transactionType == "賣出" &&
                            (marginFeatureEnabled || sellRepaysMargin) &&
                            !isUsStock
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = sellRepaysMargin, onCheckedChange = { sellRepaysMargin = it })
                                Text("本次賣出還融資")
                            }
                            if (sellRepaysMargin) {
                                Box {
                                    OutlinedButton(onClick = { marginLotMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                        Text(marginLots.firstOrNull { it.lotId == marginRepaymentLotId }?.label ?: "選擇還款融資批次")
                                    }
                                    DropdownMenu(expanded = marginLotMenuExpanded, onDismissRequest = { marginLotMenuExpanded = false }) {
                                        marginLots.forEach { lot ->
                                            DropdownMenuItem(
                                                text = { Text(lot.label) },
                                                onClick = { marginRepaymentLotId = lot.lotId; marginLotMenuExpanded = false }
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                LabeledOutlinedTextField(
                                    label = "還款本金（可留白，預設賣出淨收入）",
                                    value = marginRepayment,
                                    onValueChange = { marginRepayment = it },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                LabeledOutlinedTextField(
                                    label = "實際扣款利息（可留白）",
                                    value = marginActualInterest,
                                    onValueChange = { marginActualInterest = it },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                // ★ 賣出下面，賣出的手續費 + 稅 + 收入金額 卡牌
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        // 手續費
                        EditableTextStyled(
                            label = "手續費 (點擊數字修改)",
                            value = formatFeeDisplayValue(fee, transactionMarket),
                            onValueChange = { newFee ->
                                viewModel.updateFee(
                                    newFee = newFee.toDoubleOrNull() ?: 0.0,
                                    price = price.toDoubleOrNull() ?: 0.0,
                                    shares = shares.toDoubleOrNull() ?: 0.0,
                                    type = "賣出",
                                    market = transactionMarket
                                )
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )

                        androidx.compose.material3.HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        // 交易稅
                        EditableTextStyled(
                            label = "交易稅 (點擊數字修改)",
                            value = formatTaxDisplayValue(tax, transactionMarket),
                            onValueChange = { newTax ->
                                viewModel.updateTax(
                                    newTax = newTax.toDoubleOrNull() ?: 0.0,
                                    price = price.toDoubleOrNull() ?: 0.0,
                                    shares = shares.toDoubleOrNull() ?: 0.0,
                                    market = transactionMarket
                                )
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )
                        androidx.compose.material3.HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        // 收入金額
                        EditableTextStyled(
                            label = "收入金額 (點擊數字修改)",
                            value = if (income > 0) formatMarketAmount(income, transactionMarket) else "",
                            editValue = formatEditableAmountValue(income, transactionMarket),
                            onValueChange = { newIncome ->
                                viewModel.updateIncome(newIncome.toDoubleOrNull() ?: 0.0)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            keyboardType = KeyboardType.Decimal
                        )
                        androidx.compose.material3.HorizontalDivider()
                    }
                }
            }
            "配息" -> {
                val context = LocalContext.current

                Box(
                    modifier = Modifier.fillMaxWidth()   // 外層滿版才能置中
                ) {
                    Button(
                        onClick = {
                            if (stockCode.isBlank()) {
                                Toast.makeText(context, "沒有股票代號", Toast.LENGTH_SHORT).show()
                                return@Button
                            }

                            val requestedStockCode = stockCode
                            val requestedAccountId = selectedAccountId
                            val requestedDate = date
                            val isCurrentAutoFillRequest = {
                                shouldApplyDividendAutoFill(
                                    requestedStockCode = requestedStockCode,
                                    requestedAccountId = requestedAccountId,
                                    requestedDate = requestedDate,
                                    requestedType = "配息",
                                    currentStockCode = stockCode,
                                    currentAccountId = selectedAccountId,
                                    currentDate = date,
                                    currentType = transactionType
                                )
                            }
                            viewModel.autoFillDividendCashFromYahooUsingHolding(
                                requestedStockCode,
                                requestedAccountId,
                                requestedDate,
                                market = transactionMarket,
                                onResult = autoFillResult@{ perShare, holdingShares, dateStr ->
                                    if (!isCurrentAutoFillRequest()) {
                                        return@autoFillResult
                                    }
                                    shouldAutoCalculateSupplementaryHealthInsurancePremium = true
                                    cashDividend = perShare.toString()
                                    exDividendShares = formatShareInputValue(holdingShares)

                                    dateStr?.let {
                                        val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
                                        date = sdf.parse(it)?.time ?: date
                                    }

                                    Toast.makeText(context, "已帶入最近一次配息（${dateStr ?: "-"}）", Toast.LENGTH_SHORT).show()
                                },
                                onFail = {
                                    if (isCurrentAutoFillRequest()) {
                                        Toast.makeText(context, "找不到最近一次配息資料", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth(0.6f) // 寬度 60%
                            .align(Alignment.Center),     // ★ 置中
                        shape = AddTransactionButtonShape
                    ) {
                        Text("自動帶入最近一次配息")
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                //配息上面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        LabeledOutlinedTextField(
                            label = "每股股息(可省略)",
                            value = cashDividend,
                            onValueChange = {
                                shouldAutoCalculateSupplementaryHealthInsurancePremium = true
                                cashDividend = it
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ShareInputWithStepper(
                            label = "除息股數(可省略)",
                            value = exDividendShares,
                            onValueChange = {
                                shouldAutoCalculateSupplementaryHealthInsurancePremium = true
                                exDividendShares = it
                            },
                            step = shareStep,
                            allowDecimal = isUsStock
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                //配息下面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        EditableTextStyled(
                            label = "配息手續費 (點擊數字修改)",
                            value = formatFeeDisplayValue(dividendFee.toDoubleOrNull() ?: 0.0, transactionMarket),
                            editValue = dividendFee,
                            onValueChange = { dividendFee = it },
                            style = MaterialTheme.typography.bodyLarge,
                            keyboardType = KeyboardType.Decimal
                        )
                        androidx.compose.material3.HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        EditableTextStyled(
                            label = "補充保費 (點擊數字修改)",
                            value = formatFeeDisplayValue(supplementaryHealthInsurancePremium.toDoubleOrNull() ?: 0.0, transactionMarket),
                            editValue = supplementaryHealthInsurancePremium,
                            onValueChange = { supplementaryHealthInsurancePremium = it },
                            style = MaterialTheme.typography.bodyLarge,
                            keyboardType = KeyboardType.Decimal
                        )
                        androidx.compose.material3.HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        EditableTextStyled(
                            label = "股息總額 (點擊數字修改)",
                            value = dividendIncome,
                            editValue = dividendIncome,
                            onValueChange = {
                                dividendIncome = it
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            keyboardType = KeyboardType.Decimal
                        )
                    }
                }

            }
            "配股" -> {
                Button(
                    onClick = {
                        if (stockCode.isBlank()) {
                            Toast.makeText(context, "沒有股票代號", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        val requestedStockCode = stockCode
                        val requestedAccountId = selectedAccountId
                        val requestedDate = date
                        val isCurrentAutoFillRequest = {
                            shouldApplyDividendAutoFill(
                                requestedStockCode = requestedStockCode,
                                requestedAccountId = requestedAccountId,
                                requestedDate = requestedDate,
                                requestedType = "配股",
                                currentStockCode = stockCode,
                                currentAccountId = selectedAccountId,
                                currentDate = date,
                                currentType = transactionType
                            )
                        }
                        viewModel.autoFillDividendStockFromYahooUsingHolding(
                            requestedStockCode,
                            requestedAccountId,
                            requestedDate,
                            market = transactionMarket,
                            onResult = autoFillResult@{ rate, holdingShares, dateStr ->
                                if (!isCurrentAutoFillRequest()) {
                                    return@autoFillResult
                                }
                                stockDividendRate = rate.toString()
                                exRightsShares = formatShareInputValue(holdingShares)

                                dateStr?.let {
                                    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
                                    date = sdf.parse(it)?.time ?: date
                                }

                                Toast.makeText(context, "已帶入最近一次配股（${dateStr ?: "-"}）", Toast.LENGTH_SHORT).show()
                            },
                            onFail = {
                                if (isCurrentAutoFillRequest()) {
                                    Toast.makeText(context, "找不到最近一次配股資料", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(0.6f).align(Alignment.CenterHorizontally),
                    shape = AddTransactionButtonShape
                ) {
                    Text("自動帶入最近一次配股")
                }
                Spacer(modifier = Modifier.height(10.dp))
                //配股上面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        LabeledOutlinedTextField(
                            label = "每股股票股利(可省略)",
                            value = stockDividendRate,
                            onValueChange = { stockDividendRate = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ShareInputWithStepper(
                            label = "除權股數(可省略)",
                            value = exRightsShares,
                            onValueChange = { exRightsShares = it },
                            step = shareStep,
                            allowDecimal = isUsStock
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                //配股下面
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        EditableTextStyled(
                            label = "配發股數 (點擊數字修改)",
                            value = if (shares.isBlank()) "" else formatShareInputValue(shares.toDoubleOrNull() ?: 0.0),
                            editValue = shares,
                            onValueChange = {
                                shares = filterShareInput(it, isUsStock)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            keyboardType = if (isUsStock) KeyboardType.Decimal else KeyboardType.Number
                        )
                    }
                }
            }
            "減資" -> {
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        LabeledOutlinedTextField(
                            label = "減資比例 (%)",
                            value = capitalReductionRatio,
                            onValueChange = { capitalReductionRatio = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ShareInputWithStepper(
                            label = "減資前股數",
                            value = sharesBeforeReduction,
                            onValueChange = { sharesBeforeReduction = it },
                            step = shareStep,
                            allowDecimal = isUsStock
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(
                            label = "減資後股數",
                            value = sharesAfterReduction,
                            onValueChange = { /* Read-only */ },
                            readOnly = true
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(
                            label = "退還股款",
                            value = cashReturned,
                            onValueChange = { cashReturned = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                }
            }
            "分割" -> {
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        LabeledOutlinedTextField(
                            label = "每股拆分",
                            value = stockSplitRatio,
                            onValueChange = { stockSplitRatio = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ShareInputWithStepper(
                            label = "原持股數",
                            value = sharesBeforeSplit,
                            onValueChange = { sharesBeforeSplit = it },
                            step = shareStep,
                            allowDecimal = isUsStock
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LabeledOutlinedTextField(
                            label = "新持股數",
                            value = sharesAfterSplit,
                            onValueChange = { /* Read-only */ },
                            readOnly = true
                        )
                    }
                }
            }
        }
        LabeledOutlinedTextField(
            label = "交易筆記",
            value = note,
            onValueChange = { note = it }
        )
        Spacer(modifier = Modifier.height(32.dp))
        TransactionSubmitButtons(
            onSubmit = submit@{ addNext ->
                if (isSubmitting) return@submit
                isSubmitting = true
                coroutineScope.launch {
                    var submissionSucceeded = false
                    var keepSubmittingDisabled = false
                    try {
                        val validationError = viewModel.addOrUpdateTransaction(
                            stockName = stockName,
                            stockCode = stockCode,
                            date = date,
                            type = transactionType,
                            price = price.toDoubleOrNull() ?: 0.0,
                            shares = shares.toDoubleOrNull() ?: 0.0,
                            cashDividend = cashDividend.toDoubleOrNull() ?: 0.0,
                            exDividendShares = exDividendShares.toDoubleOrNull() ?: 0.0,
                            stockDividend = stockDividendRate.toDoubleOrNull() ?: 0.0,
                            exRightsShares = exRightsShares.toDoubleOrNull() ?: 0.0,
                            dividendFee = dividendFee.toDoubleOrNull() ?: 0.0,
                            note = note,
                            capitalReductionRatio = capitalReductionRatio.toDoubleOrNull() ?: 0.0,
                            sharesBeforeReduction = sharesBeforeReduction.toDoubleOrNull() ?: 0.0,
                            sharesAfterReduction = sharesAfterReduction.toDoubleOrNull() ?: 0.0,
                            cashReturned = cashReturned.toDoubleOrNull() ?: 0.0,
                            stockSplitRatio = stockSplitRatio.toDoubleOrNull() ?: 0.0,
                            sharesBeforeSplit = sharesBeforeSplit.toDoubleOrNull() ?: 0.0,
                            sharesAfterSplit = sharesAfterSplit.toDoubleOrNull() ?: 0.0,
                            dividendIncome = dividendIncome.toDoubleOrNull(),
                            supplementaryHealthInsurancePremium = supplementaryHealthInsurancePremium.toDoubleOrNull() ?: 0.0,
                            marginPrincipal = if (transactionType == "融資買進") marginPrincipal.toDoubleOrNull() ?: 0.0 else 0.0,
                            marginAnnualRate = if (transactionType == "融資買進") marginAnnualRate.toDoubleOrNull() ?: 0.0 else 0.0,
                            marginLotId = if (transactionType == "融資買進") transactionToEdit?.marginLotId.orEmpty() else "",
                            marginRepaymentLotId = if (transactionType == "融資還款" || (transactionType == "賣出" && sellRepaysMargin)) marginRepaymentLotId else "",
                            marginRepayment = if (transactionType == "融資還款") {
                                marginRepayment.toDoubleOrNull() ?: 0.0
                            } else if (transactionType == "賣出" && sellRepaysMargin) {
                                resolveSellMarginRepayment(marginRepayment, income) ?: 0.0
                            } else 0.0,
                            marginSelfFunded = if (transactionType == "融資買進") marginSelfFunded.toDoubleOrNull() ?: 0.0 else 0.0,
                            marginSelfFundedOverridden = transactionType == "融資買進" && marginSelfFundedOverridden,
                            marginActualInterest = if (transactionType == "融資還款" || (transactionType == "賣出" && sellRepaysMargin)) marginActualInterest.toDoubleOrNull() ?: 0.0 else 0.0,
                            shortBorrowPrincipal = if (transactionType == "融券賣出") (price.toDoubleOrNull() ?: 0.0) * (shares.toDoubleOrNull() ?: 0.0) else 0.0,
                            shortBorrowAnnualRate = if (transactionType == "融券賣出") shortBorrowAnnualRate.toDoubleOrNull() ?: 0.0 else 0.0,
                            shortLotId = if (transactionType == "融券賣出") transactionToEdit?.shortLotId.orEmpty() else "",
                            shortCoverLotId = if (transactionType == "買券還券") shortLotId else "",
                            shortCoverShares = if (transactionType == "買券還券") shares.toDoubleOrNull() ?: 0.0 else 0.0,
                            shortCompensationLotId = if (transactionType == "融券補償") shortLotId else "",
                            shortCompensation = if (transactionType == "融券補償") shortCompensation.toDoubleOrNull() ?: 0.0 else 0.0
                        )
                        if (validationError == TRANSACTION_SUBMISSION_IN_PROGRESS) {
                            keepSubmittingDisabled = true
                            return@launch
                        }
                        if (validationError != null) {
                            Toast.makeText(context, validationError, Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        submissionSucceeded = true
                        val message = if (transactionId == null) "新增成功" else "更新成功"
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        if (addNext && transactionId == null) {
                            navController.navigate(
                                Screen.AddTransaction.createRoute(
                                    stockCode = stockCode,
                                    market = transactionMarket,
                                    date = date
                                )
                            ) {
                                popUpTo(Screen.AddTransaction.route) {
                                    inclusive = true
                                }
                            }
                        } else {
                            popBackStackOrNavigateToTransactions(navController)
                        }
                    } finally {
                        if (!submissionSucceeded && !keepSubmittingDisabled) {
                            isSubmitting = false
                        }
                    }
                }
            },
            isFormValid = isFormValid,
            isNewTransaction = transactionId == null,
            isSubmitting = isSubmitting
        )
    }
}

@Composable
private fun EditTransactionLoadingContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator()
        Spacer(modifier = Modifier.height(16.dp))
        Text("載入交易資料中…")
    }
}

@Composable
private fun EditTransactionMissingContent(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("找不到這筆交易", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Text("這筆交易可能已被刪除，或已由還原作業取代。")
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onBack, shape = AddTransactionButtonShape) {
            Text("返回")
        }
    }
}

private fun popBackStackOrNavigateToTransactions(navController: NavController) {
    if (!navController.popBackStack()) {
        navController.navigate(Screen.Transactions.route) {
            launchSingleTop = true
        }
    }
}

@Composable
private fun TransactionSubmitButtons(
    onSubmit: (addNext: Boolean) -> Unit,
    isFormValid: Boolean,
    isNewTransaction: Boolean,
    isSubmitting: Boolean
) {
    Column {
        if (isNewTransaction) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { onSubmit(true) },
                    enabled = isFormValid && !isSubmitting,
                    modifier = Modifier.weight(1f),
                    shape = AddTransactionButtonShape
                ) {
                    Text("新增下一筆")
                }
                Button(
                    onClick = { onSubmit(false) },
                    enabled = isFormValid && !isSubmitting,
                    modifier = Modifier.weight(1f),
                    shape = AddTransactionButtonShape
                ) {
                    Text(if (isSubmitting) "處理中..." else "新增交易")
                }
            }
        } else {
            Button(
                onClick = { onSubmit(false) },
                enabled = isFormValid && !isSubmitting,
                modifier = Modifier.fillMaxWidth(),
                shape = AddTransactionButtonShape
            ) {
                Text(if (isSubmitting) "處理中..." else "更新交易")
            }
        }
    }
}

private fun formatStockCodeLabel(stock: Stock?): String {
    return if (stock == null) {
        ""
    } else {
        "${displayMarketLabel(stock.market)} ${stock.code}"
    }
}

private fun formatStockDisplayLabel(stock: Stock?, stockCode: String, stockName: String): String {
    val marketCode = displayMarketLabel(stock?.market)
    return listOf(marketCode, stockCode, stockName)
        .filter { it.isNotBlank() }
        .joinToString(" ")
}

private fun displayMarketLabel(market: String?): String {
    return when (market?.trim()) {
        StockMarket.TW -> StockMarket.TW
        StockMarket.US -> StockMarket.US
        else -> market.orEmpty()
    }
}

private fun formatFeeDisplayValue(fee: Double, market: String?): String {
    if (fee <= 0.0) return ""
    return if (StockMarket.isUs(market.orEmpty())) {
        String.format(Locale.US, "%.2f", fee)
    } else {
        fee.toInt().toString()
    }
}

private fun formatTaxDisplayValue(tax: Double, market: String?): String {
    if (tax <= 0.0) return ""
    return if (StockMarket.isUs(market.orEmpty())) {
        String.format(Locale.US, "%.2f", tax)
    } else {
        tax.toInt().toString()
    }
}

private fun formatEditableAmountValue(amount: Double, market: String?): String {
    if (amount <= 0.0) return ""
    return if (StockMarket.isUs(market.orEmpty())) {
        String.format(Locale.US, "%.2f", amount)
    } else {
        amount.toInt().toString()
    }
}

private fun formatDividendAmountInput(amount: Double, market: String?): String {
    return if (StockMarket.isUs(market.orEmpty())) {
        String.format(Locale.US, "%.2f", amount)
    } else {
        amount.roundToInt().toString()
    }
}

@Composable
private fun TransactionTypeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = AddTransactionButtonShape
    )
}

@Composable
fun LabeledOutlinedTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(text = label, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            readOnly = readOnly,
            keyboardOptions = keyboardOptions
        )
    }
}

@Composable
fun LabeledOutlinedTextFieldStyled(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    textStyle: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(text = label, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            readOnly = readOnly,
            keyboardOptions = keyboardOptions,
            textStyle = textStyle     // ★ 控制字體
        )
    }
}

@Composable
fun ShareInputWithStepper(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    step: Double = 1000.0,
    modifier: Modifier = Modifier,
    allowDecimal: Boolean = false
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(text = label, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = { input ->
                    onValueChange(filterShareInput(input, allowDecimal))
                },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number
                )
            )
            Spacer(modifier = Modifier.width(4.dp))
            Button(
                onClick = {
                    val current = value.toDoubleOrNull() ?: 0.0
                    onValueChange(formatShareInputValue(current + step))
                },
                shape = AddTransactionButtonShape
            ) {
                Text("+")
            }
            Spacer(modifier = Modifier.width(2.dp))
            Button(
                onClick = {
                    val current = value.toDoubleOrNull() ?: 0.0
                    val next = (current - step).coerceAtLeast(0.0)
                    onValueChange(formatShareInputValue(next))
                },
                shape = AddTransactionButtonShape
            ) {
                Text("-")
            }
        }
    }
}

private fun filterShareInput(input: String, allowDecimal: Boolean): String {
    if (!allowDecimal) return input.filter { it.isDigit() }

    var decimalPointSeen = false
    return buildString {
        input.forEach { char ->
            when {
                char.isDigit() -> append(char)
                char == '.' && !decimalPointSeen -> {
                    append(char)
                    decimalPointSeen = true
                }
            }
        }
    }
}
@Composable
fun EditableTextStyled(
    label: String,
    value: String,
    editValue: String = value,
    onValueChange: (String) -> Unit,
    style: androidx.compose.ui.text.TextStyle,
    keyboardType: KeyboardType = KeyboardType.Number
) {
    var editing by remember { mutableStateOf(false) }
    var tempText by remember { mutableStateOf(value) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))

        if (!editing) {
            Text(
                text = if (value.isBlank()) "-" else value,
                style = style,
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .clickable {
                        tempText = editValue
                        editing = true
                    }
            )
        } else {
            OutlinedTextField(
                value = tempText,
                onValueChange = { tempText = it },
                textStyle = style,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    Text(
                        "完成",
                        modifier = Modifier.clickable {
                            onValueChange(tempText)
                            editing = false
                        }
                    )
                }
            )
        }
    }
}
