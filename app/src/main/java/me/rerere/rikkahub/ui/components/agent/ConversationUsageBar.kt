package me.rerere.rikkahub.ui.components.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.usage.BudgetAlertLevel
import me.rerere.rikkahub.data.usage.ConversationUsageSnapshot
import java.util.Locale

/**
 * Compact usage meter pill shown above chat input when tokens have been measured or a user budget
 * is set. Highlights 80% / 90% / exceeded alerts and never shows guessed remaining provider quota.
 */
@Composable
fun ConversationUsageBar(
    snapshot: ConversationUsageSnapshot,
    onUpdateBudget: (tokenBudget: Long, costBudgetUsd: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (snapshot.totalTokens <= 0L && snapshot.tokenBudget <= 0L && snapshot.costBudgetUsd <= 0.0) {
        return
    }
    var showDialog by remember { mutableStateOf(false) }

    val containerColor = when (snapshot.alertLevel) {
        BudgetAlertLevel.EXCEEDED -> MaterialTheme.colorScheme.errorContainer
        BudgetAlertLevel.WARN_90 -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f)
        BudgetAlertLevel.WARN_80 -> MaterialTheme.colorScheme.tertiaryContainer
        BudgetAlertLevel.NONE -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when (snapshot.alertLevel) {
        BudgetAlertLevel.EXCEEDED, BudgetAlertLevel.WARN_90 -> MaterialTheme.colorScheme.onErrorContainer
        BudgetAlertLevel.WARN_80 -> MaterialTheme.colorScheme.onTertiaryContainer
        BudgetAlertLevel.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { showDialog = true },
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val costPart = snapshot.estimatedCostUsd?.let {
                    String.format(Locale.US, " • ~$%.4f", it)
                }.orEmpty()
                val pctPart = snapshot.highestFraction?.let {
                    " • ${(it * 100).toInt()}% of budget"
                }.orEmpty()
                Text(
                    text = "Usage: ${formatCompactTokens(snapshot.totalTokens)} tokens$costPart$pctPart",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (snapshot.alertLevel != BudgetAlertLevel.NONE) FontWeight.SemiBold else FontWeight.Normal,
                )
                Text(
                    text = "Budget",
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.85f),
                )
            }
            snapshot.highestFraction?.let { fraction ->
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (snapshot.alertLevel == BudgetAlertLevel.EXCEEDED || snapshot.alertLevel == BudgetAlertLevel.WARN_90) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
            snapshot.warningText?.let { warning ->
                Text(
                    text = warning,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }

    if (showDialog) {
        var tokenBudgetInput by remember(snapshot.tokenBudget) {
            mutableStateOf(if (snapshot.tokenBudget > 0L) snapshot.tokenBudget.toString() else "")
        }
        var costBudgetInput by remember(snapshot.costBudgetUsd) {
            mutableStateOf(if (snapshot.costBudgetUsd > 0.0) snapshot.costBudgetUsd.toString() else "")
        }
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Conversation Usage & Budget") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Prompt: ${snapshot.promptTokens} • Completion: ${snapshot.completionTokens}" +
                            (if (snapshot.cachedTokens > 0L) " • Cached: ${snapshot.cachedTokens}" else "") +
                            "\nRequests: ${snapshot.requestCount}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = snapshot.estimatedCostUsd?.let {
                            String.format(Locale.US, "Estimated cost: ~$%.4f (%d/%d priced requests)", it, snapshot.pricedRequestCount, snapshot.requestCount)
                        } ?: "Estimated cost unavailable (model pricing not configured).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Note: Providers usually do not report remaining quota, so no remaining balance is guessed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = tokenBudgetInput,
                        onValueChange = { tokenBudgetInput = it.filter(Char::isDigit) },
                        label = { Text("Optional token budget (blank = off)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = costBudgetInput,
                        onValueChange = { costBudgetInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Optional USD budget (blank = off)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Warns automatically at 80% and 90% of your set budget.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val tokens = tokenBudgetInput.toLongOrNull() ?: 0L
                    val usd = costBudgetInput.toDoubleOrNull() ?: 0.0
                    onUpdateBudget(tokens, usd)
                    showDialog = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

private fun formatCompactTokens(tokens: Long): String = when {
    tokens >= 1_000_000L -> String.format(Locale.US, "%.2fM", tokens / 1_000_000.0)
    tokens >= 1_000L -> String.format(Locale.US, "%.1fk", tokens / 1_000.0)
    else -> tokens.toString()
}
