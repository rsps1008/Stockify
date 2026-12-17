package com.rsps1008.stockify.ui.screens

import androidx.room.Embedded
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.StockTransaction

data class TransactionUiState(
    @Embedded val transaction: StockTransaction,
    val stockName: String,
    val market: String = StockMarket.TW,
    val accountName: String = "",
    val shortDateText: String = ""
)
