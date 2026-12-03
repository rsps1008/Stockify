package com.rsps1008.stockify.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Wallet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rsps1008.stockify.data.Account
import java.util.Locale
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSwitcherBadge(
    activeAccountId: Int,
    accounts: List<Account>,
    onAccountSelected: (Int) -> Unit,
    onAddAccount: (String) -> Unit,
    onRenameAccount: (Account, String) -> Unit,
    onDeleteAccount: (Account) -> Unit,
    onTransferAccount: (Account) -> Unit,
    onReorderAccounts: (List<Int>) -> Unit,
    sharedFeeDiscount: Double,
    sharedMinFeeRegular: Int,
    sharedMinFeeOddLot: Int,
    onSetAccountFeeSettings: (Account, Double?, Int?, Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    var showSheet by remember { mutableStateOf(false) }

    val activeAccountName = when (activeAccountId) {
        0 -> "全部帳戶"
        else -> accounts.find { it.id == activeAccountId }?.name ?: "預設帳戶"
    }

    Surface(
        onClick = { showSheet = true },
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (activeAccountId == 0) {
                    Icons.Default.AccountBalance
                } else {
                    Icons.Default.Wallet
                },
                contentDescription = "切換帳戶",
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = activeAccountName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
            )
        }
    }

    if (showSheet) {
        AccountSwitcherSheet(
            activeAccountId = activeAccountId,
            accounts = accounts,
            onAccountSelected = {
                onAccountSelected(it)
                showSheet = false
            },
            onAddAccount = onAddAccount,
            onRenameAccount = onRenameAccount,
            onDeleteAccount = onDeleteAccount,
            onTransferAccount = {
                showSheet = false
                onTransferAccount(it)
            },
            onReorderAccounts = onReorderAccounts,
            sharedFeeDiscount = sharedFeeDiscount,
            sharedMinFeeRegular = sharedMinFeeRegular,
            sharedMinFeeOddLot = sharedMinFeeOddLot,
            onSetAccountFeeSettings = onSetAccountFeeSettings,
            onDismiss = { showSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSwitcherSheet(
    activeAccountId: Int,
    accounts: List<Account>,
    onAccountSelected: (Int) -> Unit,
    onAddAccount: (String) -> Unit,
    onRenameAccount: (Account, String) -> Unit,
    onDeleteAccount: (Account) -> Unit,
    onTransferAccount: (Account) -> Unit,
    onReorderAccounts: (List<Int>) -> Unit,
    sharedFeeDiscount: Double,
    sharedMinFeeRegular: Int,
    sharedMinFeeOddLot: Int,
    onSetAccountFeeSettings: (Account, Double?, Int?, Int?) -> Unit,
    onDismiss: () -> Unit
) {
    var orderedAccounts by remember { mutableStateOf(accounts) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(accounts) {
        if (!dragging) orderedAccounts = accounts
    }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val fromIndex = orderedAccounts.indexOfFirst { it.id == from.key }
        val toIndex = orderedAccounts.indexOfFirst { it.id == to.key }
        if (fromIndex >= 0 && toIndex >= 0) {
            orderedAccounts = orderedAccounts.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isManageMode by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf<Account?>(null) }
    var showDeleteDialog by remember { mutableStateOf<Account?>(null) }
    var showFeeDiscountDialog by remember { mutableStateOf<Account?>(null) }

    val activeAccountName = when (activeAccountId) {
        0 -> "全部帳戶"
        else -> accounts.find { it.id == activeAccountId }?.name ?: "預設帳戶"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = if (activeAccountId == 0) {
                            Icons.Default.AccountBalance
                        } else {
                            Icons.Default.Wallet
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isManageMode) "管理帳戶" else "切換帳戶",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isManageMode) {
                            "拖曳調整帳戶順序"
                        } else {
                            "目前顯示：$activeAccountName"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { isManageMode = !isManageMode }) {
                    Text(if (isManageMode) "完成" else "管理")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                state = listState
            ) {
                if (!isManageMode) {
                    item {
                        AccountItemRow(
                            name = "全部帳戶",
                            subtitle = "合併檢視所有帳戶",
                            isSelected = activeAccountId == 0,
                            isManageMode = false,
                            onSelect = { onAccountSelected(0) },
                            onRename = {},
                            onDelete = {},
                            onEditFeeDiscount = {},
                            isSystemAccount = true
                        )
                    }
                }

                items(orderedAccounts, key = { it.id }) { account ->
                    ReorderableItem(reorderState, key = account.id, enabled = isManageMode) { _ ->
                    AccountItemRow(
                        name = account.name,
                        subtitle = "${if (account.id == 1) "主要帳戶" else "投資帳戶"}・折數 ${account.feeDiscount?.let { formatFeeDiscount(it) } ?: "共用 ${formatFeeDiscount(sharedFeeDiscount)}"}・整股 ${account.minFeeRegular ?: "共用 $sharedMinFeeRegular"} 元・零股 ${account.minFeeOddLot ?: "共用 $sharedMinFeeOddLot"} 元",
                        isSelected = activeAccountId == account.id,
                        isManageMode = isManageMode,
                        onSelect = { onAccountSelected(account.id) },
                        onRename = { showRenameDialog = account },
                        onDelete = { showDeleteDialog = account },
                        onEditFeeDiscount = { showFeeDiscountDialog = account },
                        onTransfer = { onTransferAccount(account) },
                        isSystemAccount = account.id == 1,
                        dragHandle = if (isManageMode) {
                            { Icon(Icons.Default.DragHandle, contentDescription = "拖曳排序", modifier = Modifier.longPressDraggableHandle(onDragStarted = { dragging = true }, onDragStopped = { onReorderAccounts(orderedAccounts.map { it.id }); dragging = false }).size(28.dp)) }
                        } else null
                    )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = { showAddDialog = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("新增帳戶")
            }
        }
    }

    if (showAddDialog) {
        var newAccountName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("新增帳戶") },
            text = {
                OutlinedTextField(
                    value = newAccountName,
                    onValueChange = { newAccountName = it },
                    label = { Text("帳戶名稱") },
                    placeholder = { Text("例如：長期投資") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newAccountName.isNotBlank()) {
                            onAddAccount(newAccountName.trim())
                            showAddDialog = false
                        }
                    }
                ) {
                    Text("新增")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    showRenameDialog?.let { account ->
        var renameValue by remember { mutableStateOf(account.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = null },
            title = { Text("重新命名帳戶") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("帳戶名稱") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (renameValue.isNotBlank()) {
                            onRenameAccount(account, renameValue.trim())
                            showRenameDialog = null
                        }
                    }
                ) {
                    Text("儲存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = null }) {
                    Text("取消")
                }
            }
        )
    }

    showDeleteDialog?.let { account ->
        AlertDialog(
            onDismissRequest = { showDeleteDialog = null },
            title = { Text("確認刪除帳戶") },
            text = {
                Text("確定要刪除「${account.name}」嗎？此帳戶下的所有交易紀錄也將被一併刪除。此動作無法復原！")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteAccount(account)
                        showDeleteDialog = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("確認刪除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) {
                    Text("取消")
                }
            }
        )
    }

    showFeeDiscountDialog?.let { account ->
        var feeDiscountText by remember(account) {
            mutableStateOf(account.feeDiscount?.toString().orEmpty())
        }
        var minFeeRegularText by remember(account) {
            mutableStateOf(account.minFeeRegular?.toString().orEmpty())
        }
        var minFeeOddLotText by remember(account) {
            mutableStateOf(account.minFeeOddLot?.toString().orEmpty())
        }
        AlertDialog(
            onDismissRequest = { showFeeDiscountDialog = null },
            title = { Text("設定「${account.name}」的手續費") },
            text = {
                Column {
                    Text(
                        "各欄留白會使用共用設定：折數 ${formatFeeDiscount(sharedFeeDiscount)}、整股最低 ${sharedMinFeeRegular} 元、零股最低 ${sharedMinFeeOddLot} 元",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = feeDiscountText,
                        onValueChange = { feeDiscountText = it },
                        label = { Text("手續費折數，例如 0.28") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = minFeeRegularText,
                        onValueChange = { minFeeRegularText = it },
                        label = { Text("整股最低手續費（元）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = minFeeOddLotText,
                        onValueChange = { minFeeOddLotText = it },
                        label = { Text("零股最低手續費（元）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = feeDiscountText.trim()
                        val value = trimmed.takeIf(String::isNotEmpty)?.toDoubleOrNull()
                        val regularText = minFeeRegularText.trim()
                        val regular = regularText.takeIf(String::isNotEmpty)?.toIntOrNull()
                        val oddLotText = minFeeOddLotText.trim()
                        val oddLot = oddLotText.takeIf(String::isNotEmpty)?.toIntOrNull()
                        val valid = (trimmed.isEmpty() || (value != null && value.isFinite() && value >= 0.0)) &&
                            (regularText.isEmpty() || (regular != null && regular >= 0)) &&
                            (oddLotText.isEmpty() || (oddLot != null && oddLot >= 0))
                        if (valid) {
                            onSetAccountFeeSettings(account, value, regular, oddLot)
                            showFeeDiscountDialog = null
                        }
                    }
                ) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { showFeeDiscountDialog = null }) { Text("取消") }
            }
        )
    }
}

private fun formatFeeDiscount(value: Double): String =
    String.format(Locale.US, "%.4g", value)

@Composable
fun AccountItemRow(
    name: String,
    subtitle: String,
    isSelected: Boolean,
    isManageMode: Boolean,
    onSelect: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onEditFeeDiscount: () -> Unit,
    isSystemAccount: Boolean,
    onTransfer: () -> Unit = {},
    dragHandle: (@Composable () -> Unit)? = null
) {
    val selectedColor = MaterialTheme.colorScheme.primaryContainer
    val selectedContentColor = MaterialTheme.colorScheme.onPrimaryContainer

    Surface(
        onClick = onSelect,
        enabled = !isManageMode,
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) selectedColor else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        contentColor = if (isSelected) selectedContentColor else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (dragHandle != null) {
                dragHandle()
                Spacer(modifier = Modifier.width(8.dp))
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surface
                },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = if (isSystemAccount) Icons.Default.AccountBalance else Icons.Default.Wallet,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(9.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isSelected) {
                        selectedContentColor.copy(alpha = 0.75f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            if (isManageMode) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "$name 的帳戶選項")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("移轉全部股票紀錄") }, onClick = {
                            menuOpen = false
                            onTransfer()
                        })
                        DropdownMenuItem(text = { Text("設定帳戶手續費") }, onClick = {
                            menuOpen = false
                            onEditFeeDiscount()
                        })
                        DropdownMenuItem(text = { Text("重新命名") }, onClick = {
                            menuOpen = false
                            onRename()
                        })
                        if (!isSystemAccount) {
                            DropdownMenuItem(
                                text = { Text("刪除帳戶", color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuOpen = false
                                    onDelete()
                                }
                            )
                        }
                    }
                }
            } else if (isSelected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "目前帳戶",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
