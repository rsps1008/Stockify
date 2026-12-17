package com.rsps1008.stockify.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rsps1008.stockify.R
import com.rsps1008.stockify.data.Account
import com.rsps1008.stockify.data.AccountFilter
import com.rsps1008.stockify.data.TransactionAccountFilterMode
import com.rsps1008.stockify.data.TransactionDateFilterMode
import com.rsps1008.stockify.ui.viewmodel.DateRangeFilter
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountFilterBottomSheet(
    currentFilter: AccountFilter,
    savedCustomAccountIds: Set<Int>,
    holdingsActiveAccountId: Int,
    accounts: List<Account>,
    onApply: (TransactionAccountFilterMode, Set<Int>) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val initialMode = when (currentFilter) {
        AccountFilter.FollowHoldings -> TransactionAccountFilterMode.FOLLOW_HOLDINGS
        AccountFilter.All -> TransactionAccountFilterMode.ALL
        is AccountFilter.Selected -> TransactionAccountFilterMode.SELECTED
    }
    val validAccountIds = remember(accounts) { accounts.mapTo(mutableSetOf()) { it.id } }
    val initialSelectedIds = remember(currentFilter, savedCustomAccountIds, validAccountIds) {
        val raw = when (currentFilter) {
            is AccountFilter.Selected -> currentFilter.accountIds
            else -> savedCustomAccountIds
        }
        raw.intersect(validAccountIds)
    }

    var tempMode by remember(initialMode) { mutableStateOf(initialMode) }
    var tempSelectedIds by remember(initialSelectedIds) { mutableStateOf(initialSelectedIds) }

    val holdingsTargetLabel = when {
        holdingsActiveAccountId <= 0 -> stringResource(R.string.transactions_filter_account_all)
        else -> accounts.find { it.id == holdingsActiveAccountId }?.name
            ?: stringResource(R.string.transactions_filter_account_default_name)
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.transactions_account_sheet_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = stringResource(R.string.transactions_account_sheet_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.transactions_action_close)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                AccountModeRadioRow(
                    selected = tempMode == TransactionAccountFilterMode.FOLLOW_HOLDINGS,
                    title = stringResource(R.string.transactions_account_mode_follow_title),
                    subtitle = stringResource(R.string.transactions_account_mode_follow_desc),
                    extraLine = stringResource(
                        R.string.transactions_account_mode_follow_current,
                        holdingsTargetLabel
                    ),
                    onClick = { tempMode = TransactionAccountFilterMode.FOLLOW_HOLDINGS }
                )

                AccountModeRadioRow(
                    selected = tempMode == TransactionAccountFilterMode.ALL,
                    title = stringResource(R.string.transactions_account_mode_all_title),
                    subtitle = stringResource(R.string.transactions_account_mode_all_desc),
                    extraLine = null,
                    onClick = { tempMode = TransactionAccountFilterMode.ALL }
                )

                AccountModeRadioRow(
                    selected = tempMode == TransactionAccountFilterMode.SELECTED,
                    title = stringResource(R.string.transactions_account_mode_custom_title),
                    subtitle = stringResource(R.string.transactions_account_mode_custom_desc),
                    extraLine = null,
                    onClick = { tempMode = TransactionAccountFilterMode.SELECTED }
                )

                if (tempMode == TransactionAccountFilterMode.SELECTED) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(
                                R.string.transactions_filter_account_selected_count,
                                tempSelectedIds.size
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { tempSelectedIds = validAccountIds }) {
                            Text(stringResource(R.string.transactions_account_select_all))
                        }
                        TextButton(onClick = { tempSelectedIds = emptySet() }) {
                            Text(stringResource(R.string.transactions_account_clear))
                        }
                    }

                    accounts.forEach { account ->
                        val checked = account.id in tempSelectedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    tempSelectedIds = if (checked) {
                                        tempSelectedIds - account.id
                                    } else {
                                        tempSelectedIds + account.id
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = account.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (tempSelectedIds.isEmpty()) {
                        Text(
                            text = stringResource(R.string.transactions_account_empty_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            val canApply = tempMode != TransactionAccountFilterMode.SELECTED ||
                tempSelectedIds.isNotEmpty()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { tempMode = TransactionAccountFilterMode.FOLLOW_HOLDINGS }
                ) {
                    Text(stringResource(R.string.transactions_action_reset))
                }
                Spacer(modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onDismiss) {
                    Text(stringResource(R.string.transactions_action_cancel))
                }
                Button(
                    onClick = {
                        onApply(tempMode, tempSelectedIds)
                        onDismiss()
                    },
                    enabled = canApply
                ) {
                    Text(
                        if (tempMode == TransactionAccountFilterMode.SELECTED) {
                            stringResource(
                                R.string.transactions_account_apply_count,
                                tempSelectedIds.size
                            )
                        } else {
                            stringResource(R.string.transactions_action_apply)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountModeRadioRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    extraLine: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        RadioButton(
            selected = selected,
            onClick = null
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (extraLine != null) {
                Text(
                    text = extraLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRangeFilterBottomSheet(
    currentFilter: DateRangeFilter,
    onApply: (DateRangeFilter) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val todayMillis = remember {
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    var tempMode by remember(currentFilter) { mutableStateOf(currentFilter.mode) }
    var tempStartMillis by remember(currentFilter) {
        mutableStateOf(currentFilter.customStartMillis ?: todayMillis)
    }
    var tempEndMillis by remember(currentFilter) {
        mutableStateOf(currentFilter.customEndMillis ?: todayMillis)
    }
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }

    val dateFormatter = remember { SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()) }
    val startDate = Instant.ofEpochMilli(tempStartMillis).atZone(ZoneId.systemDefault()).toLocalDate()
    val endDate = Instant.ofEpochMilli(tempEndMillis).atZone(ZoneId.systemDefault()).toLocalDate()
    val isCustomValid = tempMode != TransactionDateFilterMode.CUSTOM || !startDate.isAfter(endDate)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.transactions_date_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.transactions_action_close)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val options = listOf(
                TransactionDateFilterMode.ALL to R.string.transactions_filter_date_all,
                TransactionDateFilterMode.THIS_MONTH to R.string.transactions_filter_date_this_month,
                TransactionDateFilterMode.LAST_MONTH to R.string.transactions_filter_date_last_month,
                TransactionDateFilterMode.THIS_YEAR to R.string.transactions_filter_date_this_year,
                TransactionDateFilterMode.LAST_YEAR to R.string.transactions_filter_date_last_year,
                TransactionDateFilterMode.CUSTOM to R.string.transactions_filter_date_custom
            )

            options.forEach { (mode, labelRes) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { tempMode = mode }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = tempMode == mode,
                        onClick = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            if (tempMode == TransactionDateFilterMode.CUSTOM) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.transactions_date_start_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = { pickingStart = true },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = dateFormatter.format(Date(tempStartMillis)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.transactions_date_end_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = { pickingEnd = true },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = dateFormatter.format(Date(tempEndMillis)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (!isCustomValid) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.transactions_date_range_invalid),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onDismiss) {
                    Text(stringResource(R.string.transactions_action_cancel))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val applied = if (tempMode == TransactionDateFilterMode.CUSTOM) {
                            DateRangeFilter(
                                mode = TransactionDateFilterMode.CUSTOM,
                                customStartMillis = tempStartMillis,
                                customEndMillis = tempEndMillis
                            )
                        } else {
                            DateRangeFilter(mode = tempMode)
                        }
                        onApply(applied)
                        onDismiss()
                    },
                    enabled = isCustomValid
                ) {
                    Text(stringResource(R.string.transactions_action_apply))
                }
            }
        }
    }

    if (pickingStart) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = transactionDateToDatePickerMillis(tempStartMillis)
        )
        DatePickerDialog(
            onDismissRequest = { pickingStart = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis
                            ?.let(::datePickerSelectionToTransactionDateMillis)
                            ?.let { tempStartMillis = it }
                        pickingStart = false
                    }
                ) { Text(stringResource(R.string.transactions_action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingStart = false }) {
                    Text(stringResource(R.string.transactions_action_cancel))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (pickingEnd) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = transactionDateToDatePickerMillis(tempEndMillis)
        )
        DatePickerDialog(
            onDismissRequest = { pickingEnd = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis
                            ?.let(::datePickerSelectionToTransactionDateMillis)
                            ?.let { tempEndMillis = it }
                        pickingEnd = false
                    }
                ) { Text(stringResource(R.string.transactions_action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingEnd = false }) {
                    Text(stringResource(R.string.transactions_action_cancel))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}
