package com.sevensins.code.ui.inspector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.ContextBreakdownData
import com.sevensins.code.data.ContextUsage
import com.sevensins.code.data.EcosystemOverviewData
import com.sevensins.code.data.EngineContextData
import com.sevensins.code.data.FileCheckpointData
import com.sevensins.code.data.GitDiffData
import com.sevensins.code.data.GitStatusData
import com.sevensins.code.data.GoalSummaryData
import com.sevensins.code.ui.chat.DiffPill
import com.sevensins.code.ui.chat.UnifiedDiffView
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SessionInspectorSheet(
    initialTab: Int = 0,
    contextUsage: ContextUsage?,
    contextBreakdown: ContextBreakdownData,
    sessionContext: EngineContextData,
    activeGoal: GoalSummaryData?,
    checkpoints: List<FileCheckpointData>,
    gitStatus: GitStatusData,
    selectedGitDiff: GitDiffData?,
    ecosystem: EcosystemOverviewData,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onRunSlash: (String) -> Unit,
    onForkSession: () -> Unit,
    onOpenTerminal: () -> Unit,
    onStartGoal: (objective: String, verifyCmd: String, maxTurns: Int, maxMinutes: Int, keepImproving: Boolean) -> Unit,
    onStopGoal: () -> Unit,
    onResumeGoal: () -> Unit,
    onSaveContext: (summary: String, pinned: String) -> Unit,
    onRewindCheckpoint: (String) -> Unit,
    onLoadGitDiff: (String) -> Unit,
    onClearGitDiff: () -> Unit,
    onUpsertMcp: (name: String, transport: String, command: String, argsText: String, url: String) -> Unit,
    onDeleteMcp: (String) -> Unit,
    onReloadMcp: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var tab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var btwInput by remember { mutableStateOf("") }
    var goalObjective by remember { mutableStateOf("") }
    var goalVerify by remember { mutableStateOf("") }
    var goalTurns by remember { mutableStateOf("12") }
    var goalMinutes by remember { mutableStateOf("60") }
    var goalKeepImproving by remember { mutableStateOf(false) }

    var summaryDraft by remember(sessionContext.summary) { mutableStateOf(sessionContext.summary) }
    var pinnedDraft by remember(sessionContext.pinnedInstructions) { mutableStateOf(sessionContext.pinnedInstructions) }

    var mcpName by remember { mutableStateOf("") }
    var mcpTransport by remember { mutableStateOf("stdio") }
    var mcpCommand by remember { mutableStateOf("") }
    var mcpArgs by remember { mutableStateOf("") }
    var mcpUrl by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = scheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Context & Session", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = scheme.onSurfaceVariant)
                }
            }

            PrimaryTabRow(
                selectedTabIndex = tab,
                containerColor = scheme.surfaceContainerLow
            ) {
                listOf("Context & Goal", "Changes & Undo", "MCP & Skills").forEachIndexed { idx, title ->
                    Tab(selected = tab == idx, onClick = { tab = idx }, text = { Text(title) })
                }
            }

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (tab) {
                    0 -> {
                        if (contextUsage != null && contextUsage.size > 0) {
                            val ratio = (contextUsage.used.toFloat() / contextUsage.size.toFloat()).coerceIn(0f, 1f)
                            ExpressiveCard {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Context window", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "${contextUsage.used / 1000}k / ${contextUsage.size / 1000}k",
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.5.sp,
                                            color = scheme.onSurfaceVariant
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { ratio },
                                        modifier = Modifier.fillMaxWidth().height(6.dp),
                                        color = if (ratio > 0.85f) statusColors.warning else scheme.primary
                                    )
                                    if (contextBreakdown.slices.isNotEmpty()) {
                                        val totalTok = contextBreakdown.slices.sumOf { it.tokens }.coerceAtLeast(1L)
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            contextBreakdown.slices.filter { it.tokens > 0L }.forEach { slice ->
                                                val pct = ((slice.tokens * 100L) / totalTok).toInt()
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text(slice.label, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                                    Text("${slice.tokens} tok ($pct%)", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurface)
                                                }
                                            }
                                        }
                                    }
                                    contextBreakdown.hints.forEach { hint ->
                                        Text(hint, style = MaterialTheme.typography.bodySmall, color = statusColors.warning)
                                    }
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "Compact" to { onRunSlash("/compact"); onDismiss() },
                                "Fork" to { onForkSession(); onDismiss() },
                                "Undo" to { tab = 1 },
                                "Terminal" to { onDismiss(); onOpenTerminal() },
                                "Review" to { onRunSlash("/review"); onDismiss() },
                                "Plan" to { onRunSlash("/plan"); onDismiss() },
                                "Map" to { onRunSlash("/map"); onDismiss() },
                                "Cost" to { onRunSlash("/cost"); onDismiss() },
                                "Doctor" to { onRunSlash("/doctor"); onDismiss() },
                                "Debug" to { onRunSlash("/debug"); onDismiss() }
                            ).forEach { (label, action) ->
                                Surface(
                                    onClick = action,
                                    shape = CircleShape,
                                    color = scheme.surfaceContainerHigh
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = btwInput,
                                onValueChange = { btwInput = it },
                                placeholder = { Text("Quick /btw side question…") },
                                singleLine = true,
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    if (btwInput.isNotBlank()) {
                                        onRunSlash("/btw ${btwInput.trim()}")
                                        btwInput = ""
                                        onDismiss()
                                    }
                                },
                                shape = CircleShape
                            ) { Text("Ask") }
                        }

                        ExpressiveCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Autonomous goal loop", style = MaterialTheme.typography.titleMedium)
                                if (activeGoal != null) {
                                    Text(activeGoal.objective, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${activeGoal.status} · turn ${activeGoal.turnsUsed}/${activeGoal.maxTurns}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        color = scheme.primary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = onStopGoal, shape = CircleShape) { Text("Stop", color = scheme.error) }
                                        Button(onClick = onResumeGoal, shape = CircleShape) { Text("Resume") }
                                    }
                                }
                                OutlinedTextField(value = goalObjective, onValueChange = { goalObjective = it }, label = { Text("Objective") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = goalVerify, onValueChange = { goalVerify = it }, label = { Text("Verify command (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = goalTurns, onValueChange = { goalTurns = it }, label = { Text("Max turns") }, singleLine = true, modifier = Modifier.weight(1f))
                                    OutlinedTextField(value = goalMinutes, onValueChange = { goalMinutes = it }, label = { Text("Max min") }, singleLine = true, modifier = Modifier.weight(1f))
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Keep improving after verify", style = MaterialTheme.typography.bodySmall)
                                    Switch(checked = goalKeepImproving, onCheckedChange = { goalKeepImproving = it })
                                }
                                Button(
                                    onClick = {
                                        if (goalObjective.isNotBlank()) {
                                            onStartGoal(goalObjective.trim(), goalVerify.trim(), goalTurns.toIntOrNull() ?: 12, goalMinutes.toIntOrNull() ?: 60, goalKeepImproving)
                                            goalObjective = ""
                                            onDismiss()
                                        }
                                    },
                                    enabled = goalObjective.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = CircleShape
                                ) { Text("Start goal") }
                            }
                        }

                        ExpressiveCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Pinned instructions & summary", style = MaterialTheme.typography.titleMedium)
                                OutlinedTextField(value = pinnedDraft, onValueChange = { pinnedDraft = it }, label = { Text("Pinned session instructions") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = summaryDraft, onValueChange = { summaryDraft = it }, label = { Text("Compaction summary") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                                OutlinedButton(onClick = { onSaveContext(summaryDraft, pinnedDraft) }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                                    Text("Save session context")
                                }
                            }
                        }
                    }

                    1 -> {
                        Text(
                            text = if (gitStatus.isGit) "Git · ${gitStatus.branch.ifBlank { "HEAD" }} (${gitStatus.files.size} changed)" else "Not a git repository",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.primary
                        )
                        if (selectedGitDiff != null) {
                            ExpressiveCard(color = scheme.surfaceContainerLowest) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(selectedGitDiff.path, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = scheme.primary, modifier = Modifier.weight(1f))
                                        IconButton(onClick = onClearGitDiff, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Close diff", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    UnifiedDiffView(selectedGitDiff.diff.ifBlank { "(empty diff)" })
                                }
                            }
                        }
                        gitStatus.files.forEach { f ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = scheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth().clickable { onLoadGitDiff(f.path) }
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(f.status, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = statusColors.warning, modifier = Modifier.width(24.dp))
                                    Text(f.path, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    DiffPill(f.added, f.deleted)
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        Text("Undo file checkpoints (${checkpoints.size})", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                        if (checkpoints.isEmpty()) {
                            Text("File edits by the agent appear here for 1-tap restore.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        }
                        checkpoints.forEach { cp ->
                            Surface(shape = RoundedCornerShape(14.dp), color = scheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.History, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cp.filePath, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("+${cp.addedLines} -${cp.deletedLines}" + if (!cp.existedBefore) " (new)" else "", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = scheme.onSurfaceVariant)
                                    }
                                    OutlinedButton(
                                        onClick = { onRewindCheckpoint(cp.id) },
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, statusColors.warning)
                                    ) { Text("Undo", color = statusColors.warning) }
                                }
                            }
                        }
                    }

                    2 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("MCP servers (${ecosystem.mcpServers.size})", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                            Text("Reload", style = MaterialTheme.typography.labelLarge, color = scheme.primary, modifier = Modifier.clickable(onClick = onReloadMcp))
                        }
                        ecosystem.mcpServers.forEach { srv ->
                            ExpressiveCard {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${srv.name} (${srv.transport})", style = MaterialTheme.typography.titleSmall)
                                        Text(srv.target, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { onDeleteMcp(srv.name) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = scheme.error)
                                    }
                                }
                            }
                        }
                        ExpressiveCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Add MCP server", style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("stdio", "http").forEach { mode ->
                                        FilterChip(selected = mcpTransport == mode, onClick = { mcpTransport = mode }, label = { Text(mode.uppercase()) })
                                    }
                                }
                                OutlinedTextField(value = mcpName, onValueChange = { mcpName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                if (mcpTransport == "stdio") {
                                    OutlinedTextField(value = mcpCommand, onValueChange = { mcpCommand = it }, label = { Text("Command") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = mcpArgs, onValueChange = { mcpArgs = it }, label = { Text("Args") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                } else {
                                    OutlinedTextField(value = mcpUrl, onValueChange = { mcpUrl = it }, label = { Text("HTTP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                Button(
                                    onClick = {
                                        if (mcpName.isNotBlank()) {
                                            onUpsertMcp(mcpName.trim(), mcpTransport, mcpCommand.trim(), mcpArgs.trim(), mcpUrl.trim())
                                            mcpName = ""; mcpCommand = ""; mcpArgs = ""; mcpUrl = ""
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = CircleShape
                                ) { Text("Add MCP server") }
                            }
                        }
                        Text("Skills (${ecosystem.skills.size})", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                        ecosystem.skills.forEach { sk ->
                            ExpressiveCard {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("${sk.name} · ${sk.source}", style = MaterialTheme.typography.titleSmall)
                                    if (sk.description.isNotBlank()) Text(sk.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
