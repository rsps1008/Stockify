package com.rsps1008.stockify

import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.AppDatabase
import com.rsps1008.stockify.data.Stock
import com.rsps1008.stockify.data.StockKey
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.StockRecordTransfer
import com.rsps1008.stockify.data.StockTransaction
import com.rsps1008.stockify.data.StockTransferException
import com.rsps1008.stockify.data.isAccountMerge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StockRecordTransferInstrumentedTest {
    @Test
    fun singleStockAndAccountPreviewMatchLegacyRowsAndKeepExplicitMarketsSeparate() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().useDatabase { database ->
            val dao = database.stockDao()
            dao.insertAccounts(listOf(Account(1, "A"), Account(2, "B")))
            dao.insertStock(Stock(code = "aapl", market = "", name = "Apple legacy"))
            dao.insertTransactions(listOf(
                buy(1, " aapl ", "", 1),
                buy(2, "aapl", " us ", 2),
                buy(3, "AAPL", StockMarket.TW, 2)
            ))
            val transfer = StockRecordTransfer(database)
            val single = transfer.preview(1, 2, StockKey(StockMarket.US, "AAPL"))
            val batch = transfer.preview(1, 2, null)
            assertEquals(single.items, batch.items)
            assertEquals("Apple legacy", single.items.single().name)
            assertEquals(1, single.overlapCount)
            assertEquals(200.0, single.items.single().combined.shares, 0.0)
            transfer.commit(single)
            assertEquals("Apple legacy", dao.getStockByCode("AAPL", StockMarket.US)?.name)
            assertEquals(3, dao.getTransactionsForStockAndAccount("AAPL", StockMarket.US, 2).first().size)
            assertEquals(listOf(3), dao.getTransactionsForStockAndAccount("AAPL", StockMarket.TW, 2).first().map { it.id })
        }
    }

    @Test
    fun v21MigrationRetainsExistingTransactionsWithDefaultReplayScope() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34) // The fixture needs SQLite ALTER TABLE DROP COLUMN.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "transfer-migration-${UUID.randomUUID()}.db"
        val transaction = buy(1, "2330", StockMarket.TW, 1)
        try {
            Room.databaseBuilder(context, AppDatabase::class.java, name).build().useDatabase { database ->
                database.stockDao().insertTransaction(transaction)
            }
            SQLiteDatabase.openDatabase(
                context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE
            ).use { database ->
                database.execSQL("ALTER TABLE stock_transactions DROP COLUMN 回放群組")
                database.execSQL("ALTER TABLE stock_transactions DROP COLUMN 合併來源回放群組")
                database.version = 21
            }
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_21_22)
                .build().useDatabase { database ->
                    assertEquals(transaction, database.stockDao().getTransactionById(transaction.id).first())
                }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun movesSingleStockAndThenAllRemainingRecordsWithoutPartialStaleCommit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().useDatabase { database ->
            val dao = database.stockDao()
            dao.insertAccounts(listOf(Account(1, "A"), Account(2, "B")))
            val taiwan = buy(1, "2330", StockMarket.TW, 1)
            val existing = buy(2, "2330", StockMarket.TW, 2)
            val us = buy(3, "AAPL", StockMarket.US, 1)
            val closed = buy(4, "0050", StockMarket.TW, 1)
            val sale = closed.copy(id = 5, recordTime = 5, type = "賣出", buyPrice = 0.0, buyShares = 0.0,
                expense = 0.0, sellPrice = 40.0, sellShares = 100.0, income = 4_000.0)
            dao.insertTransactions(listOf(taiwan, existing, us, closed, sale))

            val transfer = StockRecordTransfer(database)
            val single = transfer.preview(1, 2, StockKey(StockMarket.TW, "2330"))
            assertEquals(1, single.recordCount)
            assertEquals(1, single.overlapCount)
            assertEquals(200.0, single.items.single().combined.shares, 0.0)
            transfer.commit(single)
            assertEquals(setOf(3, 4, 5), dao.getTransactionsForAccount(1).first().map { it.id }.toSet())

            val stale = transfer.preview(1, 2, null)
            assertEquals(2, stale.items.size)
            assertEquals(0.0, stale.items.first { it.stock.code == "0050" }.combined.shares, 0.0)
            dao.updateTransaction(us.copy(note = "changed after preview"))
            try {
                transfer.commit(stale)
                fail("A stale preview must not move any row")
            } catch (_: StockTransferException) {
                assertEquals(setOf(3, 4, 5), dao.getTransactionsForAccount(1).first().map { it.id }.toSet())
            }

            transfer.commit(transfer.preview(1, 2, null))
            assertTrue(dao.getTransactionsForAccount(1).first().isEmpty())
            val destination = dao.getTransactionsForAccount(2).first()
            assertEquals(setOf(1, 2, 3, 4, 5), destination.filterNot { it.isAccountMerge }.map { it.id }.toSet())
            assertEquals(1, destination.count { it.isAccountMerge })
            assertEquals("changed after preview", destination.first { it.id == 3 }.note)
            assertEquals(Account(1, "A"), dao.getAccountById(1))
        }
    }

    private fun buy(id: Int, code: String, market: String, account: Int) = StockTransaction(
        id = id, stockCode = code, market = market, accountId = account, date = 0, recordTime = id.toLong(),
        type = "買進", buyPrice = 30.0, buyShares = 100.0, expense = 3_000.0
    )

    private inline fun AppDatabase.useDatabase(block: (AppDatabase) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }
}
