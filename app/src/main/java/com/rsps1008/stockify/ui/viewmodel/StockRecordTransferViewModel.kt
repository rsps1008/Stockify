package com.rsps1008.stockify.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rsps1008.stockify.StockifyApplication
import com.rsps1008.stockify.data.StockKey
import com.rsps1008.stockify.data.StockRecordTransfer
import com.rsps1008.stockify.data.StockTransferException
import com.rsps1008.stockify.data.StockTransferPreview
import com.rsps1008.stockify.data.isAccountMerge
import com.rsps1008.stockify.data.transferStockKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class StockRecordTransferState(
    val sourceId: Int,
    val targetId: Int = 0,
    val preview: StockTransferPreview? = null,
    val busy: Boolean = false,
    val completed: Boolean = false,
    val openDestination: Boolean = false,
    val error: String? = null
)

internal class StockRecordTransferViewModel(
    private val application: StockifyApplication,
    private val stock: StockKey?,
    sourceId: Int
) : ViewModel() {
    private val database = application.database
    private val dao = database.stockDao()
    private val transfer = StockRecordTransfer(database)
    val accounts = dao.getAllAccountsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val stockSourceIds = (if (stock == null) {
        flowOf(null)
    } else {
        val key = StockKey(stock.normalizedMarket, stock.normalizedCode)
        dao.observeStockTransferCandidates(key.code).map { rows ->
            rows.asSequence()
                .filter { !it.isAccountMerge && it.transferStockKey() == key }
                .map { it.accountId }
                .toSet()
        }
    }).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _state = MutableStateFlow(StockRecordTransferState(sourceId))
    val state = _state.asStateFlow()

    fun selectSource(id: Int) = _state.update {
        it.copy(sourceId = id, targetId = it.targetId.takeUnless { target -> target == id } ?: 0, error = null)
    }

    fun selectTarget(id: Int) = _state.update { it.copy(targetId = id, error = null) }

    fun clearPreview() = _state.update { it.copy(preview = null, error = null) }

    fun loadPreview() {
        val selection = _state.value
        if (selection.busy || selection.sourceId <= 0 || selection.targetId <= 0) return
        runAction("無法讀取移轉預覽") {
            val preview = transfer.preview(selection.sourceId, selection.targetId, stock)
            _state.update { it.copy(preview = preview) }
        }
    }

    fun confirm() {
        val preview = _state.value.preview ?: return
        runAction("移轉失敗，交易紀錄維持原狀", invalidatePreview = true) {
            transfer.commit(preview)
            _state.update { it.copy(completed = true) }
        }
    }

    fun viewDestination() {
        val preview = _state.value.preview ?: return
        runAction("移轉已完成，無法切換帳戶") {
            application.settingsDataStore.setActiveAccountId(preview.target.id)
            _state.update { it.copy(openDestination = true) }
        }
    }

    private fun runAction(
        fallback: String,
        invalidatePreview: Boolean = false,
        action: suspend () -> Unit
    ) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = if (failure is StockTransferException) failure.message else {
                    Log.e("StockRecordTransfer", fallback, failure)
                    fallback
                }
                _state.update { it.copy(preview = if (invalidatePreview) null else it.preview, error = message) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
