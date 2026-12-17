package com.rsps1008.stockify

import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rsps1008.stockify.ui.screens.DividendInfoScreenContent
import com.rsps1008.stockify.ui.theme.StockifyTheme
import com.rsps1008.stockify.ui.viewmodel.DividendInfoUiState
import com.rsps1008.stockify.ui.viewmodel.DividendItemUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DividendInfoScreenInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun distinguishesLoadingErrorEmptyAndContentStatesWithRetryAction() {
        val uiState = mutableStateOf(DividendInfoUiState(isLoading = true))
        var refreshClicks = 0

        compose.setContent {
            StockifyTheme {
                Surface {
                    DividendInfoScreenContent(
                        uiState = uiState.value,
                        onBack = {},
                        onRefresh = { refreshClicks++ },
                        onStockClick = {}
                    )
                }
            }
        }

        compose.onNodeWithText("正在載入配息配股資料…").assertIsDisplayed()

        uiState.value = DividendInfoUiState(isLoading = false, hasError = true)
        compose.onNodeWithText("載入持股資料失敗，請重試").assertIsDisplayed()
        compose.onNodeWithText("重試").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, refreshClicks) }

        uiState.value = DividendInfoUiState(isLoading = false, hasError = false, items = emptyList())
        compose.onNodeWithText("目前帳戶尚無台股持股紀錄").assertIsDisplayed()

        uiState.value = DividendInfoUiState(
            isLoading = false,
            hasError = false,
            items = listOf(
                DividendItemUiState(
                    stockCode = "2330",
                    stockName = "台積電",
                    cashDividend = 4.0,
                    cashDividendDate = "2026/12/10",
                    isLoading = false
                )
            )
        )
        compose.onNodeWithText("台積電 (2330)").assertIsDisplayed()
    }
}
