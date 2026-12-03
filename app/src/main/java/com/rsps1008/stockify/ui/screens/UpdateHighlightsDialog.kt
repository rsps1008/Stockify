package com.rsps1008.stockify.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal const val UPDATE_HIGHLIGHTS_VERSION = "1.7.5"

internal fun shouldShowUpdateHighlights(
    currentVersion: String,
    lastShownVersion: String?
): Boolean = currentVersion.isAtLeastVersion(UPDATE_HIGHLIGHTS_VERSION) &&
        lastShownVersion != UPDATE_HIGHLIGHTS_VERSION

private fun String.isAtLeastVersion(requiredVersion: String): Boolean {
    val currentParts = split('.').map { it.toIntOrNull() ?: return false }
    val requiredParts = requiredVersion.split('.').map { it.toIntOrNull() ?: return false }
    val partCount = maxOf(currentParts.size, requiredParts.size)

    for (index in 0 until partCount) {
        val currentPart = currentParts.getOrElse(index) { 0 }
        val requiredPart = requiredParts.getOrElse(index) { 0 }
        if (currentPart != requiredPart) return currentPart > requiredPart
    }
    return true
}

@Composable
fun UpdateHighlightsDialog(
    onDismiss: () -> Unit,
    onDismissUntilNextVersion: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "$UPDATE_HIGHLIGHTS_VERSION 有什麼新功能？",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                UpdateHighlightCard(
                    icon = Icons.Filled.SwapHoriz,
                    title = "把股票紀錄搬到另一個帳戶",
                    description = "在「管理帳戶」可一次搬所有股票紀錄，也可從個股明細只搬一檔。兩邊都有同一檔時，可以先看合併後的股數和成本。"
                )
                UpdateHighlightCard(
                    icon = Icons.Filled.AccountBalance,
                    title = "把常用帳戶排到前面",
                    description = "在「管理帳戶」按住帳戶左側的圖示拖動。備份帳戶時，也會記住這個順序。"
                )
                UpdateHighlightCard(
                    icon = Icons.Filled.PieChart,
                    title = "點一下，切換市值和成本",
                    description = "在個股明細點一下「持股市值/成本」，就能切換查看手上股票的市值和成本。"
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissUntilNextVersion) {
                Text("知道了，不再顯示")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("知道了")
            }
        }
    )
}

@Composable
private fun UpdateHighlightCard(
    icon: ImageVector,
    title: String,
    description: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Column(
                modifier = Modifier
                    .padding(start = 12.dp)
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
