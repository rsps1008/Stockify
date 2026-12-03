package com.rsps1008.stockify.data

import androidx.room.withTransaction
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal data class StockTransferPosition(
    val shares: Double,
    val remainingCost: Double,
    val openMarginLots: Int,
    val openShortLots: Int
)

internal data class StockTransferItem(
    val stock: StockKey,
    val name: String,
    val sourceCount: Int,
    val targetCount: Int,
    val source: StockTransferPosition,
    val target: StockTransferPosition,
    val combined: StockTransferPosition
)

internal class StockTransferException(message: String) : IllegalStateException(message)

internal data class StockTransferPlan(
    val updated: List<StockTransaction>,
    val marker: StockTransaction?,
    val combined: List<StockTransaction>
)

internal class StockTransferPreview(
    val source: Account,
    val target: Account,
    val items: List<StockTransferItem>,
    internal val stock: StockKey?,
    internal val snapshot: List<StockTransaction>,
    internal val plans: List<StockTransferPlan>,
    internal val transferDate: Long
) {
    val recordCount: Int get() = items.sumOf { it.sourceCount }
    val overlapCount: Int get() = items.count { it.targetCount > 0 }
}

internal class StockRecordTransfer(private val database: AppDatabase) {
    private val dao = database.stockDao()

    suspend fun preview(sourceId: Int, targetId: Int, stock: StockKey?): StockTransferPreview =
        database.withTransaction {
            if (sourceId == targetId) throw StockTransferException("請選擇不同的移入帳戶")
            val source = dao.getAccountById(sourceId) ?: throw StockTransferException("找不到來源帳戶")
            val target = dao.getAccountById(targetId) ?: throw StockTransferException("找不到移入帳戶")
            val rows = readRows(sourceId, targetId, stock)
            val (moving, destination) = rows.partition { it.accountId == sourceId }
            if (moving.none { !it.isAccountMerge }) throw StockTransferException("來源帳戶沒有可移轉的交易紀錄")
            val now = System.currentTimeMillis()
            val today = dayStart(now)
            val destinationByStock = destination.groupBy(StockTransaction::transferStockKey)
            val plans = mutableListOf<StockTransferPlan>()
            val items = moving.groupBy(StockTransaction::transferStockKey).mapNotNull { (key, oldRows) ->
                val count = oldRows.count { !it.isAccountMerge }
                if (count == 0) return@mapNotNull null
                val existing = destinationByStock[key].orEmpty()
                val plan = try {
                    buildStockTransferPlan(oldRows, existing, targetId, today, now)
                } catch (failure: StockTransferException) {
                    throw StockTransferException("${key.code}（${key.market}）：${failure.message}")
                }
                plans += plan
                StockTransferItem(
                    stock = key,
                    name = findStock(key)?.name ?: key.code,
                    sourceCount = count,
                    targetCount = existing.count { !it.isAccountMerge },
                    source = position(oldRows.map(StockTransaction::normalizeForTransfer), today),
                    target = position(existing.map(StockTransaction::normalizeForTransfer), today),
                    combined = position(plan.combined, today)
                )
            }.sortedWith(compareByDescending<StockTransferItem> { it.targetCount > 0 }
                .thenBy { it.stock.market }.thenBy { it.stock.code })
            StockTransferPreview(source, target, items, stock, rows, plans, today)
        }

    suspend fun commit(preview: StockTransferPreview) = database.withTransaction {
        val sourceId = preview.source.id
        val targetId = preview.target.id
        if (dayStart(System.currentTimeMillis()) != preview.transferDate ||
            dao.getAccountById(sourceId) != preview.source ||
            dao.getAccountById(targetId) != preview.target ||
            readRows(sourceId, targetId, preview.stock) != preview.snapshot
        ) {
            throw StockTransferException("帳戶或交易已更新，請重新預覽移轉")
        }
        val missingMasters = preview.items.mapNotNull { item ->
            val key = item.stock
            if (dao.getStockByCode(key.code, key.market) != null) return@mapNotNull null
            findLegacyStock(key)?.copy(id = 0, code = key.code, market = key.market)
                ?: Stock(code = key.code, market = key.market, name = item.name)
        }
        if (missingMasters.isNotEmpty()) dao.insertStocks(missingMasters)
        val updates = preview.plans.flatMap { it.updated }
        if (dao.updateTransactions(updates) != updates.size) {
            throw StockTransferException("交易紀錄已更新，請重新預覽移轉")
        }
        val markers = preview.plans.mapNotNull { it.marker?.copy(id = 0) }
        if (markers.isNotEmpty()) dao.insertTransactions(markers)
    }

    private suspend fun readRows(sourceId: Int, targetId: Int, stock: StockKey?): List<StockTransaction> {
        if (stock != null) {
            val key = StockKey(stock.normalizedMarket, stock.normalizedCode)
            return dao.getStockTransactionsForTransfer(sourceId, targetId, key.code)
                .filter { it.transferStockKey() == key }
        }
        val rows = dao.getTransactionsForTransfer(sourceId, targetId)
        val sourceStocks = rows.asSequence()
            .filter { it.accountId == sourceId && !it.isAccountMerge }
            .map(StockTransaction::transferStockKey)
            .toSet()
        return rows.filter { it.transferStockKey() in sourceStocks }
    }

