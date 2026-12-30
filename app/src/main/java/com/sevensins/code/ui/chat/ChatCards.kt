package com.sevensins.code.ui.chat

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.GoalSummaryData
import com.sevensins.code.data.PermissionRequest
import com.sevensins.code.data.PlanEntry
import com.sevensins.code.data.ToolCallState
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@Composable
fun ThinkingAccordionCard(
    thought: String,
    streaming: Boolean
) {
    if (thought.isBlank()) return
    var expanded by remember(streaming) { mutableStateOf(streaming) }
    val wordCount = remember(thought) { thought.trim().split(Regex("\\s+")).count { it.isNotEmpty() } }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CodeColors.ThoughtDim.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, CodeColors.Thought.copy(alpha = 0.35f))
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(14.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(CodeColors.Thought)
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Rounded.Psychology,
                    contentDescription = null,
                    tint = CodeColors.Thought,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (streaming) "Thinking…" else "Thought process",
                    color = CodeColors.Thought,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$wordCount words",
                    color = CodeColors.TextMuted,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = CodeColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                SelectionContainer {
                    Text(
                        text = thought.trim(),
                        color = CodeColors.TextSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(start = 14.dp, end = 12.dp, bottom = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ToolExecutionTimeline(tools: List<ToolCallState>) {
    if (tools.isEmpty()) return
    val shouldCollapseBatch = tools.size > 4 && tools.none { it.status == "in_progress" }
    var batchExpanded by remember(tools.size) { mutableStateOf(!shouldCollapseBatch) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shouldCollapseBatch) {
            val failedCount = tools.count { it.status == "failed" || it.status == "error" }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { batchExpanded = !batchExpanded },
                shape = RoundedCornerShape(10.dp),
                color = CodeColors.SurfaceMuted,
                border = BorderStroke(1.dp, CodeColors.Border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Build,
                        contentDescription = null,
                        tint = CodeColors.Accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${tools.size} tool executions" + if (failedCount > 0) " · $failedCount failed" else " · all done",
                        color = CodeColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (batchExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = CodeColors.TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        AnimatedVisibility(visible = batchExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tools.forEach { tool ->
                    ToolCallCard(tool)
                }
            }
        }
    }
}

@Composable
private fun ToolCallCard(tool: ToolCallState) {
    val diffStats = remember(tool.rawOutput) { computeDiffStats(tool.rawOutput) }
    val isDiff = diffStats.hasDiff
    val isVerify = remember(tool.name, tool.title, tool.rawInput) {
        val hay = "${tool.name} ${tool.title} ${tool.rawInput}".lowercase()
        hay.contains("test") || hay.contains("build") || hay.contains("check") || hay.contains("cargo") || hay.contains("gradle")
    }
    var expanded by remember(tool.toolCallId) {
        mutableStateOf(isDiff || tool.status == "in_progress" || tool.status == "failed")
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    val icon = toolIconFor(tool.name, tool.kind)
    val isRunning = tool.status == "in_progress" || tool.status == "running"
    val isFailed = tool.status == "failed" || tool.status == "error"

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CodeColors.Surface,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isFailed -> CodeColors.Danger.copy(alpha = 0.5f)
                isRunning -> CodeColors.Accent.copy(alpha = 0.5f)
                else -> CodeColors.Border
            }
        )
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = CodeColors.Accent
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = when {
                            isFailed -> CodeColors.Danger
                            else -> CodeColors.Accent
                        },
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tool.title.ifBlank { tool.name },
                        color = CodeColors.TextPrimary,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (tool.name.isNotBlank() && tool.title != tool.name) {
                        Text(
                            text = tool.name,
                            color = CodeColors.TextMuted,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isDiff) {
                    Spacer(Modifier.width(6.dp))
                    DiffPill(added = diffStats.added, deleted = diffStats.deleted)
                } else if (isVerify && !isRunning) {
                    Spacer(Modifier.width(6.dp))
                    StatusBadge(
                        text = if (isFailed) "FAIL" else "PASS",
                        color = if (isFailed) CodeColors.Danger else CodeColors.Success,
                        bg = if (isFailed) CodeColors.DangerDim else CodeColors.SuccessDim
                    )
                }

                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = CodeColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CodeColors.Bg.copy(alpha = 0.7f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (tool.rawInput.isNotBlank()) {
                        Text(
                            text = "INPUT",
                            color = CodeColors.TextMuted,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp
                        )
                        SelectionContainer {
                            Text(
                                text = tool.rawInput.take(1600),
                                color = CodeColors.TextSecondary,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    if (tool.rawOutput.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isDiff) "DIFF" else "OUTPUT",
                                color = CodeColors.TextMuted,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp
                            )
                            IconButton(
                                onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("output", tool.rawOutput))) } },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy output",
                                    tint = CodeColors.TextMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        if (isDiff) {
                            UnifiedDiffView(tool.rawOutput)
                        } else {
                            SelectionContainer {
                                Text(
                                    text = tool.rawOutput.take(3500),
                                    color = if (isFailed) CodeColors.Danger else CodeColors.TextPrimary,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UnifiedDiffView(diffText: String) {
    val lines = remember(diffText) { diffText.lines().take(240) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CodeColors.Bg)
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 6.dp)
    ) {
        lines.forEach { line ->
            val (bg, fg) = when {
                line.startsWith("+++") || line.startsWith("---") ->
                    Color.Transparent to CodeColors.TextMuted
                line.startsWith("@@") ->
                    CodeColors.AccentDim.copy(alpha = 0.45f) to CodeColors.Accent
                line.startsWith("+") ->
                    CodeColors.SuccessDim.copy(alpha = 0.75f) to CodeColors.Success
                line.startsWith("-") ->
                    CodeColors.DangerDim.copy(alpha = 0.75f) to CodeColors.Danger
                else ->
                    Color.Transparent to CodeColors.TextSecondary
            }
            Text(
                text = line.ifEmpty { " " },
                color = fg,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                lineHeight = 15.5.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bg)
                    .padding(horizontal = 8.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
fun DiffPill(added: Int, deleted: Int) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(CodeColors.SurfaceElevated)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (added > 0) {
            Text(
                text = "+$added",
                color = CodeColors.Success,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (deleted > 0) {
            Text(
                text = "-$deleted",
                color = CodeColors.Danger,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun StatusBadge(text: String, color: Color, bg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun PlanChecklistCard(plan: List<PlanEntry>) {
    if (plan.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CodeColors.Surface,
        border = BorderStroke(1.dp, CodeColors.Border)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = "EXECUTION PLAN",
                color = CodeColors.TextMuted,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp
            )
            plan.forEach { entry ->
                val done = entry.status == "completed" || entry.status == "done"
                val active = entry.status == "in_progress"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = when {
                            done -> CodeColors.Success
                            active -> CodeColors.Accent
                            else -> CodeColors.TextMuted
                        },
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = entry.content,
                        color = if (done) CodeColors.TextMuted else CodeColors.TextPrimary,
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionOrAskCard(
    perm: PermissionRequest,
    onResolve: (optionId: String, autoApprove: Boolean) -> Unit
) {
    val isQuestion = perm.toolName.equals("ask_user", ignoreCase = true)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = CodeColors.SurfaceElevated,
        border = BorderStroke(1.dp, if (isQuestion) CodeColors.Accent else CodeColors.Warning)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isQuestion) Icons.Rounded.AutoAwesome else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (isQuestion) CodeColors.Accent else CodeColors.Warning,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = perm.toolTitle.ifBlank { if (isQuestion) "Question from Agent" else "Tool Permission Required" },
                    color = CodeColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
            }
            if (perm.toolDetail.isNotBlank()) {
                Text(
                    text = perm.toolDetail,
                    color = CodeColors.TextSecondary,
                    fontFamily = if (isQuestion) null else JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                perm.options.forEach { opt ->
                    val isReject = opt.kind.contains("reject", ignoreCase = true) ||
                        opt.optionId.contains("deny", ignoreCase = true) ||
                        opt.optionId.contains("reject", ignoreCase = true)
                    val isAlways = opt.optionId.contains("always", ignoreCase = true)
                    if (isReject) {
                        OutlinedButton(
                            onClick = { onResolve(opt.optionId, false) },
                            border = BorderStroke(1.dp, CodeColors.Danger.copy(alpha = 0.6f))
                        ) {
                            Text(opt.name, color = CodeColors.Danger, fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = { onResolve(opt.optionId, isAlways) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isAlways) CodeColors.Success else CodeColors.Accent,
                                contentColor = CodeColors.Bg
                            )
                        ) {
                            Text(opt.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FloatingGoalPill(
    goal: GoalSummaryData,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onOpenInspector: () -> Unit
) {
    val active = goal.status == "running" || goal.status == "waiting_quota"
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenInspector),
        shape = RoundedCornerShape(10.dp),
        color = CodeColors.SurfaceElevated,
        border = BorderStroke(1.dp, if (active) CodeColors.Accent.copy(alpha = 0.6f) else CodeColors.Border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Flag,
                contentDescription = null,
                tint = if (active) CodeColors.Accent else CodeColors.Success,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = goal.objective,
                    color = CodeColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${goal.status} · turn ${goal.turnsUsed}/${goal.maxTurns}",
                    color = CodeColors.TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp
                )
            }
            if (active) {
                IconButton(onClick = onStop, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Stop, contentDescription = "Stop goal", tint = CodeColors.Danger, modifier = Modifier.size(17.dp))
                }
            } else if (goal.status == "paused" || goal.status == "stopped") {
                IconButton(onClick = onResume, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume goal", tint = CodeColors.Success, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
fun MarkdownTextBlock(text: String) {
    val segments = remember(text) { splitMarkdownCodeBlocks(text) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { seg ->
            if (!seg.isCode) {
                if (seg.content.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            text = seg.content.trim(),
                            color = CodeColors.TextPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.5.sp
                        )
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = CodeColors.Bg,
                    border = BorderStroke(1.dp, CodeColors.Border)
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CodeColors.SurfaceMuted)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = seg.language.ifBlank { "code" },
                                color = CodeColors.TextMuted,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp
                            )
                            IconButton(
                                onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", seg.content))) } },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy code",
                                    tint = CodeColors.TextMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                        if (seg.language.equals("diff", ignoreCase = true)) {
                            UnifiedDiffView(seg.content)
                        } else {
                            SelectionContainer {
                                Text(
                                    text = seg.content,
                                    color = CodeColors.TextPrimary,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.5.sp,
                                    modifier = Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class TextSegment(val isCode: Boolean, val language: String, val content: String)

private fun splitMarkdownCodeBlocks(raw: String): List<TextSegment> {
    val result = mutableListOf<TextSegment>()
    val lines = raw.lines()
    val buf = StringBuilder()
    var inCode = false
    var lang = ""
    for (line in lines) {
        if (line.trimStart().startsWith("```")) {
            if (!inCode) {
                if (buf.isNotEmpty()) {
                    result.add(TextSegment(false, "", buf.toString()))
                    buf.clear()
                }
                inCode = true
                lang = line.trimStart().removePrefix("```").trim()
            } else {
                result.add(TextSegment(true, lang, buf.toString().trimEnd('\n')))
                buf.clear()
                inCode = false
                lang = ""
            }
        } else {
            buf.append(line).append('\n')
        }
    }
    if (buf.isNotEmpty()) {
        result.add(TextSegment(inCode, lang, buf.toString().trimEnd('\n')))
    }
    return result
}

private data class DiffStats(val hasDiff: Boolean, val added: Int, val deleted: Int)

private fun computeDiffStats(output: String): DiffStats {
    if (output.isBlank()) return DiffStats(false, 0, 0)
    var sawHunk = false
    var added = 0
    var deleted = 0
    for (line in output.lines()) {
        when {
            line.startsWith("@@") || line.startsWith("--- ") || line.startsWith("+++ ") -> sawHunk = true
            line.startsWith("+") && !line.startsWith("+++") -> added++
            line.startsWith("-") && !line.startsWith("---") -> deleted++
        }
    }
    val hasDiff = sawHunk && (added > 0 || deleted > 0)
    return DiffStats(hasDiff, added, deleted)
}

private fun toolIconFor(name: String, kind: String): ImageVector {
    val k = "$name $kind".lowercase()
    return when {
        k.contains("bash") || k.contains("shell") || k.contains("exec") || k.contains("run") -> Icons.Rounded.Terminal
        k.contains("edit") || k.contains("write") || k.contains("patch") -> Icons.Rounded.Edit
        k.contains("read") || k.contains("file") || k.contains("list") -> Icons.Rounded.Description
        k.contains("grep") || k.contains("search") || k.contains("glob") || k.contains("find") -> Icons.Rounded.Search
        k.contains("web") || k.contains("fetch") || k.contains("http") -> Icons.Rounded.Language
        k.contains("memory") || k.contains("agent") || k.contains("subagent") -> Icons.Rounded.Memory
        else -> Icons.Rounded.Build
    }
}
