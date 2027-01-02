package com.sevensins.code.ui.chat

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AttachmentItem
import com.sevensins.code.data.GoalSummaryData
import com.sevensins.code.data.PendingSkillProposal
import com.sevensins.code.data.PermissionRequest
import com.sevensins.code.data.PlanEntry
import com.sevensins.code.data.ToolCallState
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalCodeFontFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.expressivePanelBorder
import kotlinx.coroutines.launch

/**
 * Neutral tonal user message bubble — displays attached images, videos, and files above the text
 * so sent media remains visible and previewable across restarts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserMessageBubble(
    text: String,
    attachments: List<AttachmentItem> = emptyList(),
    chatFontSizeSp: Float = 15f,
    retryKey: Any = Unit,
    onAttachmentClick: ((AttachmentItem) -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp, 18.dp, 5.dp, 18.dp)
    val visuals = remember(attachments) { attachments.filter { it.isVisualMedia } }
    val files = remember(attachments) { attachments.filterNot { it.isVisualMedia } }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val bubbleMax = minOf(560.dp, maxWidth * 0.88f)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (visuals.isNotEmpty()) {
                if (visuals.size == 1) {
                    val item = visuals.first()
                    AttachmentThumbnailTile(
                        attachment = item,
                        modifier = Modifier
                            .width(minOf(228.dp, bubbleMax))
                            .height(172.dp),
                        cornerRadius = 18.dp,
                        retryKey = retryKey,
                        onClick = { onAttachmentClick?.invoke(item) }
                    )
                } else {
                    FlowRow(
                        modifier = Modifier.widthIn(max = bubbleMax),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        maxItemsInEachRow = 3
                    ) {
                        visuals.forEach { item ->
                            AttachmentThumbnailTile(
                                attachment = item,
                                modifier = Modifier.size(106.dp),
                                cornerRadius = 14.dp,
                                retryKey = retryKey,
                                onClick = { onAttachmentClick?.invoke(item) }
                            )
                        }
                    }
                }
            }

            if (files.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.widthIn(max = bubbleMax),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    files.forEach { item ->
                        AttachmentFilePill(
                            attachment = item,
                            onClick = { onAttachmentClick?.invoke(item) }
                        )
                    }
                }
            }

            if (text.isNotBlank()) {
                Surface(
                    color = scheme.surfaceContainerHigh,
                    contentColor = scheme.onSurface,
                    shape = shape,
                    modifier = Modifier.widthIn(max = bubbleMax)
                ) {
                    SelectionContainer {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = chatFontSizeSp.sp,
                                lineHeight = (chatFontSizeSp * 1.42f).sp
                            ),
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Quiet collapsible reasoning block inspired by clean agent transcripts:
 * muted sparkles + "Thoughts ⌄" on the left, compact metrics on the right,
 * and a hairline vertical rail beside the italic body when expanded.
 */
@Composable
fun ThinkingAccordionCard(
    thought: String,
    streaming: Boolean
) {
    if (thought.isBlank()) return
    val scheme = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    LaunchedEffect(streaming) {
        if (streaming) {
            while (true) {
                delay(1000)
                elapsedSec++
            }
        }
    }
    val approxTokens = remember(thought) { (thought.trim().length / 4).coerceAtLeast(1) }
    val tokenLabel = remember(approxTokens) {
        if (approxTokens >= 1000) "~%.1fk tokens".format(approxTokens / 1000f)
        else "~$approxTokens tokens"
    }
    val metricsText = buildString {
        if (elapsedSec > 0) append("${elapsedSec}s · ")
        append(tokenLabel)
    }
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(0.75f, 500f),
        label = "thinkingChevron"
    )
    val guideColor = scheme.outlineVariant.copy(alpha = 0.55f)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 34.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 4.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = if (streaming) scheme.primary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(Modifier.width(9.dp))
            ChatShimmerText(
                text = if (streaming) "Thinking" else "Thoughts",
                running = streaming,
                style = MaterialTheme.typography.bodyMedium,
                color = if (streaming) scheme.onSurface else scheme.onSurfaceVariant,
                highlight = scheme.primary
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(17.dp)
                    .graphicsLayer { rotationZ = rotation }
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = metricsText,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(0.8f, 450f)) + fadeIn(tween(180)),
            exit = shrinkVertically(spring(0.9f, 600f)) + fadeOut(tween(120))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 8.dp)
                    .drawBehind {
                        drawRoundRect(
                            guideColor,
                            size = Size(1.5.dp.toPx(), size.height),
                            cornerRadius = CornerRadius(1.dp.toPx())
                        )
                    }
                    .padding(start = 13.dp)
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                SelectionContainer {
                    Text(
                        // Providers send summary headings as adjacent bold runs.
                        text = thought.replace("****", "\n").replace("**", "").trim(),
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = scheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }
}