    private suspend fun findStock(key: StockKey): Stock? =
        dao.getStockByCode(key.normalizedCode, key.normalizedMarket) ?: findLegacyStock(key)

    private suspend fun findLegacyStock(key: StockKey): Stock? =
        dao.getStocksByCodesForImportRepair(listOf(key.code))
            .firstOrNull { transferStockKey(it.market, it.code) == key }

    private fun dayStart(time: Long): Long {
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(time).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

internal fun StockTransaction.transferStockKey(): StockKey = transferStockKey(market, stockCode)

private fun transferStockKey(market: String, code: String): StockKey = StockKey(
    if (market.isBlank()) StockMarket.inferFromCode(code) else StockMarket.normalize(market),
    canonicalStockCode(code)
)

private fun StockTransaction.normalizeForTransfer(): StockTransaction {
    val key = transferStockKey()
    return if (market == key.market && stockCode == key.code) this else
        copy(market = key.market, stockCode = key.code)
}

internal fun buildStockTransferPlan(
    sourceRows: List<StockTransaction>,
    destinationRows: List<StockTransaction>,
    targetId: Int,
    transferDate: Long,
    recordTime: Long
): StockTransferPlan {
    fun validate(rows: List<StockTransaction>) {
        val error = FinancingTransactionValidationSupport.validate(rows)
            ?: HoldingCalculationSupport.validateLongPositionBalances(rows)
            ?: "融資還款批次或本金餘額不符".takeUnless { MarginCalculationSupport.hasValidRepaymentBalances(rows) }
            ?: "融券還券或補償批次與餘額不符".takeUnless { ShortSellingCalculationSupport.hasValidCoverBalances(rows) }
        if (error != null) throw StockTransferException(error)
    }

    val moving = sourceRows.map(StockTransaction::normalizeForTransfer)
    val destination = destinationRows.map(StockTransaction::normalizeForTransfer)
    val destinationRepairs = destination.filterIndexed { index, transaction -> transaction != destinationRows[index] }
    validate(moving)
    validate(destination)
    if (destination.isEmpty()) {
        val updates = moving.map { it.copy(accountId = targetId) }
        return StockTransferPlan(updates, null, updates)
    }

    fun replacements(incoming: List<String>, existing: List<String>): Map<String, String> =
        incoming.toSet().intersect(existing.toSet()).filter { it.isNotBlank() }
            .associateWith { UUID.randomUUID().toString() }

    val marginIds = replacements(moving.map { it.marginLotId }, destination.map { it.marginLotId })
    val shortIds = replacements(moving.map { it.shortLotId }, destination.map { it.shortLotId })
    val sourceRoot = UUID.randomUUID().toString()
    val updates = moving.map { transaction ->
        transaction.copy(
            accountId = targetId,
            replayGroup = transaction.replayGroup.ifEmpty { sourceRoot },
            marginLotId = marginIds[transaction.marginLotId] ?: transaction.marginLotId,
            marginRepaymentLotId = marginIds[transaction.marginRepaymentLotId] ?: transaction.marginRepaymentLotId,
            shortLotId = shortIds[transaction.shortLotId] ?: transaction.shortLotId,
            shortCoverLotId = shortIds[transaction.shortCoverLotId] ?: transaction.shortCoverLotId,
            shortCompensationLotId = shortIds[transaction.shortCompensationLotId] ?: transaction.shortCompensationLotId
        )
    }
    val identity = moving.first()
    // The marker follows every already-recorded transaction on the effective date.
    val lastToday = (moving.asSequence() + destination.asSequence())
        .filter { it.date == transferDate }.maxOfOrNull { it.recordTime }
    val marker = StockTransaction(
        id = Int.MAX_VALUE,
        stockCode = identity.stockCode,
        market = identity.market,
        accountId = targetId,
        date = transferDate,
        recordTime = maxOf(recordTime, lastToday ?: recordTime),
        type = ACCOUNT_MERGE_TYPE,
        mergedReplayGroup = sourceRoot
    )
    val combined = destination + updates + marker
    validate(combined)
    return StockTransferPlan(updates + destinationRepairs, marker, combined)
}

private fun position(rows: List<StockTransaction>, date: Long): StockTransferPosition {
    val margin = MarginCalculationSupport.calculate(rows, date)
    val short = ShortSellingCalculationSupport.calculate(rows, date)
    val shares = HoldingCalculationSupport.replayLongPosition(rows, date).shares
    val profitLoss = ProfitLossBreakdownSupport.calculate(rows, date, 0.0, margin, 365)
    return StockTransferPosition(
        shares = shares,
        remainingCost = profitLoss.remainingLongCost,
        openMarginLots = margin.lots.count { it.remainingPrincipal > 0.0 || it.accruedInterest > 0.0 },
        openShortLots = short.lots.count { it.remainingShares > 0.0 }
    )
}
