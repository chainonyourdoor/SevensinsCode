package com.sevensins.code.ui.inspector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.ContextUsage
import com.sevensins.code.data.EcosystemOverviewData
import com.sevensins.code.data.EngineContextData
import com.sevensins.code.data.FileCheckpointData
import com.sevensins.code.data.GitDiffData
import com.sevensins.code.data.GitStatusData
import com.sevensins.code.data.GoalSummaryData
import com.sevensins.code.ui.chat.DiffPill
import com.sevensins.code.ui.chat.UnifiedDiffView
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SessionInspectorSheet(
    contextUsage: ContextUsage?,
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
    var tab by remember { mutableIntStateOf(0) }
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
        containerColor = CodeColors.Surface,
        contentColor = CodeColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Session Inspector", color = CodeColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                IconButton(onClick = onRefresh, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = CodeColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
            }

            PrimaryTabRow(
                selectedTabIndex = tab,
                containerColor = CodeColors.Surface,
                contentColor = CodeColors.Accent
            ) {
                listOf("Overview", "Changes", "MCP & Skills").forEachIndexed { idx, title ->
                    Tab(
                        selected = tab == idx,
                        onClick = { tab = idx },
                        text = { Text(title, fontSize = 12.5.sp) }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (tab) {
                    0 -> {
                        // Context gauge
                        if (contextUsage != null && contextUsage.size > 0) {
                            val ratio = (contextUsage.used.toFloat() / contextUsage.size.toFloat()).coerceIn(0f, 1f)
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = CodeColors.Bg,
                                border = BorderStroke(1.dp, CodeColors.Border)
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("CONTEXT WINDOW", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                                        Text(
                                            "${contextUsage.used / 1000}k / ${contextUsage.size / 1000}k",
                                            color = CodeColors.TextSecondary,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.5.sp
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { ratio },
                                        modifier = Modifier.fillMaxWidth().height(5.dp),
                                        color = if (ratio > 0.85f) CodeColors.Warning else CodeColors.Accent,
                                        trackColor = CodeColors.SurfaceElevated
                                    )
                                }
                            }
                        }

                        // Session tools grid
                        Text("SESSION TOOLS", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val tools = listOf(
                                "Compact" to { onRunSlash("/compact"); onDismiss() },
                                "Fork" to { onForkSession(); onDismiss() },
                                "Rewind" to { tab = 1 },
                                "Terminal" to { onDismiss(); onOpenTerminal() },
                                "Review" to { onRunSlash("/review"); onDismiss() },
                                "Plan" to { onRunSlash("/plan"); onDismiss() },
                                "Map" to { onRunSlash("/map"); onDismiss() },
                                "Cost" to { onRunSlash("/cost"); onDismiss() },
                                "Doctor" to { onRunSlash("/doctor"); onDismiss() },
                                "Debug" to { onRunSlash("/debug"); onDismiss() },
                                "Cron" to { onRunSlash("/cron"); onDismiss() },
                                "Init" to { onRunSlash("/init"); onDismiss() }
                            )
                            tools.forEach { (label, action) ->
                                Surface(
                                    onClick = action,
                                    shape = RoundedCornerShape(8.dp),
                                    color = CodeColors.SurfaceElevated,
                                    border = BorderStroke(1.dp, CodeColors.Border)
                                ) {
                                    Text(
                                        text = label,
                                        color = CodeColors.TextPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }

                        // Quick /btw side question
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = btwInput,
                                onValueChange = { btwInput = it },
                                placeholder = { Text("Quick /btw side question…", fontSize = 12.5.sp, color = CodeColors.TextMuted) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                colors = inspectorFieldColors()
                            )
                            Button(
                                onClick = {
                                    if (btwInput.isNotBlank()) {
                                        onRunSlash("/btw ${btwInput.trim()}")
                                        btwInput = ""
                                        onDismiss()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Ask", fontSize = 12.sp)
                            }
                        }

                        // Autonomous Goal section
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CodeColors.Bg,
                            border = BorderStroke(1.dp, CodeColors.Border)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AUTONOMOUS GOAL LOOP", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                                if (activeGoal != null) {
                                    Text(activeGoal.objective, color = CodeColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                    Text(
                                        "Status: ${activeGoal.status} · Turns ${activeGoal.turnsUsed}/${activeGoal.maxTurns}",
                                        color = CodeColors.Accent,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = onStopGoal, border = BorderStroke(1.dp, CodeColors.Danger)) {
                                            Text("Stop", color = CodeColors.Danger, fontSize = 12.sp)
                                        }
                                        Button(
                                            onClick = onResumeGoal,
                                            colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Success, contentColor = CodeColors.Bg)
                                        ) {
                                            Text("Resume", fontSize = 12.sp)
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = goalObjective,
                                    onValueChange = { goalObjective = it },
                                    label = { Text("Objective") },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = inspectorFieldColors()
                                )
                                OutlinedTextField(
                                    value = goalVerify,
                                    onValueChange = { goalVerify = it },
                                    label = { Text("Verify shell command (optional, e.g. cargo test)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = inspectorFieldColors()
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = goalTurns,
                                        onValueChange = { goalTurns = it },
                                        label = { Text("Max turns") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                        colors = inspectorFieldColors()
                                    )
                                    OutlinedTextField(
                                        value = goalMinutes,
                                        onValueChange = { goalMinutes = it },
                                        label = { Text("Max min") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                        colors = inspectorFieldColors()
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Keep improving after verify passes", color = CodeColors.TextSecondary, fontSize = 12.sp)
                                    Switch(checked = goalKeepImproving, onCheckedChange = { goalKeepImproving = it })
                                }
                                Button(
                                    onClick = {
                                        if (goalObjective.isNotBlank()) {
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
                                    },
                                    enabled = goalObjective.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                                ) {
                                    Text("Start Goal Loop", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        // Pinned Instructions & Summary editor
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CodeColors.Bg,
                            border = BorderStroke(1.dp, CodeColors.Border)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("CONTEXT EDITOR", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                                OutlinedTextField(
                                    value = pinnedDraft,
                                    onValueChange = { pinnedDraft = it },
                                    label = { Text("Pinned session instructions") },
                                    minLines = 2,
                                    maxLines = 5,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = inspectorFieldColors()
                                )
                                OutlinedTextField(
                                    value = summaryDraft,
                                    onValueChange = { summaryDraft = it },
                                    label = { Text("Compaction summary") },
                                    minLines = 2,
                                    maxLines = 5,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = inspectorFieldColors()
                                )
                                Button(
                                    onClick = { onSaveContext(summaryDraft, pinnedDraft) },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = CodeColors.SurfaceElevated, contentColor = CodeColors.TextPrimary)
                                ) {
                                    Text("Save Session Context")
                                }
                            }
                        }
                    }

                    1 -> {
                        // Git status + diff
                        Text(
                            text = if (gitStatus.isGit) "GIT · ${gitStatus.branch.ifBlank { "HEAD" }} (${gitStatus.files.size} changes)" else "GIT (not a repository)",
                            color = CodeColors.TextMuted,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp
                        )
                        if (selectedGitDiff != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = CodeColors.Bg,
                                border = BorderStroke(1.dp, CodeColors.Accent.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(selectedGitDiff.path, color = CodeColors.Accent, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                        IconButton(onClick = onClearGitDiff, modifier = Modifier.size(26.dp)) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Close diff", tint = CodeColors.TextSecondary, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    UnifiedDiffView(selectedGitDiff.diff.ifBlank { "(empty diff)" })
                                }
                            }
                        }
                        gitStatus.files.forEach { f ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onLoadGitDiff(f.path) },
                                shape = RoundedCornerShape(8.dp),
                                color = CodeColors.Bg,
                                border = BorderStroke(1.dp, CodeColors.Border)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = f.status,
                                        color = CodeColors.Warning,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        modifier = Modifier.width(24.dp)
                                    )
                                    Text(
                                        text = f.path,
                                        color = CodeColors.TextPrimary,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    DiffPill(f.added, f.deleted)
                                }
                            }
                        }

                        // Durable file checkpoints
                        Spacer(Modifier.height(6.dp))
                        Text("FILE CHECKPOINTS (${checkpoints.size})", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                        if (checkpoints.isEmpty()) {
                            Text("File edits by the agent are automatically snapshotted here for 1-tap rewind.", color = CodeColors.TextSecondary, fontSize = 12.sp)
                        }
                        checkpoints.forEach { cp ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = CodeColors.Bg,
                                border = BorderStroke(1.dp, CodeColors.Border)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.History, contentDescription = null, tint = CodeColors.Accent, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cp.filePath,
                                            color = CodeColors.TextPrimary,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "+${cp.addedLines} -${cp.deletedLines}" + if (!cp.existedBefore) " (new file)" else "",
                                            color = CodeColors.TextMuted,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onRewindCheckpoint(cp.id) },
                                        border = BorderStroke(1.dp, CodeColors.Warning.copy(alpha = 0.7f))
                                    ) {
                                        Text("Rewind", color = CodeColors.Warning, fontSize = 11.5.sp)
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("MCP SERVERS (${ecosystem.mcpServers.size})", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                            Text("Reload", color = CodeColors.Accent, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onReloadMcp))
                        }
                        ecosystem.mcpServers.forEach { srv ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = CodeColors.Bg,
                                border = BorderStroke(1.dp, CodeColors.Border)
                            ) {
                                Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${srv.name} (${srv.transport})", color = CodeColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                        Text(srv.target, color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { onDeleteMcp(srv.name) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = CodeColors.Danger, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        // Add MCP form
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CodeColors.Bg,
                            border = BorderStroke(1.dp, CodeColors.Border)
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("ADD MCP SERVER", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("stdio", "http").forEach { mode ->
                                        FilterChip(
                                            selected = mcpTransport == mode,
                                            onClick = { mcpTransport = mode },
                                            label = { Text(mode.uppercase(), fontSize = 11.sp) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = CodeColors.AccentDim,
                                                selectedLabelColor = CodeColors.Accent
                                            )
                                        )
                                    }
                                }
                                OutlinedTextField(value = mcpName, onValueChange = { mcpName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = inspectorFieldColors())
                                if (mcpTransport == "stdio") {
                                    OutlinedTextField(value = mcpCommand, onValueChange = { mcpCommand = it }, label = { Text("Command (e.g. npx)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = inspectorFieldColors())
                                    OutlinedTextField(value = mcpArgs, onValueChange = { mcpArgs = it }, label = { Text("Args (space-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = inspectorFieldColors())
                                } else {
                                    OutlinedTextField(value = mcpUrl, onValueChange = { mcpUrl = it }, label = { Text("HTTP MCP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = inspectorFieldColors())
                                }
                                Button(
                                    onClick = {
                                        if (mcpName.isNotBlank()) {
                                            onUpsertMcp(mcpName.trim(), mcpTransport, mcpCommand.trim(), mcpArgs.trim(), mcpUrl.trim())
                                            mcpName = ""; mcpCommand = ""; mcpArgs = ""; mcpUrl = ""
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                                ) {
                                    Text("Add MCP Server")
                                }
                            }
                        }

                        Spacer(Modifier.height(4.dp))
                        Text("SKILLS (${ecosystem.skills.size})", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                        ecosystem.skills.forEach { sk ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = CodeColors.Bg,
                                border = BorderStroke(1.dp, CodeColors.Border)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("${sk.name} · ${sk.source}", color = CodeColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 12.5.sp)
                                    if (sk.description.isNotBlank()) {
                                        Text(sk.description, color = CodeColors.TextSecondary, fontSize = 11.5.sp)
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

@Composable
private fun inspectorFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = CodeColors.Accent,
    unfocusedBorderColor = CodeColors.Border,
    focusedTextColor = CodeColors.TextPrimary,
    unfocusedTextColor = CodeColors.TextPrimary,
    focusedLabelColor = CodeColors.Accent,
    unfocusedLabelColor = CodeColors.TextMuted
)
