package com.rsps1008.stockify.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.rsps1008.stockify.StockifyApplication
import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.StockKey
import com.rsps1008.stockify.data.StockMarket
import com.rsps1008.stockify.data.StockTransferItem
import com.rsps1008.stockify.data.formatMarketAmount
import com.rsps1008.stockify.data.formatShareCount
import com.rsps1008.stockify.ui.viewmodel.StockRecordTransferViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StockRecordTransferScreen(
    initialSourceId: Int,
    stock: StockKey?,
    onBack: () -> Unit,
    onViewDestination: () -> Unit
) {
    val application = LocalContext.current.applicationContext as StockifyApplication
    val model: StockRecordTransferViewModel = viewModel(
        factory = viewModelFactory {
            initializer { StockRecordTransferViewModel(application, stock, initialSourceId) }
        }
    )
    val state by model.state.collectAsState()
    val accounts by model.accounts.collectAsState()
    val eligibleSources by model.stockSourceIds.collectAsState()
    val source = accounts.firstOrNull { it.id == state.sourceId }
    val targets = accounts.filterNot { it.id == state.sourceId }
    val preview = state.preview
    val goBack = {
        if (!state.busy) {
            if (preview != null && !state.completed) model.clearPreview() else onBack()
        }
    }

    LaunchedEffect(state.openDestination) {
        if (state.openDestination) onViewDestination()
    }
    BackHandler(enabled = state.busy || (preview != null && !state.completed), onBack = goBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(when {
                        state.completed -> "移轉完成"
                        preview != null -> "確認移轉內容"
                        stock != null -> "移轉這檔股票紀錄"
                        else -> "移轉全部股票紀錄"
                    })
                },
                navigationIcon = {
                    IconButton(onClick = goBack, enabled = !state.busy) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        },
        bottomBar = {
            Surface {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.busy && (preview != null ||
                            (source != null && targets.any { it.id == state.targetId })),
                        onClick = when {
                            state.completed -> model::viewDestination
                            preview != null -> model::confirm
                            else -> model::loadPreview
                        }
                    ) {
                        Text(when {
                            state.completed -> "查看 ${preview?.target?.name.orEmpty()}"
                            preview != null -> "確認移轉 ${preview.items.size} 檔至 ${preview.target.name}"
                            else -> "預覽移轉"
                        })
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.error?.let { error ->
                item {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }
            if (preview == null) {
                item {
                    Text(
                        stock?.let { "${it.code} · ${if (StockMarket.isUs(it.market)) "美股" else "台股"}" }
                            ?: "包含台股、美股及已出清股票的交易紀錄",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                item {
                    if (initialSourceId > 0) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("來源帳戶", style = MaterialTheme.typography.labelMedium)
                                Text(source?.name ?: "—", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    } else {
                        val options = accounts.filter { it.id in eligibleSources.orEmpty() }
                        TransferAccountPicker("來源帳戶", options, state.sourceId, !state.busy, model::selectSource)
                    }
                }
                item {
                    TransferAccountPicker(
                        "移入帳戶", targets, state.targetId, !state.busy && source != null, model::selectTarget
                    )
                    if (source != null && targets.isEmpty()) {
                        Text("請先從管理帳戶新增另一個帳戶。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("${preview.source.name} → ${preview.target.name}", style = MaterialTheme.typography.titleMedium)
                            Text("${preview.items.size} 檔股票 · ${preview.recordCount} 筆交易")
                            if (!state.completed && preview.overlapCount > 0) {
                                Text("${preview.overlapCount} 檔會與移入帳戶的既有紀錄合併")
                            }
                        }
                    }
                }
                if (!state.completed) {
                    item { Text("歷史交易會歸入移入帳戶，保留既有已實現損益。來源帳戶仍可使用。") }
                    items(preview.items, key = { it.stock.cacheKey() }) { entry ->
                        StockTransferPreviewRow(entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferAccountPicker(
    label: String,
    accounts: List<Account>,
    selectedId: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selection = accounts.firstOrNull { it.id == selectedId }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled && accounts.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(selection?.name ?: "選擇$label")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                accounts.forEach { account ->
                    DropdownMenuItem(
                        text = { Text(account.name) },
                        onClick = {
                            expanded = false
                            onSelect(account.id)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StockTransferPreviewRow(entry: StockTransferItem) {
    val market = if (StockMarket.isUs(entry.stock.market)) "美股" else "台股"
    val label = if (entry.name == entry.stock.code) entry.name else "${entry.name} ${entry.stock.code}"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$label · $market", style = MaterialTheme.typography.titleSmall)
            Text("${entry.sourceCount} 筆移轉${if (entry.targetCount > 0) " · 移入帳戶已有 ${entry.targetCount} 筆" else ""}")
            if (entry.targetCount > 0) {
                Text("持股 ${formatShareCount(entry.source.shares)} ＋ ${formatShareCount(entry.target.shares)} → ${formatShareCount(entry.combined.shares)} 股")
            } else {
                Text("移入後持股 ${formatShareCount(entry.combined.shares)} 股")
            }
            val currency = if (StockMarket.isUs(entry.stock.market)) "美元" else "元"
            Text("移入後剩餘成本 ${formatMarketAmount(entry.combined.remainingCost, entry.stock.market)} $currency")
            val margin = entry.combined.openMarginLots
            val short = entry.combined.openShortLots
            if (margin > 0 || short > 0) {
                Text("未結清批次 · 融資 $margin · 融券 $short", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