/**
 * Grouped agent activity feed:
 * - While tools are actively running, a single quiet monochrome summary card with
 *   a M3 Expressive wavy/flat progress bar highlights live execution (expandable to inspect).
 * - Consecutive read-only explore calls fold into one clean inline row without boxes.
 * - Test commands track VerificationEvidence (PASS / FAIL / STALE).
 */
@Composable
fun ToolExecutionTimeline(
    tools: List<ToolCallState>,
    onOpenFile: ((String) -> Unit)? = null
) {
    if (tools.isEmpty()) return
    val runningTools = remember(tools) { tools.filter { it.status == "in_progress" || it.status == "running" } }
    val doneTools = remember(tools) { tools.filterNot { it.status == "in_progress" || it.status == "running" } }
    val slots = remember(tools) { AgentActivityFormatter.groupTools(tools) }
    val evidence = remember(tools) { AgentActivityFormatter.collectVerificationEvidence(tools) }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (runningTools.isNotEmpty()) {
            RunningToolsSummaryCard(
                runningTools = runningTools,
                doneCount = doneTools.size,
                onOpenFile = onOpenFile
            )
            // Keep already-finished items above/below visible cleanly if any finished before current batch
            val doneSlots = remember(doneTools) { AgentActivityFormatter.groupTools(doneTools) }
            doneSlots.forEach { slot ->
                when (slot) {
                    is ToolTimelineSlot.ExploreGroup -> ExploreGroupInlineRow(slot, onOpenFile)
                    is ToolTimelineSlot.Single -> ToolCallInlineItem(slot.tool, onOpenFile)
                }
            }
        } else {
            slots.forEach { slot ->
                when (slot) {
                    is ToolTimelineSlot.ExploreGroup -> ExploreGroupInlineRow(slot, onOpenFile)
                    is ToolTimelineSlot.Single -> ToolCallInlineItem(slot.tool, onOpenFile)
                }
            }
        }
        if (evidence.isNotEmpty()) {
            VerificationEvidenceStrip(evidence)
        }
    }
}

@Composable
private fun RunningToolsSummaryCard(
    runningTools: List<ToolCallState>,
    doneCount: Int,
    onOpenFile: ((String) -> Unit)?
) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val latest = runningTools.last()
    val latestPres = remember(latest) { AgentActivityFormatter.present(latest) }
    val tone = toneFor(latest.name, latestPres.kind)
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(0.75f, 500f),
        label = "runningToolsChevron"
    )
    val totalCount = doneCount + runningTools.size
    val progressFrac = if (totalCount > 1 && doneCount > 0) {
        (doneCount.toFloat() / totalCount.toFloat()).coerceIn(0.12f, 0.92f)
    } else {
        null
    }
    val headline = if (runningTools.size == 1) latestPres.activeTitle else "Running tools…"
    val subline = buildString {
        if (doneCount > 0) append("$doneCount done · ")
        append("${runningTools.size} running")
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(scheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = tone.icon,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    ChatShimmerText(
                        text = headline,
                        running = true,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = scheme.onSurface,
                        highlight = scheme.primary
                    )
                    Text(
                        text = subline,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = rotation }
                )
            }
            AppLinearProgressIndicator(
                progress = progressFrac,
                color = scheme.primary,
                trackColor = scheme.outlineVariant.copy(alpha = 0.35f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 11.dp)
            )
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(0.8f, 450f)) + fadeIn(tween(180)),
                exit = shrinkVertically(spring(0.9f, 600f)) + fadeOut(tween(120))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.3f))
                    Spacer(Modifier.height(2.dp))
                    runningTools.forEach { t ->
                        ToolCallInlineItem(t, onOpenFile)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreGroupInlineRow(
    group: ToolTimelineSlot.ExploreGroup,
    onOpenFile: ((String) -> Unit)?
) {
    var expanded by remember(group.key) { mutableStateOf(false) }
    val activeTool = group.tools.lastOrNull { it.status == "in_progress" || it.status == "running" }
    val isRunning = activeTool != null
    val failedCount = group.tools.count { it.status == "failed" || it.status == "error" }
    val summary = remember(group.tools) { AgentActivityFormatter.exploreSummary(group.tools) }
    val focusTitle = if (activeTool != null) AgentActivityFormatter.present(activeTool).activeTitle else summary
    val detail = buildList {
        if (isRunning) add(summary)
        if (failedCount > 0) add("$failedCount failed")
    }.joinToString(" · ").ifBlank { null }

    InlineActivityRow(
        tone = activeTool?.let { toneFor(it.name, AgentActivityFormatter.present(it).kind) } ?: ActivityTone.SEARCH,
        title = focusTitle,
        detail = detail,
        count = group.tools.size,
        running = isRunning,
        failed = failedCount == group.tools.size,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        contentIndent = 30.dp
    ) {
        group.tools.forEach { ToolCallInlineItem(it, onOpenFile) }
    }
}

@Composable
private fun VerificationEvidenceStrip(checks: List<VerificationSummary>) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        checks.forEach { check ->
            val (badgeText, fg, bg) = when (check.status) {
                VerifyCheckStatus.PASSED -> Triple("VERIFIED", statusColors.success, statusColors.success.copy(alpha = 0.14f))
                VerifyCheckStatus.FAILED -> Triple("FAILED", scheme.error, scheme.errorContainer)
                VerifyCheckStatus.STALE -> Triple("STALE", statusColors.warning, statusColors.warning.copy(alpha = 0.16f))
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = scheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Verified, null, tint = fg, modifier = Modifier.size(16.dp))
                    Text(
                        text = check.command,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    StatusBadge(badgeText, fg, bg)
                }
            }
        }
    }
}

