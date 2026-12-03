package com.rsps1008.stockify.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "stock_transactions",
    indices = [
        Index(
            name = "idx_stock_transactions_stock_order",
            value = ["市場", "股號", "日期", "紀錄時間", "id"]
        ),
        Index(
            name = "idx_stock_transactions_date_order",
            value = ["日期", "紀錄時間", "id"]
        ),
        Index(
            name = "idx_stock_transactions_stock_account",
            value = ["市場", "股號", "帳戶ID"]
        ),
        Index(
            name = "idx_stock_transactions_account",
            value = ["帳戶ID"]
        ),
        Index(
            name = "idx_stock_transactions_margin_repayment",
            value = ["沖抵融資批次ID", "市場", "股號", "帳戶ID"]
        ),
        Index(
            name = "idx_stock_transactions_short_cover",
            value = ["沖抵融券批次ID", "市場", "股號", "帳戶ID"]
        ),
        Index(
            name = "idx_stock_transactions_short_compensation",
            value = ["融券補償批次ID", "市場", "股號", "帳戶ID"]
        )
    ]
)
data class StockTransaction(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Int = 0,

    @ColumnInfo(name = "股號")
    val stockCode: String,

    @ColumnInfo(name = "市場")
    val market: String = StockMarket.TW,

    @ColumnInfo(name = "帳戶ID")
    val accountId: Int = 1,

    @ColumnInfo(name = "日期")
    val date: Long,

    @ColumnInfo(name = "紀錄時間")
    val recordTime: Long,

    @ColumnInfo(name = "交易")
    val type: String,

    @ColumnInfo(name = "買進價格")
    val buyPrice: Double = 0.0,

    @ColumnInfo(name = "買進股數")
    val buyShares: Double = 0.0,

    @ColumnInfo(name = "賣出價格")
    val sellPrice: Double = 0.0,

    @ColumnInfo(name = "賣出股數")
    val sellShares: Double = 0.0,

    @ColumnInfo(name = "手續費")
    val fee: Double = 0.0,

    @ColumnInfo(name = "交易稅")
    val tax: Double = 0.0,

    @ColumnInfo(name = "收入")
    val income: Double = 0.0,

    @ColumnInfo(name = "支出")
    val expense: Double = 0.0,

    @ColumnInfo(name = "現金股利")
    val cashDividend: Double = 0.0,

    @ColumnInfo(name = "除息股數")
    val exDividendShares: Double = 0.0,

    @ColumnInfo(name = "股息收入")
    val dividendIncome: Double = 0.0,

    @ColumnInfo(name = "補充保費")
    val supplementaryHealthInsurancePremium: Double = 0.0,

    @ColumnInfo(name = "股票股利")
    val stockDividend: Double = 0.0,

    @ColumnInfo(name = "配發股數")
    val dividendShares: Double = 0.0,

    @ColumnInfo(name = "除權股數")
    val exRightsShares: Double = 0.0,

    @ColumnInfo(name = "筆記")
    val note: String = "",

    @ColumnInfo(name = "減資比例")
    val capitalReductionRatio: Double = 0.0,

    @ColumnInfo(name = "減資前股數")
    val sharesBeforeReduction: Double = 0.0,

    @ColumnInfo(name = "減資後股數")
    val sharesAfterReduction: Double = 0.0,

    @ColumnInfo(name = "退還股款")
    val cashReturned: Double = 0.0,

    @ColumnInfo(name = "每股拆分")
    val stockSplitRatio: Double = 0.0,

    @ColumnInfo(name = "拆分前股數")
    val sharesBeforeSplit: Double = 0.0,

    @ColumnInfo(name = "拆分後股數")
    val sharesAfterSplit: Double = 0.0,

    @ColumnInfo(name = "融資本金")
    val marginPrincipal: Double = 0.0,

    @ColumnInfo(name = "融資年利率")
    val marginAnnualRate: Double = 0.0,

    @ColumnInfo(name = "融資批次ID")
    val marginLotId: String = "",

    @ColumnInfo(name = "沖抵融資批次ID")
    val marginRepaymentLotId: String = "",

    @ColumnInfo(name = "融資還款本金")
    val marginRepayment: Double = 0.0,

    @ColumnInfo(name = "融資自備款")
    val marginSelfFunded: Double = 0.0,

    @ColumnInfo(name = "融資自備款是否覆寫")
    val marginSelfFundedOverridden: Boolean = false,

    @ColumnInfo(name = "融資實際利息")
    val marginActualInterest: Double = 0.0,

    @ColumnInfo(name = "融券本金")
    val shortBorrowPrincipal: Double = 0.0,

    @ColumnInfo(name = "融券年費率")
    val shortBorrowAnnualRate: Double = 0.0,

    @ColumnInfo(name = "融券批次ID")
    val shortLotId: String = "",

    @ColumnInfo(name = "沖抵融券批次ID")
    val shortCoverLotId: String = "",

    @ColumnInfo(name = "買券還券股數")
    val shortCoverShares: Double = 0.0,

    @ColumnInfo(name = "融券補償批次ID")
    val shortCompensationLotId: String = "",

    @ColumnInfo(name = "融券補償金")
    val shortCompensation: Double = 0.0,

    @ColumnInfo(name = "回放群組", defaultValue = "''")
    val replayGroup: String = "",

    @ColumnInfo(name = "合併來源回放群組", defaultValue = "''")
    val mergedReplayGroup: String = ""
)

data class TransactionWithStock(
    @Embedded val transaction: StockTransaction,
    @Embedded(prefix = "stock_")
    val stock: Stock
)
