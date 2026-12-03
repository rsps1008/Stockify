package com.rsps1008.stockify.ui.navigation

import android.util.Log
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.rsps1008.stockify.ui.screens.AddTransactionScreen
import com.rsps1008.stockify.ui.screens.AssetOverviewScreen
import com.rsps1008.stockify.ui.screens.DataManagementScreen
import com.rsps1008.stockify.ui.screens.DividendInfoScreen
import com.rsps1008.stockify.ui.screens.HoldingsScreen
import com.rsps1008.stockify.ui.screens.YahooWebViewScreen
import com.rsps1008.stockify.ui.screens.SettingsScreen
import com.rsps1008.stockify.ui.screens.StockDetailScreen
import com.rsps1008.stockify.ui.screens.StockRecordTransferScreen
import com.rsps1008.stockify.data.StockKey
import com.rsps1008.stockify.ui.screens.TransactionDetailScreen
import com.rsps1008.stockify.ui.screens.TransactionsScreen

private const val TAG = "NavGraph"

@Composable
fun NavGraph(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Screen.Holdings.route,
        modifier = modifier
    ) {
        composable(Screen.Holdings.route) {
            LogScreenEntry("HoldingsScreen")
            HoldingsScreen(navController = navController)
        }
        composable(
            route = Screen.AssetOverview.route,
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { fadeOut() }
        ) {
            LogScreenEntry("AssetOverviewScreen")
            AssetOverviewScreen(navController = navController)
        }
        composable(Screen.Transactions.route) {
            LogScreenEntry("TransactionsScreen")
            TransactionsScreen(navController = navController)
        }

        composable(Screen.Settings.route) {
            LogScreenEntry("SettingsScreen")
            SettingsScreen()
        }
        composable(Screen.DataManagement.route) {
            LogScreenEntry("DataManagementScreen")
            DataManagementScreen()
        }
        composable(
            route = Screen.DividendInfo.route,
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { fadeOut() }
        ) {
            LogScreenEntry("DividendInfoScreen")
            DividendInfoScreen(navController = navController)
        }
        composable(
            route = Screen.YahooQuote.route,
            arguments = listOf(
                navArgument("stockCode") { type = NavType.StringType },
                navArgument("market") { type = NavType.StringType }
            ),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { fadeOut() }
        ) { backStackEntry ->
            val stockCode = backStackEntry.arguments?.getString("stockCode") ?: ""
            val market = backStackEntry.arguments?.getString("market") ?: ""
            LogScreenEntry("YahooQuoteScreen", "stockCode=$stockCode, market=$market")
            YahooWebViewScreen(
                stockCode = stockCode,
                market = market,
                navController = navController
            )
        }
        composable(
            route = Screen.StockDetail.route,
            arguments = listOf(
                navArgument("stockCode") { type = NavType.StringType },
                navArgument("market") {
                    type = NavType.StringType
                    nullable = true
                }
            )
        ) { backStackEntry ->
            val stockCode = backStackEntry.arguments?.getString("stockCode") ?: ""
            val market = backStackEntry.arguments?.getString("market")
            LogScreenEntry("StockDetailScreen", "stockCode=$stockCode, market=${market ?: "inferred"}")
            StockDetailScreen(stockCode = stockCode, market = market, navController = navController)
        }
        composable(
            route = Screen.StockRecordTransfer.route,
            arguments = listOf(
                navArgument("sourceId") { type = NavType.IntType },
                navArgument("stockCode") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("market") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val arguments = entry.arguments
            val code = arguments?.getString("stockCode")
            val market = arguments?.getString("market")
            StockRecordTransferScreen(
                initialSourceId = arguments?.getInt("sourceId") ?: 0,
                stock = if (code != null && market != null) StockKey(market, code) else null,
                onBack = { navController.popBackStack() },
                onViewDestination = {
                    if (code == null) navController.popBackStack(Screen.Holdings.route, inclusive = false)
                    else navController.popBackStack()
                }
            )
        }
        composable(
            route = Screen.TransactionDetail.route,
            arguments = listOf(navArgument("transactionId") { type = NavType.IntType })
        ) { backStackEntry ->
            val transactionId = backStackEntry.arguments?.getInt("transactionId") ?: 0
            LogScreenEntry("TransactionDetailScreen", "transactionId=$transactionId")
            TransactionDetailScreen(transactionId = transactionId, navController = navController)
        }

        composable(
            route = Screen.AddTransaction.route,
            arguments = listOf(
                navArgument("transactionId") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("stockCode") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("market") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("date") {
                    type = NavType.StringType
                    nullable = true
                }
            )
        ) { backStackEntry ->

            val transactionIdArg = backStackEntry.arguments?.getString("transactionId")
            val transactionId = transactionIdArg?.toIntOrNull()
            val hasInvalidTransactionId = transactionIdArg != null && transactionId == null

            val prefillStockCode = backStackEntry.arguments?.getString("stockCode")
            val prefillMarket = backStackEntry.arguments?.getString("market")
            val prefillDate = backStackEntry.arguments?.getString("date")?.toLongOrNull()
            LogScreenEntry(
                "AddTransactionScreen",
                "transactionId=${transactionId ?: "null"}, invalidTransactionId=$hasInvalidTransactionId, stockCode=${prefillStockCode ?: "null"}, date=${prefillDate ?: "null"}"
            )

            AddTransactionScreen(
                navController = navController,
                transactionId = transactionId,
                prefillStockCode = prefillStockCode,
                prefillMarket = prefillMarket,
                prefillDate = prefillDate,
                hasInvalidTransactionId = hasInvalidTransactionId
            )
        }
    }
}

@Composable
private fun LogScreenEntry(screenName: String, details: String? = null) {
    LaunchedEffect(screenName, details) {
        val message = if (details.isNullOrBlank()) {
            "Enter $screenName"
        } else {
            "Enter $screenName ($details)"
        }
        Log.d(TAG, message)
    }
}