@Composable
private fun InlineActivityRow(
    tone: ActivityTone,
    title: String,
    detail: String? = null,
    detailMono: Boolean = false,
    count: Int? = null,
    running: Boolean = false,
    failed: Boolean = false,
    expanded: Boolean,
    onToggle: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    contentIndent: Dp = 26.dp,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val turn by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(0.75f, 500f),
        label = "actTurn"
    )
    val breathe = if (running) {
        val pulse by rememberInfiniteTransition(label = "inlineIcon").animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
            label = "inlineIconPulse"
        )
        pulse
    } else 1f
    val iconTint = when {
        failed -> scheme.error
        running -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    val guideColor = scheme.outlineVariant.copy(alpha = 0.55f)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 34.dp)
                .clip(RoundedCornerShape(10.dp))
                .then(if (content != null) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(horizontal = 4.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(
                imageVector = if (failed) Icons.Rounded.ErrorOutline else tone.icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { alpha = breathe }
            )
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                ChatShimmerText(
                    text = title,
                    running = running,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = when {
                        failed -> scheme.error
                        running -> scheme.onSurfaceVariant
                        else -> scheme.onSurface
                    },
                    highlight = scheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                )
                val extra = detail?.trim()?.takeIf { it.isNotEmpty() && !title.contains(it.take(16)) }
                if (extra != null) {
                    Text(
                        text = extra,
                        style = MaterialTheme.typography.bodySmall.let {
                            if (detailMono) it.copy(fontFamily = JetBrainsMonoFamily) else it
                        },
                        color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
            if (count != null && count > 1) {
                Text(
                    text = "$count",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
            trailing?.invoke()
            if (content != null) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(17.dp).graphicsLayer { rotationZ = turn }
                )
            }
        }
        if (content != null) {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(0.8f, 450f)) + fadeIn(tween(180)),
                exit = shrinkVertically(spring(0.9f, 600f)) + fadeOut(tween(120))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 4.dp, top = 2.dp, bottom = 6.dp)
                        .drawBehind {
                            drawRoundRect(
                                guideColor,
                                size = Size(1.5.dp.toPx(), size.height),
                                cornerRadius = CornerRadius(1.dp.toPx())
                            )
                        }
                        .padding(start = (contentIndent - 11.dp).coerceAtLeast(12.dp)),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
private fun ToolCallInlineItem(
    tool: ToolCallState,
    onOpenFile: ((String) -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val pres = remember(tool) { AgentActivityFormatter.present(tool) }
    val diffStats = remember(tool.rawOutput) { computeDiffStats(tool.rawOutput) }
    val isDiff = diffStats.hasDiff
    val isRunning = tool.status == "in_progress" || tool.status == "running"
    val isFailed = tool.status == "failed" || tool.status == "error"
    val isVerify = pres.kind == ToolActivityKind.VERIFY
    val isEdit = pres.kind == ToolActivityKind.EDIT
    // Command reports (/doctor, /cost) are the answer, so they start open.
    val isReport = tool.kind == "report"
    // Running work stays open so the command or arguments are visible; a tap overrides.
    var userChoice by remember(tool.toolCallId) { mutableStateOf<Boolean?>(null) }
    val hasBody = tool.rawInput.isNotBlank() || tool.rawOutput.isNotBlank()
    val expanded = userChoice ?: (isDiff || isFailed || isReport || isRunning)
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    InlineActivityRow(
        tone = if (tool.status == "cancelled") ActivityTone.STOPPED else toneFor(tool.name, pres.kind),
        title = if (isRunning) pres.activeTitle else pres.title,
        detail = pres.detail,
        detailMono = pres.kind == ToolActivityKind.COMMAND || pres.kind == ToolActivityKind.EDIT || pres.kind == ToolActivityKind.READ,
        running = isRunning,
        failed = isFailed,
        expanded = expanded,
        onToggle = { userChoice = !expanded },
        trailing = {
            if (isDiff) {
                DiffPill(added = diffStats.added, deleted = diffStats.deleted)
            } else if (isVerify && !isRunning) {
                StatusBadge(
                    text = if (isFailed) "FAIL" else "PASS",
                    color = if (isFailed) scheme.error else statusColors.success,
                    bg = if (isFailed) scheme.errorContainer else statusColors.success.copy(alpha = 0.16f)
                )
            } else if (isEdit && pres.filePath != null && onOpenFile != null && !isRunning) {
                Surface(
                    onClick = { onOpenFile(pres.filePath) },
                    shape = RoundedCornerShape(50),
                    color = scheme.primaryContainer
                ) {
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    ) {
        if (isRunning) {
            AppLinearProgressIndicator(
                color = scheme.primary,
                trackColor = scheme.outlineVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            )
        }
        if (hasBody) Surface(
            color = scheme.surfaceContainerLowest,
            shape = RoundedCornerShape(16.dp),
            border = expressivePanelBorder(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (tool.rawInput.isNotBlank()) {
                    Text(
                        text = "INPUT",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Text(
                            text = tool.rawInput.take(1600),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
                if (isReport || tool.kind == "compaction") {
                    MarkdownTextBlock(tool.rawOutput, chatFontSizeSp = 13.5f, codeFontSizeSp = 11.5f)
                } else if (tool.rawOutput.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isDiff) "DIFF" else "OUTPUT",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                        IconButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("output", tool.rawOutput)))
                                }
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy output",
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    if (isDiff) {
                        UnifiedDiffView(tool.rawOutput)
                    } else {
                        SelectionContainer {
                            Text(
                                text = tool.rawOutput.take(3500),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = if (isFailed) scheme.error else scheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UnifiedDiffView(diffText: String) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val lines = remember(diffText) { diffText.lines().take(240) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.surfaceContainerLowest)
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 6.dp)
    ) {
        lines.forEach { line ->
            val (bg, fg) = when {
                line.startsWith("+++") || line.startsWith("---") ->
                    Color.Transparent to scheme.onSurfaceVariant
                line.startsWith("@@") ->
                    scheme.primaryContainer.copy(alpha = 0.4f) to scheme.primary
                line.startsWith("+") ->
                    statusColors.success.copy(alpha = 0.14f) to statusColors.success
                line.startsWith("-") ->
                    scheme.error.copy(alpha = 0.14f) to scheme.error
                else ->
                    Color.Transparent to scheme.onSurfaceVariant
            }
            Text(
                text = line.ifEmpty { " " },
                color = fg,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                lineHeight = 16.sp,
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
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (added > 0) {
            Text(
                text = "+$added",
                color = statusColors.success,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (deleted > 0) {
            Text(
                text = "-$deleted",
                color = scheme.error,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun StatusBadge(text: String, color: Color, bg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp)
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
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = scheme.surfaceContainer,
        border = expressivePanelBorder()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Execution plan",
                style = MaterialTheme.typography.labelLarge,
                color = scheme.primary
            )
            plan.forEach { entry ->
                val done = entry.status == "completed" || entry.status == "done"
                val active = entry.status == "in_progress"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = when {
                            done -> statusColors.success
                            active -> scheme.primary
                            else -> scheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = entry.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (done) scheme.onSurfaceVariant else scheme.onSurface
                    )
                }
            }
        }
    }
}

private data class ParsedPermissionPreview(
    val categoryTitle: String,
    val subtitle: String,
    val primarySnippet: String,
    val rawPayload: String,
    val isDestructive: Boolean,
    val icon: ImageVector
)

private fun parsePermissionPreview(perm: PermissionRequest): ParsedPermissionPreview {
    val nameLow = perm.toolName.trim().lowercase()
    val isQuestion = nameLow == "ask_user"
    val rawDetail = perm.toolDetail.trim()
    val titleTrim = perm.toolTitle.trim()

    val jsonObj = runCatching {
        if (rawDetail.startsWith("{")) org.json.JSONObject(rawDetail) else null
    }.getOrNull()

    fun jsonStr(vararg keys: String): String? {
        for (k in keys) {
            val v = jsonObj?.optString(k, "")?.trim()
            if (!v.isNullOrEmpty() && v != "null") return v
        }
        return null
    }

    val extractedCmd = jsonStr("CommandLine", "command", "cmd", "script")
    val extractedPath = jsonStr("path", "file_path", "Path", "target")
    val extractedUrl = jsonStr("url", "Url")
    val extractedSummary = jsonStr("toolSummary", "description", "summary")

    val combinedCheck = "$nameLow $titleTrim ${extractedCmd.orEmpty()}".lowercase()
    val isDestructive = !isQuestion && (
        nameLow.contains("delete") ||
            combinedCheck.contains("rm -rf") ||
            combinedCheck.contains("rm -fr") ||
            combinedCheck.contains("reset --hard") ||
            combinedCheck.contains("push --force") ||
            combinedCheck.contains("mkfs") ||
            combinedCheck.contains("dd if=")
        )

    val (catTitle, icon) = when {
        isQuestion -> "Agent Question" to Icons.Rounded.AutoAwesome
        isDestructive -> "Destructive Action" to Icons.Rounded.WarningAmber
        nameLow in setOf("execute", "shell", "bash", "run_command", "shell_exec", "terminal", "android_shell") ||
            extractedCmd != null -> "Shell Command" to Icons.Rounded.Terminal
        nameLow.contains("edit") || nameLow.contains("write") || nameLow.contains("patch") || nameLow.contains("create") ->
            "File Modification" to Icons.Rounded.Edit
        nameLow.contains("web") || extractedUrl != null -> "Network Request" to Icons.Rounded.Language
        else -> "Permission Needed" to Icons.Rounded.Shield
    }

    val primarySnippet = when {
        isQuestion -> rawDetail.ifBlank { titleTrim }
        !extractedCmd.isNullOrBlank() -> extractedCmd
        !extractedPath.isNullOrBlank() -> buildString {
            append(extractedPath)
            if (rawDetail.isNotBlank() && jsonObj == null) {
                append("\n")
                append(rawDetail)
            }
        }
        !extractedUrl.isNullOrBlank() -> extractedUrl
        rawDetail.isNotBlank() -> rawDetail
        else -> titleTrim
    }

    // Avoid duplicating a huge shell command in both the header and the code box.
    val subtitle = when {
        isQuestion -> titleTrim.ifBlank { "Choose how to proceed" }
        !extractedSummary.isNullOrBlank() -> extractedSummary
        titleTrim.isNotBlank() && titleTrim != primarySnippet && titleTrim.length <= 96 && !titleTrim.contains('\n') -> titleTrim
        !extractedPath.isNullOrBlank() -> extractedPath.substringAfterLast('/').ifBlank { extractedPath }
        perm.toolName.isNotBlank() -> perm.toolName
        else -> "Review before allowing"
    }

    return ParsedPermissionPreview(
        categoryTitle = catTitle,
        subtitle = subtitle,
        primarySnippet = primarySnippet,
        rawPayload = rawDetail,
        isDestructive = isDestructive,
        icon = icon
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionOrAskCard(
    perm: PermissionRequest,
    queueCount: Int = 1,
    onResolve: (optionId: String, autoApprove: Boolean) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val isQuestion = perm.toolName.equals("ask_user", ignoreCase = true)
    val preview = remember(perm.rpcId, perm.toolTitle, perm.toolDetail, perm.toolName) {
        parsePermissionPreview(perm)
    }
    var showRawJson by remember(perm.rpcId) { mutableStateOf(false) }
    val hasDistinctRaw = remember(preview) {
        !isQuestion &&
            preview.rawPayload.isNotBlank() &&
            preview.rawPayload != preview.primarySnippet
    }

    val accent = when {
        isQuestion -> scheme.primary
        preview.isDestructive -> scheme.error
        else -> statusColors.warning
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp),
        shape = RoundedCornerShape(22.dp),
        color = scheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.48f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Compact pinned header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(accent.copy(alpha = 0.09f))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = preview.icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = preview.categoryTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (queueCount > 1) {
                            Surface(
                                shape = CircleShape,
                                color = accent.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = "1/$queueCount",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = preview.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (hasDistinctRaw) {
                    Surface(
                        onClick = { showRawJson = !showRawJson },
                        shape = CircleShape,
                        color = if (showRawJson) scheme.primaryContainer else scheme.surfaceContainerHighest
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = if (showRawJson) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (showRawJson) "Cmd" else "JSON",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (showRawJson) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (preview.primarySnippet.isNotBlank()) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                val textToCopy = if (showRawJson) preview.rawPayload else preview.primarySnippet
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("permission", textToCopy)))
                            }
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy details",
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            // Strictly bounded scrollable body so long commands NEVER push buttons off-screen
            val bodyText = if (showRawJson && hasDistinctRaw) preview.rawPayload else preview.primarySnippet
            if (bodyText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = scheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .heightIn(min = 38.dp, max = 165.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = bodyText,
                                style = if (isQuestion) {
                                    MaterialTheme.typography.bodyMedium
                                } else {
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = LocalCodeFontFamily.current,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
                                },
                                color = if (isQuestion) scheme.onSurface else scheme.onSurface.copy(alpha = 0.92f)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.35f))

            // Always-visible pinned action footer
            val optionsToRender = perm.options.ifEmpty {
                listOf(
                    com.sevensins.code.data.PermissionOption("allow_once", "Allow", "allow_once"),
                    com.sevensins.code.data.PermissionOption("deny", "Deny", "reject_once")
                )
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                optionsToRender.forEach { opt ->
                    val isReject = opt.kind.contains("reject", ignoreCase = true) ||
                        opt.optionId.contains("deny", ignoreCase = true) ||
                        opt.optionId.contains("reject", ignoreCase = true) ||
                        opt.optionId.contains("cancel", ignoreCase = true)
                    val isAlways = opt.kind.contains("always", ignoreCase = true) ||
                        opt.optionId.contains("always", ignoreCase = true)
                    if (isReject) {
                        OutlinedButton(
                            onClick = { onResolve(opt.optionId, false) },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.55f)),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.error, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(opt.name, color = scheme.error, style = MaterialTheme.typography.labelLarge)
                        }
                    } else {
                        Button(
                            onClick = { onResolve(opt.optionId, isAlways) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isAlways) scheme.primaryContainer else scheme.primary,
                                contentColor = if (isAlways) scheme.onPrimaryContainer else scheme.onPrimary
                            ),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 15.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = if (isAlways) Icons.Rounded.DoneAll else Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(opt.name, style = MaterialTheme.typography.labelLarge)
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
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val active = goal.status == "running" || goal.status == "waiting_quota"
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onOpenInspector),
        shape = RoundedCornerShape(20.dp),
        color = scheme.surfaceContainerHigh,
        border = expressivePanelBorder()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Flag,
                contentDescription = null,
                tint = if (active) scheme.primary else statusColors.success,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = goal.objective,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${goal.status} · turn ${goal.turnsUsed}/${goal.maxTurns}",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant
                )
            }
            if (active) {
                IconButton(onClick = onStop, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Stop, contentDescription = "Stop goal", tint = scheme.error, modifier = Modifier.size(18.dp))
                }
            } else if (goal.status == "paused" || goal.status == "stopped") {
                IconButton(onClick = onResume, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume goal", tint = statusColors.success, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun LearnedSkillApprovalCard(
    proposal: PendingSkillProposal,
    onAdd: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var showPreview by remember(proposal.id) { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "New skill has learned",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.primary,
                    modifier = Modifier.weight(1f)
                )
                if (proposal.profileName.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = scheme.primaryContainer
                    ) {
                        Text(
                            text = proposal.profileName,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Text(
                text = proposal.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface
            )

            if (proposal.description.isNotBlank()) {
                Text(
                    text = proposal.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }

            if (proposal.content.isNotBlank()) {
                Text(
                    text = if (showPreview) "Hide details" else "View skill instructions",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.primary,
                    modifier = Modifier.clickable { showPreview = !showPreview }
                )
                if (showPreview) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = proposal.content,
                            fontFamily = LocalCodeFontFamily.current,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = scheme.onSurface,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Dismiss")
                }
                Button(
                    onClick = onAdd,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Add")
                }
            }
        }
    }
}

@Composable
fun MarkdownTextBlock(
    text: String,
    chatFontSizeSp: Float = 15f,
    codeFontSizeSp: Float = 12f
) {
    val scheme = MaterialTheme.colorScheme
    val codeFont = LocalCodeFontFamily.current
    val bodyStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = chatFontSizeSp.sp,
        lineHeight = (chatFontSizeSp * 1.45f).sp
    )
    val blockBorder = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f))
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    SelectionContainer {
                        Text(
                            text = parseInlineMarkdown(block.text, scheme.primary, scheme.surfaceContainerHigh, codeFont),
                            style = style,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                    }
                }
                is MdBlock.Paragraph -> {
                    SelectionContainer {
                        Text(
                            text = parseInlineMarkdown(block.text, scheme.primary, scheme.surfaceContainerHigh, codeFont),
                            style = bodyStyle,
                            color = scheme.onSurface
                        )
                    }
                }
                is MdBlock.Quote -> {
                    val railColor = scheme.primary.copy(alpha = 0.6f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp)
                            .drawBehind {
                                drawRoundRect(railColor, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(2.dp.toPx()))
                            }
                            .padding(start = 12.dp, top = 2.dp, bottom = 2.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = parseInlineMarkdown(block.text, scheme.primary, scheme.surfaceContainerHigh, codeFont),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = (chatFontSizeSp - 1f).coerceAtLeast(12f).sp,
                                    lineHeight = ((chatFontSizeSp - 1f).coerceAtLeast(12f) * 1.42f).sp
                                ),
                                fontStyle = FontStyle.Italic,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                }
                is MdBlock.ListBlock -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (item.indentLevel * 16).dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = item.marker,
                                    style = bodyStyle,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.primary
                                )
                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = parseInlineMarkdown(item.text, scheme.primary, scheme.surfaceContainerHigh, codeFont),
                                        style = bodyStyle,
                                        color = scheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
                is MdBlock.Table -> {
                    val colCount = maxOf(
                        block.headers.size,
                        block.rows.maxOfOrNull { it.size } ?: 0
                    ).coerceAtLeast(1)
                    val rawWidths = remember(block) {
                        List(colCount) { col ->
                            val headerLen = stripMarkdownInline(block.headers.getOrElse(col) { "" }).length
                            val bodyMax = block.rows.maxOfOrNull { r ->
                                stripMarkdownInline(r.getOrElse(col) { "" }).length
                            } ?: 0
                            val chars = maxOf(headerLen, bodyMax).coerceAtLeast(4)
                            ((chars * 8.2f) + 28f).coerceIn(72f, 220f)
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = scheme.surfaceContainerLow,
                        border = blockBorder
                    ) {
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val totalRaw = rawWidths.sum()
                            val availDp = maxWidth.value.coerceAtLeast(1f)
                            val colWidths = if (totalRaw < availDp) {
                                val scale = availDp / totalRaw
                                rawWidths.map { (it * scale).dp }
                            } else {
                                rawWidths.map { it.dp }
                            }
                            val dividerColor = scheme.outlineVariant.copy(alpha = 0.42f)

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Row(modifier = Modifier.background(scheme.surfaceContainerHigh)) {
                                    for (c in 0 until colCount) {
                                        val cell = block.headers.getOrElse(c) { "" }
                                        val align = block.alignments.getOrElse(c) { TextAlign.Start }
                                        Text(
                                            text = parseInlineMarkdown(cell, scheme.primary, scheme.surfaceContainerHighest, codeFont),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = align,
                                            color = scheme.onSurface,
                                            modifier = Modifier
                                                .width(colWidths[c])
                                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                                HorizontalDivider(thickness = 0.75.dp, color = dividerColor)
                                block.rows.forEachIndexed { rIdx, row ->
                                    Row(
                                        modifier = Modifier.background(
                                            if (rIdx % 2 == 1) scheme.surfaceContainer.copy(alpha = 0.65f) else Color.Transparent
                                        )
                                    ) {
                                        for (c in 0 until colCount) {
                                            val cell = row.getOrElse(c) { "" }
                                            val align = block.alignments.getOrElse(c) { TextAlign.Start }
                                            Text(
                                                text = parseInlineMarkdown(cell, scheme.primary, scheme.surfaceContainerHigh, codeFont),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontSize = (chatFontSizeSp - 2f).coerceIn(11.5f, 15f).sp
                                                ),
                                                textAlign = align,
                                                color = scheme.onSurface,
                                                modifier = Modifier
                                                    .width(colWidths[c])
                                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                                            )
                                        }
                                    }
                                    if (rIdx < block.rows.lastIndex) {
                                        HorizontalDivider(thickness = 0.5.dp, color = dividerColor.copy(alpha = 0.55f))
                                    }
                                }
                            }
                        }
                    }
                }
                is MdBlock.Code -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = scheme.surfaceContainerLow,
                        border = blockBorder
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(scheme.surfaceContainerHigh)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" },
                                    fontFamily = codeFont,
                                    fontSize = 11.sp,
                                    color = scheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", block.content)))
                                        }
                                    },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy code",
                                        tint = scheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            HorizontalDivider(thickness = 0.75.dp, color = scheme.outlineVariant.copy(alpha = 0.35f))
                            if (block.language.equals("diff", ignoreCase = true)) {
                                UnifiedDiffView(block.content)
                            } else {
                                SelectionContainer {
                                    Text(
                                        text = block.content,
                                        color = scheme.onSurface,
                                        fontFamily = codeFont,
                                        fontSize = codeFontSizeSp.sp,
                                        lineHeight = (codeFontSizeSp * 1.48f).sp,
                                        modifier = Modifier
                                            .horizontalScroll(rememberScrollState())
                                            .padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class MdListItem(
    val marker: String,
    val text: String,
    val indentLevel: Int = 0
)

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class ListBlock(val items: List<MdListItem>) : MdBlock()
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
        val alignments: List<TextAlign> = emptyList()
    ) : MdBlock()
    data class Code(val language: String, val content: String) : MdBlock()
}

private fun stripMarkdownInline(s: String): String =
    s.replace("**", "").replace("`", "").replace("*", "").trim()

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val result = mutableListOf<MdBlock>()
    val lines = raw.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        // Code fence
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val buf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                buf.append(lines[i]).append('\n')
                i++
            }
            if (i < lines.size) i++
            result.add(MdBlock.Code(lang, buf.toString().trimEnd('\n')))
            continue
        }
        // Table
        if (trimmed.contains('|') && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)+\\|?$"))) {
            val headers = trimmed.trim('|').split('|').map { it.trim() }
            val alignments = lines[i + 1].trim().trim('|').split('|').map { col ->
                val t = col.trim()
                when {
                    t.startsWith(":") && t.endsWith(":") -> TextAlign.Center
                    t.endsWith(":") -> TextAlign.End
                    else -> TextAlign.Start
                }
            }
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                rows.add(lines[i].trim().trim('|').split('|').map { it.trim() })
                i++
            }
            result.add(MdBlock.Table(headers, rows, alignments))
            continue
        }
        // Heading
        val headingMatch = Regex("^(#{1,3})\\s+(.+)$").matchEntire(trimmed)
        if (headingMatch != null) {
            result.add(MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2]))
            i++
            continue
        }
        // Blockquote
        if (trimmed.startsWith(">")) {
            val qLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                qLines.add(lines[i].trim().removePrefix(">").trim())
                i++
            }
            result.add(MdBlock.Quote(qLines.joinToString("\n")))
            continue
        }
        // Ordered or unordered list (preserves explicit numbers & nested sub-bullet indentation)
        val ordRegex = Regex("^(\\d+)\\.\\s+(.+)$")
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || ordRegex.matches(trimmed)) {
            val items = mutableListOf<MdListItem>()
            while (i < lines.size) {
                val rawLine = lines[i]
                val t = rawLine.trim()
                val leadingSpaces = rawLine.takeWhile { it == ' ' || it == '\t' }
                    .sumOf { if (it == '\t') 4 else 1 }
                val indent = (leadingSpaces / 2).coerceIn(0, 3)
                val ordMatch = ordRegex.matchEntire(t)
                when {
                    ordMatch != null -> {
                        items.add(
                            MdListItem(
                                marker = "${ordMatch.groupValues[1]}.",
                                text = ordMatch.groupValues[2],
                                indentLevel = indent
                            )
                        )
                        i++
                    }
                    t.startsWith("- ") || t.startsWith("* ") -> {
                        items.add(
                            MdListItem(
                                marker = if (indent > 0) "◦" else "•",
                                text = t.drop(2).trim(),
                                indentLevel = indent
                            )
                        )
                        i++
                    }
                    else -> break
                }
            }
            result.add(MdBlock.ListBlock(items))
            continue
        }
        // Paragraph
        val pLines = mutableListOf<String>()
        while (i < lines.size) {
            val t = lines[i].trim()
            if (t.isEmpty() || t.startsWith("```") || t.startsWith("#") || t.startsWith(">") || t.startsWith("- ") || t.startsWith("* ") || ordRegex.matches(t)) {
                break
            }
            pLines.add(lines[i])
            i++
        }
        if (pLines.isNotEmpty()) {
            result.add(MdBlock.Paragraph(pLines.joinToString("\n")))
        } else {
            i++
        }
    }
    return result
}

private fun parseInlineMarkdown(
    text: String,
    accent: Color,
    codeBg: Color,
    codeFont: FontFamily = JetBrainsMonoFamily
): AnnotatedString = buildAnnotatedString {
    appendInlineMarkdown(text, accent, codeBg, codeFont, depth = 0)
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    accent: Color,
    codeBg: Color,
    codeFont: FontFamily,
    depth: Int
) {
    var i = 0
    val n = text.length
    while (i < n) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    val inner = text.substring(i + 2, end)
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        if (depth < 4) {
                            appendInlineMarkdown(inner, accent, codeBg, codeFont, depth + 1)
                        } else {
                            append(inner)
                        }
                    }
                    i = end + 2
                } else {
                    append("**"); i += 2
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = codeFont, background = codeBg, color = accent)) {
                        append(" ${text.substring(i + 1, end)} ")
                    }
                    i = end + 1
                } else {
                    append('`'); i++
                }
            }
            text[i] == '*' && (i + 1 < n && text[i + 1] != ' ') -> {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    val inner = text.substring(i + 1, end)
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        if (depth < 4) {
                            appendInlineMarkdown(inner, accent, codeBg, codeFont, depth + 1)
                        } else {
                            append(inner)
                        }
                    }
                    i = end + 1
                } else {
                    append('*'); i++
                }
            }
            text[i] == '[' -> {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < n && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium)) {
                            append(text.substring(i + 1, closeBracket))
                        }
                        i = closeParen + 1
                    } else {
                        append('['); i++
                    }
                } else {
                    append('['); i++
                }
            }
            else -> {
                append(text[i]); i++
            }
        }
    }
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
