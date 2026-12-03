package com.rsps1008.stockify.ui.viewmodel

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.rsps1008.stockify.data.AppDatabase
import com.rsps1008.stockify.data.OfflineStockRepository
import com.rsps1008.stockify.data.RealtimeStockDataService
import com.rsps1008.stockify.data.SettingsDataStore
import com.rsps1008.stockify.data.StockDao
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.TaiwanWeightedIndexService
import com.rsps1008.stockify.data.UsdTwdExchangeRateService
import com.rsps1008.stockify.data.dividend.YahooDividendRepository
import com.rsps1008.stockify.data.TwseStockHistoryService
import com.rsps1008.stockify.data.TransactionListRepository

class ViewModelFactory(
    private val stockDao: StockDao,
    private val application: Application? = null,
    private val appDatabase: AppDatabase? = null,
    private val realtimeStockDataService: RealtimeStockDataService? = null,
    private val settingsDataStore: SettingsDataStore? = null,
    private val stockCode: String? = null,
    private val market: String? = null,
    private val transactionId: Int? = null,
    private val dividendRepository: YahooDividendRepository? = null,
    private val exchangeRateService: UsdTwdExchangeRateService? = null,
    private val taiwanWeightedIndexService: TaiwanWeightedIndexService? = null,
    private val twseStockHistoryService: TwseStockHistoryService? = null,
    private val transactionListRepository: TransactionListRepository? = null
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(HoldingsViewModel::class.java) -> {
                requireNotNull(realtimeStockDataService) { "realtimeStockDataService is required for HoldingsViewModel" }
                requireNotNull(settingsDataStore) { "settingsDataStore is required for HoldingsViewModel" }
                requireNotNull(exchangeRateService) { "exchangeRateService is required for HoldingsViewModel" }
                requireNotNull(taiwanWeightedIndexService) { "taiwanWeightedIndexService is required for HoldingsViewModel" }
                requireNotNull(twseStockHistoryService) { "twseStockHistoryService is required for HoldingsViewModel" }
                requireNotNull(appDatabase) { "appDatabase is required for HoldingsViewModel" }
                @Suppress("UNCHECKED_CAST")
                HoldingsViewModel(
                    settingsDataStore = settingsDataStore,
                    realtimeStockDataService = realtimeStockDataService,
                    taiwanWeightedIndexService = taiwanWeightedIndexService,
                    stockDao = stockDao,
                    twseStockHistoryService = twseStockHistoryService,
                    exchangeRateService = exchangeRateService,
                    appDatabase = appDatabase,
                    stockRepository = OfflineStockRepository(
                        stockDao = stockDao,
                        realtimeStockDataService = realtimeStockDataService,
                        settingsDataStore = settingsDataStore,
                        exchangeRateService = exchangeRateService
                    )
                ) as T
            }
            modelClass.isAssignableFrom(AssetOverviewViewModel::class.java) -> {
                requireNotNull(settingsDataStore) { "settingsDataStore is required for AssetOverviewViewModel" }
                requireNotNull(realtimeStockDataService) { "realtimeStockDataService is required for AssetOverviewViewModel" }
                requireNotNull(exchangeRateService) { "exchangeRateService is required for AssetOverviewViewModel" }
                @Suppress("UNCHECKED_CAST")
                AssetOverviewViewModel(
                    settingsDataStore = settingsDataStore,
                    stockRepository = OfflineStockRepository(
                        stockDao = stockDao,
                        realtimeStockDataService = realtimeStockDataService,
                        settingsDataStore = settingsDataStore,
                        exchangeRateService = exchangeRateService
                    )
                ) as T
            }
            modelClass.isAssignableFrom(AddTransactionViewModel::class.java) -> {
                requireNotNull(settingsDataStore) { "settingsDataStore is required for AddTransactionViewModel" }
                requireNotNull(realtimeStockDataService) { "realtimeStockDataService is required for AddTransactionViewModel" }
                requireNotNull(dividendRepository) { "dividendRepository is required for AddTransactionViewModel" }
                requireNotNull(appDatabase) { "appDatabase is required for AddTransactionViewModel" }
                @Suppress("UNCHECKED_CAST")
                AddTransactionViewModel(
                    stockDao = stockDao,
                    settingsDataStore = settingsDataStore,
                    transactionId = transactionId,
                    realtimeStockDataService = realtimeStockDataService,
                    dividendRepository = dividendRepository,
                    appDatabase = appDatabase
                ) as T
            }
            modelClass.isAssignableFrom(TransactionsViewModel::class.java) -> {
                requireNotNull(settingsDataStore) { "settingsDataStore is required for TransactionsViewModel" }
                requireNotNull(transactionListRepository) { "transactionListRepository is required for TransactionsViewModel" }
                @Suppress("UNCHECKED_CAST")
                TransactionsViewModel(stockDao, transactionListRepository, settingsDataStore) as T
            }
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> {
                requireNotNull(settingsDataStore) { "settingsDataStore is required for SettingsViewModel" }
                requireNotNull(application) { "application is required for SettingsViewModel" }
                requireNotNull(realtimeStockDataService) { "realtimeStockDataService is required for SettingsViewModel" }
                @Suppress("UNCHECKED_CAST")
                SettingsViewModel(stockDao, settingsDataStore, application, realtimeStockDataService, twseStockHistoryService) as T
            }
            modelClass.isAssignableFrom(StockDetailViewModel::class.java) -> {
                requireNotNull(stockCode) { "stockCode is required for StockDetailViewModel" }
                requireNotNull(realtimeStockDataService) { "realtimeStockDataService is required for StockDetailViewModel" }
                requireNotNull(settingsDataStore) { "settingsDataStore is required for StockDetailViewModel" }
                requireNotNull(exchangeRateService) { "exchangeRateService is required for StockDetailViewModel" }
                requireNotNull(twseStockHistoryService) { "twseStockHistoryService is required for StockDetailViewModel" }

                @Suppress("UNCHECKED_CAST")
                StockDetailViewModel(
                    stockCode = stockCode,
                    market = market ?: StockMarket.inferFromCode(stockCode),
                    stockDao = stockDao,
                    stockRepository = OfflineStockRepository(
                        stockDao = stockDao,
                        realtimeStockDataService = realtimeStockDataService,
                        settingsDataStore = settingsDataStore,
                        exchangeRateService = exchangeRateService
                    ),
                    realtimeStockDataService = realtimeStockDataService,
                    twseStockHistoryService = twseStockHistoryService,
                    settingsDataStore = settingsDataStore
                ) as T
            }
            modelClass.isAssignableFrom(DividendInfoViewModel::class.java) -> {
                requireNotNull(dividendRepository) { "dividendRepository is required for DividendInfoViewModel" }
                requireNotNull(realtimeStockDataService) { "realtimeStockDataService is required for DividendInfoViewModel" }
                requireNotNull(settingsDataStore) { "settingsDataStore is required for DividendInfoViewModel" }
                requireNotNull(exchangeRateService) { "exchangeRateService is required for DividendInfoViewModel" }
                requireNotNull(transactionListRepository) { "transactionListRepository is required for DividendInfoViewModel" }

                @Suppress("UNCHECKED_CAST")
                DividendInfoViewModel(
                    stockRepository = OfflineStockRepository(
                        stockDao = stockDao,
                        realtimeStockDataService = realtimeStockDataService,
                        settingsDataStore = settingsDataStore,
                        exchangeRateService = exchangeRateService
                    ),
                    transactionListRepository = transactionListRepository,
                    dividendRepository = dividendRepository,
                    settingsDataStore = settingsDataStore
                ) as T
            }
            modelClass.isAssignableFrom(TransactionDetailViewModel::class.java) -> {
                requireNotNull(transactionId) { "transactionId is required for TransactionDetailViewModel" }
                requireNotNull(appDatabase) { "appDatabase is required for TransactionDetailViewModel" }
                @Suppress("UNCHECKED_CAST")
                TransactionDetailViewModel(transactionId, stockDao, appDatabase) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
