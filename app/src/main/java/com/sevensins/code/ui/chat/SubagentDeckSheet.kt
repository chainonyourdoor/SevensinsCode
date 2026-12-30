package com.sevensins.code.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.ToolCallState
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.expressivePanelBorder
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentDeckSheet(
    subagents: List<ToolCallState>,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val runningCount = subagents.count { it.status == "in_progress" || it.status == "running" }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = scheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Subagent Deck",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = if (runningCount > 0) "$runningCount running · ${subagents.size} total" else "${subagents.size} subagent run(s) in this chat",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Rounded.Memory, contentDescription = null, tint = scheme.primary)
            }

            if (subagents.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = scheme.surfaceContainer,
                    border = expressivePanelBorder(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No subagents spawned in this conversation yet. In Code mode, SevensinsCode can spawn parallel subagents for independent research or edits.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(subagents.reversed(), key = { it.toolCallId }) { sub ->
                        SubagentDeckCard(sub, statusColors.success)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SubagentDeckCard(
    tool: ToolCallState,
    successColor: androidx.compose.ui.graphics.Color
) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember(tool.toolCallId) { mutableStateOf(tool.status == "in_progress" || tool.status == "running") }
    val isRunning = tool.status == "in_progress" || tool.status == "running"
    val isFailed = tool.status == "failed" || tool.status == "error"

    val parsedMeta = remember(tool.rawInput) {
        runCatching {
            val obj = JSONObject(tool.rawInput)
            val role = obj.optString("role", "").trim()
            val prompt = obj.optString("prompt", "").trim()
            val readOnly = obj.optBoolean("read_only", true)
            Triple(role, prompt, readOnly)
        }.getOrElse { Triple("", "", true) }
    }
    val roleLabel = parsedMeta.first.ifBlank { tool.title.removePrefix("Subagent:").trim().ifBlank { "Subagent" } }

    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(18.dp),
        color = scheme.surfaceContainer,
        border = expressivePanelBorder(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when {
                    isRunning -> CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.primary)
                    isFailed -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = scheme.error, modifier = Modifier.size(18.dp))
                    else -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = successColor, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = roleLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isRunning) "Running…" else if (isFailed) "Failed" else "Completed",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isRunning) scheme.primary else if (isFailed) scheme.error else scheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = scheme.surfaceContainerHighest
                ) {
                    Text(
                        text = if (parsedMeta.third) "Read-only" else "Read/Write",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (parsedMeta.second.isNotBlank()) {
                Text(
                    text = parsedMeta.second,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = if (expanded) 8 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (expanded && tool.rawOutput.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = scheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = tool.rawOutput.take(3000),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = if (isFailed) scheme.error else scheme.onSurface,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}
