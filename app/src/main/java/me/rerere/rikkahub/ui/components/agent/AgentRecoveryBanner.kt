package me.rerere.rikkahub.ui.components.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Play
import me.rerere.rikkahub.data.agent.AgentRunStatus
import me.rerere.rikkahub.data.agent.SavedAgentRun

/**
 * Shown above the chat input when a run was interrupted, stopped, paused, or failed so the user
 * can immediately Resume, Retry, Switch model, or dismiss ("Resume later") without losing work.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentRecoveryBanner(
    run: SavedAgentRun,
    onResume: () -> Unit,
    onSwitchModel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isError = run.status == AgentRunStatus.FAILED
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    val title = run.lastErrorTitle?.takeIf { it.isNotBlank() } ?: when (run.status) {
        AgentRunStatus.STOPPED -> "Run paused by you"
        AgentRunStatus.PAUSED -> "Run paused — ready to resume"
        AgentRunStatus.FAILED -> "Run stopped due to an error"
        else -> "Saved run state"
    }
    val subtitle = buildString {
        append("Step ${run.step}")
        run.lastToolName?.takeIf { it.isNotBlank() }?.let { append(" • Last tool: $it") }
        run.wipBranch?.takeIf { it.isNotBlank() }?.let { branch ->
            append("\nBackup saved on $branch")
            run.wipCommitSha?.takeIf { it.isNotBlank() }?.let { append(" (${it.take(7)})") }
        }
        run.lastErrorMessage?.takeIf { it.isNotBlank() }?.let {
            append("\n$it")
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isError) HugeIcons.Alert01 else HugeIcons.Play,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = 0.9f),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(
                    onClick = onResume,
                    colors = if (isError) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text(if (isError) "Retry / Resume" else "Resume")
                }
                if (run.suggestSwitchModel || isError) {
                    OutlinedButton(onClick = onSwitchModel) {
                        Text("Switch model")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Resume later")
                }
            }
        }
    }
}
