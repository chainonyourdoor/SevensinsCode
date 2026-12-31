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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.ExpressiveSegment
import com.sevensins.code.ui.theme.FormFieldTitle
import com.sevensins.code.ui.theme.FormList
import com.sevensins.code.ui.theme.FormPrimaryButton
import com.sevensins.code.ui.theme.FormSegmentBar
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.FormTonalButton
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.SettingsSegmentGap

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
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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

            FormSegmentBar(
                options = listOf(0 to "Context & Goal", 1 to "Changes", 2 to "MCP & Skills"),
                selected = tab,
                onSelect = { tab = it }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (tab) {
                    0 -> {
                        if (contextUsage != null && contextUsage.size > 0) {
                            val ratio = (contextUsage.used.toFloat() / contextUsage.size.toFloat()).coerceIn(0f, 1f)
                            ExpressiveCard {
                                Column(modifier = Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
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
                            FormTextField(
                                value = btwInput,
                                placeholder = "Quick /btw side question…",
                                modifier = Modifier.weight(1f)
                            ) { btwInput = it }
                            FormPrimaryButton(
                                label = "Ask",
                                enabled = btwInput.isNotBlank(),
                                modifier = Modifier.width(84.dp),
                                onClick = {
                                    onRunSlash("/btw ${btwInput.trim()}")
                                    btwInput = ""
                                    onDismiss()
                                }
                            )
                        }

                        ExpressiveSectionLabel("Autonomous goal loop")
                        FormList {
                            if (activeGoal != null) {
                                section("Active goal") {
                                    Text(activeGoal.objective, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                                    Text(
                                        "${activeGoal.status} · turn ${activeGoal.turnsUsed}/${activeGoal.maxTurns}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        color = scheme.primary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FormTonalButton("Stop", onClick = onStopGoal, modifier = Modifier.weight(1f), destructive = true)
                                        FormPrimaryButton("Resume", onClick = onResumeGoal, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                            section("Objective") {
                                FormTextField(goalObjective, "Describe the target outcome", singleLine = false, minLines = 2, maxLines = 5) { goalObjective = it }
                            }
                            section("Verify command (optional)") {
                                FormTextField(goalVerify, "e.g. cargo test", mono = true) { goalVerify = it }
                            }
                            section("Limits") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        FormFieldTitle("Max turns")
                                        FormTextField(goalTurns, "12", mono = true) { goalTurns = it.filter(Char::isDigit) }
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        FormFieldTitle("Max min")
                                        FormTextField(goalMinutes, "60", mono = true) { goalMinutes = it.filter(Char::isDigit) }
                                    }
                                }
                            }
                            switchRow("Keep improving after verify", null, goalKeepImproving) { goalKeepImproving = it }
                            footer {
                                FormPrimaryButton(
                                    label = "Start goal",
                                    icon = Icons.Rounded.Flag,
                                    enabled = goalObjective.isNotBlank(),
                                    onClick = {
                                        onStartGoal(
                                            goalObjective.trim(),
                                            goalVerify.trim(),
                                            goalTurns.toIntOrNull() ?: 12,
                                            goalMinutes.toIntOrNull() ?: 60,
                                            goalKeepImproving
                                        )
                                        goalObjective = ""
                                        onDismiss()
                                    }
                                )
                            }
                        }

                        ExpressiveSectionLabel("Pinned instructions & summary")
                        FormList {
                            section("Pinned session instructions") {
                                FormTextField(pinnedDraft, "Rules kept in context for this chat", singleLine = false, minLines = 2, maxLines = 6) { pinnedDraft = it }
                            }
                            section("Compaction summary") {
                                FormTextField(summaryDraft, "Summary of earlier turns", singleLine = false, minLines = 2, maxLines = 6) { summaryDraft = it }
                            }
                            footer {
                                FormTonalButton(
                                    label = "Save session context",
                                    icon = Icons.Rounded.Check,
                                    onClick = { onSaveContext(summaryDraft, pinnedDraft) }
                                )
                            }
                        }
                    }

                    1 -> {
                        ExpressiveSectionLabel(
                            if (gitStatus.isGit) "Git · ${gitStatus.branch.ifBlank { "HEAD" }} (${gitStatus.files.size} changed)"
                            else "Not a git repository"
                        )
                        if (selectedGitDiff != null) {
                            ExpressiveCard {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        if (gitStatus.files.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                                gitStatus.files.forEachIndexed { idx, f ->
                                    ExpressiveSegment(
                                        index = idx,
                                        count = gitStatus.files.size,
                                        onClick = { onLoadGitDiff(f.path) }
                                    ) {
                                        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(f.status, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = statusColors.warning, modifier = Modifier.width(24.dp))
                                            Text(f.path, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                            DiffPill(f.added, f.deleted)
                                        }
                                    }
                                }
                            }
                        }

                        ExpressiveSectionLabel("Undo file checkpoints (${checkpoints.size})")
                        if (checkpoints.isEmpty()) {
                            ExpressiveCard {
                                Text(
                                    text = "File edits by the agent appear here for 1-tap restore.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                                checkpoints.forEachIndexed { idx, cp ->
                                    ExpressiveSegment(index = idx, count = checkpoints.size) {
                                        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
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
                        }
                    }

                    2 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            ExpressiveSectionLabel("MCP servers (${ecosystem.mcpServers.size})")
                            Text(
                                "Reload",
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.primary,
                                modifier = Modifier.clickable(onClick = onReloadMcp).padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        if (ecosystem.mcpServers.isNotEmpty()) {
                            FormList {
                                ecosystem.mcpServers.forEach { srv ->
                                    section {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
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
                            }
                        }

                        ExpressiveSectionLabel("Add MCP server")
                        FormList {
                            section("Transport") {
                                FormSegmentBar(
                                    options = listOf("stdio" to "STDIO", "http" to "HTTP"),
                                    selected = mcpTransport,
                                    onSelect = { mcpTransport = it }
                                )
                            }
                            section("Server name") { FormTextField(mcpName, "my-server") { mcpName = it } }
                            if (mcpTransport == "stdio") {
                                section("Command") { FormTextField(mcpCommand, "npx", mono = true) { mcpCommand = it } }
                                section("Arguments") { FormTextField(mcpArgs, "-y @scope/server", mono = true) { mcpArgs = it } }
                            } else {
                                section("HTTP URL") { FormTextField(mcpUrl, "https://example.com/mcp", mono = true) { mcpUrl = it } }
                            }
                            footer {
                                FormPrimaryButton(
                                    label = "Add MCP server",
                                    icon = Icons.Rounded.Add,
                                    enabled = mcpName.isNotBlank(),
                                    onClick = {
                                        onUpsertMcp(mcpName.trim(), mcpTransport, mcpCommand.trim(), mcpArgs.trim(), mcpUrl.trim())
                                        mcpName = ""; mcpCommand = ""; mcpArgs = ""; mcpUrl = ""
                                    }
                                )
                            }
                        }

                        ExpressiveSectionLabel("Skills (${ecosystem.skills.size})")
                        if (ecosystem.skills.isNotEmpty()) {
                            FormList {
                                ecosystem.skills.forEach { sk ->
                                    section {
                                        Text("${sk.name} · ${sk.source}", style = MaterialTheme.typography.titleSmall)
                                        if (sk.description.isNotBlank()) {
                                            Text(sk.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
