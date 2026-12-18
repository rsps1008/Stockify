package com.rsps1008.stockify

import com.rsps1008.stockify.data.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class TwseStockHistoryServiceTest {

    @Test
    fun targetHistoryMonthsUsesTheMarketMonthBoundary() {
        assertEquals(
            listOf("202607", "202608"),
            targetHistoryMonths(1, YearMonth.of(2026, 8))
        )
        assertEquals(
            listOf("202608", "202609"),
            targetHistoryMonths(1, YearMonth.of(2026, 9))
        )
    }

    private val mockDao = object : StockDao {
        override suspend fun insertStocks(stocks: List<Stock>) {}
        override suspend fun replaceStocks(stocks: List<Stock>) {}
        override suspend fun updateStocks(stocks: List<Stock>) {}
        override suspend fun insertStock(stock: Stock) {
            println("DAO insertStock: $stock")
        }
        override suspend fun updateStock(stock: Stock) {}
        override suspend fun insertTransaction(transaction: StockTransaction) {}
        override suspend fun insertTransactions(transactions: List<StockTransaction>) {}
        override suspend fun updateTransaction(transaction: StockTransaction): Int = 1
        override suspend fun updateTransactions(transactions: List<StockTransaction>): Int = transactions.size
        override suspend fun getTransactionsForTransfer(sourceId: Int, targetId: Int) = emptyList<StockTransaction>()
        override suspend fun getStockTransactionsForTransfer(
            sourceId: Int, targetId: Int, code: String
        ) = emptyList<StockTransaction>()
        override fun observeStockTransferCandidates(code: String): Flow<List<StockTransaction>> = flowOf(emptyList())
        override suspend fun deleteTransaction(transaction: StockTransaction) {}
        override suspend fun deleteAllTransactions() {}
        override suspend fun deleteAllStocks() {}
        override suspend fun deleteAccount(account: Account) {}
        override suspend fun deleteAllAccounts() {}
        override suspend fun getAccountCount(): Int = 0
        override suspend fun insertAccount(account: Account) {}
        override suspend fun updateAccount(account: Account) {}
        override fun getAllAccountsFlow(): Flow<List<Account>> = flowOf(emptyList())
        override suspend fun getAccountById(accountId: Int): Account? = null
        override suspend fun getAccountsByIds(accountIds: List<Int>): List<Account> = emptyList()
        override suspend fun insertAccounts(accounts: List<Account>) {}
        override suspend fun replaceAccounts(accounts: List<Account>) {}
        override suspend fun updateAccountSortOrder(accountId: Int, position: Int) {}
        override suspend fun getTransactionAccountIds(): List<Int> = emptyList()
        override suspend fun getStocksByMarketAndCodes(market: String, codes: List<String>): List<Stock> = emptyList()
        override suspend fun getStocksByCodesForImportRepair(codes: List<String>): List<Stock> = emptyList()
        override fun searchStocks(query: String, likeQuery: String, limit: Int): Flow<List<Stock>> = flowOf(emptyList())
        override fun getHeldStocks(): Flow<List<Stock>> = flowOf(emptyList())
        override fun getTransactionsForStock(stockCode: String, market: String): Flow<List<StockTransaction>> = flowOf(emptyList())
        override fun getTransactionsForStockAndAccount(stockCode: String, market: String, accountId: Int): Flow<List<StockTransaction>> = flowOf(emptyList())
        override fun getAllTransactions(): Flow<List<StockTransaction>> = flowOf(emptyList())
        override suspend fun getTransactionsForStockCodesAndMarket(market: String, stockCodes: List<String>): List<StockTransaction> = emptyList()
        override suspend fun getMaxTransactionId(): Int = 0
        override fun getTransactionsForAccount(accountId: Int): Flow<List<StockTransaction>> = flowOf(emptyList())
        override fun getTransactionsForAccounts(accountIds: List<Int>): Flow<List<StockTransaction>> = flowOf(emptyList())
        override fun getTransactionsWithStock(): Flow<List<TransactionWithStock>> = flowOf(emptyList())
        override fun getTransactionById(transactionId: Int): Flow<StockTransaction?> = flowOf(null)
        override fun getMarginRepaymentsForLot(lotId: String, stockCode: String, market: String, accountId: Int): Flow<List<StockTransaction>> = flowOf(emptyList())
        override fun getShortDependentsForLot(lotId: String, stockCode: String, market: String, accountId: Int): Flow<List<StockTransaction>> = flowOf(emptyList())
        override fun getStockById(stockId: Int): Flow<Stock?> = flowOf(null)
        override suspend fun getStockByCode(code: String, market: String): Stock? {
            println("DAO getStockByCode: $code/$market")
            return Stock(name = "MAIN INTERNATIONAL ETF", code = "INTL", market = "US", stockType = "ETF")
        }
        override fun getStockByCodeFlow(code: String, market: String): Flow<Stock?> = flowOf(null)
        override suspend fun getStocksCount(): Int = 0
        override suspend fun getStockCountByMarket(market: String): Int = 0
        override suspend fun getStockCountByMarketAndExchange(market: String, exchange: String): Int = 0
        override suspend fun getStocksByMarket(market: String): List<Stock> = emptyList()
        override suspend fun deleteStocksByMarket(market: String) {}
        override suspend fun deleteUnreferencedStocksByMarket(market: String) {}
        override suspend fun updateTaiwanStockExchange(code: String, exchange: String) {}
        override suspend fun deleteTransactionsByStockCode(stockCode: String, market: String) {}
        override suspend fun deleteTransactionsByStockCodeAndAccountId(stockCode: String, market: String, accountId: Int) {}
        override suspend fun updateTransactionMarket(stockCode: String, fromMarket: String, toMarket: String) {}
        override suspend fun updateTransactionStockIdentity(fromCode: String, fromMarket: String, toCode: String, toMarket: String) {}
        override suspend fun getHistoryPricesForImportRepair(stockCode: String, market: String): List<StockHistoryPrice> = emptyList()
        override suspend fun deleteHistoryPricesForImportRepair(stockCode: String, market: String) {}
        override suspend fun deleteStockByCodeAndMarket(stockCode: String, market: String) {}
        override suspend fun deleteTransactionsByAccountId(accountId: Int) {}
        override suspend fun getHoldingShares(stockCode: String, market: String): Double = 0.0
        override suspend fun insertHistoryPrices(prices: List<StockHistoryPrice>) {
            println("DAO insertHistoryPrices: ${prices.size} points")
        }
        override suspend fun deleteAllHistoryPrices() {}
        override suspend fun getHistoryPricesForMonth(stockCode: String, market: String, monthPrefix: String): List<StockHistoryPrice> {
            return emptyList()
        }
    }

    @Test
    fun testFetchUsHistory() = runBlocking {
        var requestedUrl = ""
        var requestedAssetClass: String? = null
        val client = HttpClient(object : HttpClientEngineBase("us-history-test") {
            override val config = HttpClientEngineConfig()

            @OptIn(io.ktor.utils.io.InternalAPI::class)
            override suspend fun execute(data: HttpRequestData): HttpResponseData {
                requestedUrl = "https://${data.url.host}${data.url.encodedPath}"
                requestedAssetClass = data.url.parameters["assetclass"]
                val body = """
                    {
                      "data": {
                        "tradesTable": {
                          "rows": [
                            {"date": "11/10/2026", "close": "$125.50"},
                            {"date": "11/09/2026", "close": "$124.00"}
                          ]
                        }
                      }
                    }
                """.trimIndent()
                return HttpResponseData(
                    statusCode = HttpStatusCode.OK,
                    requestTime = GMTDate(),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    version = HttpProtocolVersion.HTTP_1_1,
                    body = ByteReadChannel(body),
                    callContext = callContext()
                )
            }
        })
        val fixedClock = Clock.fixed(Instant.parse("2026-11-10T22:00:00Z"), ZoneOffset.UTC)
        client.use {
            val service = TwseStockHistoryService(it, mockDao, fixedClock)
            val points = service.fetchHistory("INTL", 1) { _, _ -> }
            assertEquals("https://api.nasdaq.com/api/quote/INTL/historical", requestedUrl)
            assertEquals("etf", requestedAssetClass)
            assertEquals(
                listOf(
                    StockHistoryPoint("2026-11-09", 124.0),
                    StockHistoryPoint("2026-11-10", 125.5)
                ),
                points
            )
        }
    }

    @Test
    fun fetchUsHistoryFallsBackToYahooWhenNasdaqFailsAndSkipsNullCloses() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val requestedPaths = mutableListOf<String>()
        val client = HttpClient(object : HttpClientEngineBase("us-history-yahoo-fallback-test") {
            override val config = HttpClientEngineConfig()

            @OptIn(io.ktor.utils.io.InternalAPI::class)
            override suspend fun execute(data: HttpRequestData): HttpResponseData {
                requestedHosts += data.url.host
                requestedPaths += data.url.encodedPath
                val body = if (data.url.host == "api.nasdaq.com") {
                    ""
                } else {
                    // 2026-12-15 14:30Z (09:30 EST), 2026-12-16 14:30Z, 2026-12-17 14:30Z, 2026-12-18 14:30Z (future/intraday)
                    """
                    {
                      "chart": {
                        "result": [
                          {
                            "meta": {"exchangeTimezoneName": "America/New_York"},
                            "timestamp": [1797345000, 1797431400, 1797517800, 1797604200],
                            "indicators": {
                              "quote": [
                                {
                                  "close": [119.22, null, 134.10, 999.99]
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                }
                return HttpResponseData(
                    statusCode = if (data.url.host == "api.nasdaq.com") HttpStatusCode.GatewayTimeout else HttpStatusCode.OK,
                    requestTime = GMTDate(),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    version = HttpProtocolVersion.HTTP_1_1,
                    body = ByteReadChannel(body),
                    callContext = callContext()
                )
            }
        })
        // 2026-12-17 16:00Z = 11:00 EST (before US market close -> latest expected date is 2026-12-16, or 12-17 excluded)
        // Use 2026-12-17 22:00Z = 17:00 EST (after US market close -> latest expected date is 2026-12-17, 12-18 excluded)
        val fixedClock = Clock.fixed(Instant.parse("2026-12-17T22:00:00Z"), ZoneOffset.UTC)
        client.use {
            val service = TwseStockHistoryService(it, mockDao, fixedClock)
            val points = service.fetchHistory("BRK.B", 1, "US") { _, _ -> }
            assertTrue(requestedHosts.contains("api.nasdaq.com"))
            assertTrue(requestedHosts.contains("query1.finance.yahoo.com"))
            assertTrue(requestedPaths.any { path -> path.endsWith("/BRK-B") })
            assertEquals(
                listOf(
                    StockHistoryPoint("2026-12-15", 119.22),
                    StockHistoryPoint("2026-12-17", 134.10)
                ),
                points
            )
        }
    }

    @Test
    fun fetchUsHistoryFallsBackToYahooWhenNasdaqReturnsStaleData() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val client = HttpClient(object : HttpClientEngineBase("us-history-stale-fallback-test") {
            override val config = HttpClientEngineConfig()

            @OptIn(io.ktor.utils.io.InternalAPI::class)
            override suspend fun execute(data: HttpRequestData): HttpResponseData {
                requestedHosts += data.url.host
                val body = if (data.url.host == "api.nasdaq.com") {
                    """
                    {
                      "data": {
                        "tradesTable": {
                          "rows": [
                            {"date": "12/03/2026", "close": "$150.57"}
                          ]
                        }
                      }
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "chart": {
                        "result": [
                          {
                            "meta": {"exchangeTimezoneName": "America/New_York"},
                            "timestamp": [1796308200, 1797431400],
                            "indicators": {
                              "quote": [
                                {
                                  "close": [150.57, 123.28]
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                }
                return HttpResponseData(
                    statusCode = HttpStatusCode.OK,
                    requestTime = GMTDate(),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    version = HttpProtocolVersion.HTTP_1_1,
                    body = ByteReadChannel(body),
                    callContext = callContext()
                )
            }
        })
        val fixedClock = Clock.fixed(Instant.parse("2026-12-17T16:00:00Z"), ZoneOffset.UTC)
        client.use {
            val service = TwseStockHistoryService(it, mockDao, fixedClock)
            val points = service.fetchHistory("NVDA", 1, "US") { _, _ -> }
            assertEquals(listOf("api.nasdaq.com", "query1.finance.yahoo.com"), requestedHosts)
            assertEquals(
                listOf(
                    StockHistoryPoint("2026-12-03", 150.57),
                    StockHistoryPoint("2026-12-16", 123.28)
                ),
                points
            )
        }
    }

    @Test
    fun fetchUsHistoryUsesPreferredYahooSourceDirectlyAndRepairsTruncatedPriorMonth() = runBlocking {
        val storedPrices = mutableMapOf(
            "2026-11-17" to StockHistoryPrice("NVDA", "2026-11-17", 155.46, "US"),
            "2026-12-03" to StockHistoryPrice("NVDA", "2026-12-03", 150.57, "US")
        )
        val repairDao = object : StockDao by mockDao {
            override suspend fun getStockByCode(code: String, market: String): Stock? =
                Stock(name = "NVIDIA", code = "NVDA", market = "US", stockType = "STOCK")

            override suspend fun getHistoryPricesForMonth(
                stockCode: String,
                market: String,
                monthPrefix: String
            ): List<StockHistoryPrice> = storedPrices.values
                .filter { it.date.startsWith(monthPrefix) }
                .sortedBy { it.date }

            override suspend fun insertHistoryPrices(prices: List<StockHistoryPrice>) {
                prices.forEach { storedPrices[it.date] = it }
            }
        }
        val requestedHosts = mutableListOf<String>()
        var requestedPeriod1: Long? = null
        val client = HttpClient(object : HttpClientEngineBase("us-history-yahoo-primary-test") {
            override val config = HttpClientEngineConfig()

            @OptIn(io.ktor.utils.io.InternalAPI::class)
            override suspend fun execute(data: HttpRequestData): HttpResponseData {
                requestedHosts += data.url.host
                requestedPeriod1 = data.url.parameters["period1"]?.toLongOrNull()
                val body = """
                    {
                      "chart": {
                        "result": [
                          {
                            "meta": {"exchangeTimezoneName": "America/New_York"},
                            "timestamp": [1794580200, 1796308200, 1797431400],
                            "indicators": {
                              "quote": [
                                {
                                  "close": [162.85, 150.57, 123.28]
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                """.trimIndent()
                return HttpResponseData(
                    statusCode = HttpStatusCode.OK,
                    requestTime = GMTDate(),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    version = HttpProtocolVersion.HTTP_1_1,
                    body = ByteReadChannel(body),
                    callContext = callContext()
                )
            }
        })
        val fixedClock = Clock.fixed(Instant.parse("2026-12-17T16:00:00Z"), ZoneOffset.UTC)
        client.use {
            val service = TwseStockHistoryService(
                client = it,
                stockDao = repairDao,
                clock = fixedClock,
                preferredUsSourceProvider = { "Yahoo" }
            )
            val points = service.fetchHistory("NVDA", 1, "US") { _, _ -> }
            assertEquals(listOf("query1.finance.yahoo.com"), requestedHosts)
            val nov1StartEpoch = java.time.LocalDate.of(2026, 11, 1)
                .atStartOfDay(java.time.ZoneId.of("America/New_York"))
                .toEpochSecond()
            assertEquals(nov1StartEpoch, requestedPeriod1)
            assertEquals(
                listOf(
                    StockHistoryPoint("2026-11-13", 162.85),
                    StockHistoryPoint("2026-11-17", 155.46),
                    StockHistoryPoint("2026-12-03", 150.57),
                    StockHistoryPoint("2026-12-16", 123.28)
                ),
                points
            )
        }
    }

    @Test
    fun fetchUsHistoryFallsBackToYahooWhenNasdaqLagsByOneDayAfterMarketClose() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val client = HttpClient(object : HttpClientEngineBase("us-history-one-day-lag-test") {
            override val config = HttpClientEngineConfig()

            @OptIn(io.ktor.utils.io.InternalAPI::class)
            override suspend fun execute(data: HttpRequestData): HttpResponseData {
                requestedHosts += data.url.host
                val body = if (data.url.host == "api.nasdaq.com") {
                    """
                    {
                      "data": {
                        "tradesTable": {
                          "rows": [
                            {"date": "12/16/2026", "close": "$454.45"}
                          ]
                        }
                      }
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "chart": {
                        "result": [
                          {
                            "meta": {"exchangeTimezoneName": "America/New_York"},
                            "timestamp": [1797431400, 1797517800],
                            "indicators": {
                              "quote": [
                                {
                                  "close": [454.45, 507.18]
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                }
                return HttpResponseData(
                    statusCode = HttpStatusCode.OK,
                    requestTime = GMTDate(),
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    version = HttpProtocolVersion.HTTP_1_1,
                    body = ByteReadChannel(body),
                    callContext = callContext()
                )
            }
        })
        // 2026-12-18 08:10 Taipei = 2026-12-18 00:10Z = 2026-12-17 19:10 EST (after US close)
        val fixedClock = Clock.fixed(Instant.parse("2026-12-18T00:10:00Z"), ZoneOffset.UTC)
        client.use {
            val service = TwseStockHistoryService(it, mockDao, fixedClock)
            val points = service.fetchHistory("AMD", 1, "US") { _, _ -> }
            assertEquals(listOf("api.nasdaq.com", "query1.finance.yahoo.com"), requestedHosts)
            assertEquals(
                listOf(
                    StockHistoryPoint("2026-12-16", 454.45),
                    StockHistoryPoint("2026-12-17", 507.18)
                ),
                points
            )
        }
    }
}
