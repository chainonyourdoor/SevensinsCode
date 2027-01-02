package com.sevensins.code.ui.chat

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AgyQuotaData
import com.sevensins.code.data.AttachmentItem
import com.sevensins.code.data.ChatDensity
import com.sevensins.code.data.ChatMessage
import com.sevensins.code.data.ConfigOptionGroup
import com.sevensins.code.data.ConfigOptionItem
import com.sevensins.code.data.EngineUiState
import com.sevensins.code.data.LiveStatusState
import com.sevensins.code.data.MessageRole
import com.sevensins.code.ui.settings.AgyQuotaBottomSheet
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.ExpressiveSegment
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.SettingsSegmentGap
import com.sevensins.code.ui.theme.composerPanelBorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    state: EngineUiState,
    hasProviders: Boolean,
    agyQuota: AgyQuotaData,
    containerName: String,
    chatDensity: ChatDensity,
    chatFontSizeSp: Float,
    codeFontSizeSp: Float,
    draftText: String,
    onDraftChange: (String) -> Unit,
    pendingAttachments: List<AttachmentItem>,
    attachmentUploading: Boolean = false,
    improvingPrompt: Boolean,
    voiceDraftText: String?,
    isVoiceListening: Boolean = false,
    onConsumeVoiceDraft: () -> Unit,
    onCheckAgyUsage: () -> Unit,
    onImprovePrompt: (draft: String, mode: String, onImproved: (String) -> Unit) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenRewind: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenFilePath: (String) -> Unit,
    onOpenWorkspaces: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenBuildTest: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProviders: () -> Unit,
    onPickImage: () -> Unit,
    onPickAttachment: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onReplaceAttachment: (id: String, editedBytes: ByteArray) -> Unit = { _, _ -> },
    onStartVoiceInput: () -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveAnswer: (String) -> Unit,
    onSendPrompt: (String) -> Unit,
    failedDraft: String?,
    onConsumeFailedDraft: () -> Unit,
    onCancelTurn: () -> Unit,
    onResolvePermission: (rpcId: String, optionId: String, autoApprove: Boolean) -> Unit,
    onApproveSkill: (String) -> Unit,
    onDismissSkill: (String) -> Unit,
    onSetConfigOption: (configId: String, value: String) -> Unit,
    onForkSession: () -> Unit,
    onStopGoal: () -> Unit,
    onResumeGoal: () -> Unit,
    onNewSession: () -> Unit,
    onReconnect: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val input = draftText
    var showModelSheet by remember { mutableStateOf(false) }
    var showHeaderMenu by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }
    var showThinkingMenu by remember { mutableStateOf(false) }
    var showPermissionMenu by remember { mutableStateOf(false) }
    var showCavemanMenu by remember { mutableStateOf(false) }
    var showSubagentDeck by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var showWebPreview by remember { mutableStateOf(false) }
    var showAgyQuotaSheet by remember { mutableStateOf(false) }
    var viewerTarget by remember { mutableStateOf<Pair<AttachmentItem, Boolean>?>(null) }
    var isComposerFocused by remember { mutableStateOf(false) }
    val composerFocusRequester = remember { FocusRequester() }
    var findOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()

    val imeVisible = WindowInsets.isImeVisible
    var wasImeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (wasImeVisible && !imeVisible && input.isEmpty() && pendingAttachments.isEmpty()) {
            delay(120L)
            focusManager.clearFocus()
        }
        wasImeVisible = imeVisible
    }

    BackHandler(enabled = findOpen) {
        findOpen = false
        findQuery = ""
    }

    LaunchedEffect(failedDraft) {
        if (!failedDraft.isNullOrBlank()) {
            onDraftChange(if (draftText.isBlank()) failedDraft else "$failedDraft\n$draftText")
            onConsumeFailedDraft()
        }
    }

    LaunchedEffect(voiceDraftText) {
        if (!voiceDraftText.isNullOrBlank()) {
            onDraftChange(if (draftText.isBlank()) voiceDraftText else "$draftText $voiceDraftText")
            onConsumeVoiceDraft()
        }
    }

    val modelGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "model" || it.category == "model" }
    }
    val isAgyModelActive = remember(modelGroup?.currentValue) {
        modelGroup?.currentValue?.startsWith("agy/") == true
    }
    val thoughtGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "thought_level" || it.id == "thinking" }
    }
    val modeGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "mode" }
    }
    val permGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "permission" || it.id == "permission_mode" }
    }
    val cavemanGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "caveman" }
    }

    val activeModelLabel = remember(modelGroup) {
        modelGroup?.options?.firstOrNull { it.value == modelGroup.currentValue }?.name
            ?: modelGroup?.currentValue?.takeIf { it.isNotBlank() }?.substringAfter('/')
            ?: "Add model"
    }
    val activeThoughtLabel = remember(thoughtGroup) {
        thoughtGroup?.options?.firstOrNull { it.value == thoughtGroup.currentValue }?.name
            ?: thoughtGroup?.currentValue?.replaceFirstChar { it.uppercase() }
            ?: "Medium"
    }
    val activeMode = modeGroup?.currentValue ?: "code"
    val activeModeLabel = when (activeMode) {
        "chat" -> "Chat"
        "plan" -> "Plan"
        else -> "Code"
    }
    val activePerm = permGroup?.currentValue ?: "confirm_risky"
    val activeCaveman = cavemanGroup?.currentValue ?: "off"
    val sessionSubagents = remember(state.messages) {
        state.messages.flatMap { it.tools }.filter { it.name == "spawn_subagent" || it.kind == "subagent" }
    }
    val runningSubagents = remember(sessionSubagents) {
        sessionSubagents.count { it.status == "in_progress" || it.status == "running" }
    }

    val displayedMessages = remember(state.messages, findOpen, findQuery) {
        if (!findOpen || findQuery.isBlank()) state.messages
        else state.messages.filter {
            it.text.contains(findQuery, ignoreCase = true) ||
                it.thought.contains(findQuery, ignoreCase = true)
        }
    }

    val itemSpacing = when (chatDensity) {
        ChatDensity.COMPACT -> 8.dp
        ChatDensity.COMFORTABLE -> 14.dp
        ChatDensity.SPACIOUS -> 20.dp
    }

    val busySince = remember(state.busy) { SystemClock.elapsedRealtime() }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var followBottom by remember(state.sessionId) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) followBottom = !listState.canScrollForward
        }
    }
    // A new message (including one just sent) always brings the list down.
    LaunchedEffect(state.messages.size) { followBottom = true }

    val lastMsg = state.messages.lastOrNull()
    LaunchedEffect(
        state.messages.size,
        lastMsg?.text?.length,
        lastMsg?.thought?.length,
        lastMsg?.tools?.size,
        state.busy
    ) {
        // An animated scroll would swallow taps for as long as text is streaming.
        val end = listState.layoutInfo.totalItemsCount - 1
        if (followBottom && !dragged && !findOpen && end >= 0) {
            listState.scrollToItem(end, 1_000_000)
        }
    }

    val showScrollToBottom by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total <= 0) return@derivedStateOf false
            val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf false
            val itemsBelow = (total - 1) - lastVisible.index
            val clippedBelowPx = (lastVisible.offset + lastVisible.size) - info.viewportEndOffset
            itemsBelow >= 1 || clippedBelowPx > 140
        }
    }

    val matchingSlash = remember(input, state.availableCommands) {
        if (!input.startsWith("/") || input.contains(" ")) emptyList()
        else {
            val q = input.removePrefix("/").lowercase()
            state.availableCommands.filter { it.name.lowercase().contains(q) }.take(7)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // MainHeader: Menu | Model Picker + Mode + Thinking Pill | Files | Overflow Menu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                    })
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Rounded.Menu, contentDescription = "Navigation", tint = scheme.onSurface)
            }

            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1.5f, fill = false)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showModelSheet = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = activeModelLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = (state.cwd.substringAfterLast('/').ifBlank { containerName.ifBlank { "linux" } }) +
                                if (activeCaveman != "off") " · Caveman" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Rounded.KeyboardArrowDown, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }

                // Mode Switcher pill: Code / Chat / Plan
                Box {
                    Surface(
                        onClick = { showModeMenu = true },
                        shape = RoundedCornerShape(50),
                        color = when (activeMode) {
                            "chat" -> scheme.tertiaryContainer.copy(alpha = 0.85f)
                            "plan" -> scheme.secondaryContainer
                            else -> scheme.surfaceContainerHigh
                        }
                    ) {
                        Text(
                            text = activeModeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = when (activeMode) {
                                "chat" -> scheme.onTertiaryContainer
                                "plan" -> scheme.onSecondaryContainer
                                else -> scheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            maxLines = 1
                        )
                    }
                    DropdownMenu(expanded = showModeMenu, onDismissRequest = { showModeMenu = false }) {
                        val opts = modeGroup?.options?.takeIf { it.isNotEmpty() } ?: listOf(
                            com.sevensins.code.data.ConfigOptionItem("code", "Code", "Full file, patch, git & shell tools"),
                            com.sevensins.code.data.ConfigOptionItem("chat", "Chat", "Fast conversation without tools"),
                            com.sevensins.code.data.ConfigOptionItem("plan", "Plan", "Read-only exploration & planning")
                        )
                        opts.forEach { opt ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(opt.name, fontWeight = FontWeight.Medium)
                                        if (opt.description.isNotBlank()) {
                                            Text(opt.description, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                        }
                                    }
                                },
                                trailingIcon = {
                                    if (opt.value == activeMode) {
                                        Icon(Icons.Rounded.Check, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                                    }
                                },
                                onClick = {
                                    showModeMenu = false
                                    onSetConfigOption("mode", opt.value)
                                }
                            )
                        }
                    }
                }

                if (thoughtGroup != null) {
                    Box {
                        Surface(
                            onClick = { showThinkingMenu = true },
                            shape = RoundedCornerShape(50),
                            color = if (thoughtGroup.currentValue != "off") scheme.primaryContainer.copy(alpha = 0.7f) else scheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = activeThoughtLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (thoughtGroup.currentValue != "off") scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                maxLines = 1
                            )
                        }
                        DropdownMenu(expanded = showThinkingMenu, onDismissRequest = { showThinkingMenu = false }) {
                            thoughtGroup.options.forEach { opt ->
                                DropdownMenuItem(
                                    text = { Text(opt.name) },
                                    trailingIcon = {
                                        if (opt.value == thoughtGroup.currentValue) {
                                            Icon(Icons.Rounded.Check, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        showThinkingMenu = false
                                        onSetConfigOption(thoughtGroup.id, opt.value)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            IconButton(onClick = onOpenFiles) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = "Workspace files", tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }

            Box {
                IconButton(onClick = { showHeaderMenu = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More options", tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = showHeaderMenu, onDismissRequest = { showHeaderMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Mode: $activeModeLabel") },
                        leadingIcon = { Icon(Icons.Rounded.EditNote, null, tint = if (activeMode != "code") scheme.primary else scheme.onSurfaceVariant) },
                        trailingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant) },
                        onClick = { showHeaderMenu = false; showModeMenu = true }
                    )
                    if (thoughtGroup != null) {
                        DropdownMenuItem(
                            text = { Text("Thinking: $activeThoughtLabel") },
                            leadingIcon = { Icon(Icons.Rounded.Psychology, null, tint = scheme.onSurfaceVariant) },
                            trailingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant) },
                            onClick = { showHeaderMenu = false; showThinkingMenu = true }
                        )
                    }
                    if (permGroup != null) {
                        DropdownMenuItem(
                            text = { Text("Permission: ${permGroup.options.firstOrNull { it.value == activePerm }?.name ?: activePerm}") },
                            leadingIcon = { Icon(Icons.Rounded.Shield, null, tint = scheme.primary) },
                            trailingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant) },
                            onClick = { showHeaderMenu = false; showPermissionMenu = true }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Caveman: ${activeCaveman.replaceFirstChar { it.uppercase() }}") },
                        leadingIcon = { Icon(Icons.Rounded.Bolt, null, tint = if (activeCaveman != "off") scheme.primary else scheme.onSurfaceVariant) },
                        trailingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant) },
                        onClick = { showHeaderMenu = false; showCavemanMenu = true }
                    )
                    DropdownMenuItem(
                        text = { Text(if (sessionSubagents.isNotEmpty()) "Subagents (${sessionSubagents.size})" else "Subagent deck") },
                        leadingIcon = { Icon(Icons.Rounded.Memory, null, tint = if (runningSubagents > 0) scheme.primary else scheme.onSurfaceVariant) },
                        onClick = { showHeaderMenu = false; showSubagentDeck = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Agent memory") },
                        leadingIcon = { Icon(Icons.Rounded.Memory, null) },
                        onClick = { showHeaderMenu = false; onOpenMemory() }
                    )
                    DropdownMenuItem(
                        text = { Text("Find in chat") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        onClick = { showHeaderMenu = false; findOpen = !findOpen; findQuery = "" }
                    )
                    DropdownMenuItem(
                        text = { Text("Context & limits") },
                        leadingIcon = { Icon(Icons.Rounded.QueryStats, null) },
                        onClick = { showHeaderMenu = false; onOpenInspector() }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = { Text("Workspaces & SSH") },
                        leadingIcon = { Icon(Icons.Rounded.Computer, null) },
                        onClick = { showHeaderMenu = false; onOpenWorkspaces() }
                    )
                    DropdownMenuItem(
                        text = { Text("Git & GitHub") },
                        leadingIcon = { Icon(Icons.Rounded.Code, null) },
                        onClick = { showHeaderMenu = false; onOpenGit() }
                    )
                    DropdownMenuItem(
                        text = { Text("Terminal") },
                        leadingIcon = { Icon(Icons.Rounded.Terminal, null) },
                        onClick = { showHeaderMenu = false; onOpenTerminal() }
                    )
                    DropdownMenuItem(
                        text = { Text("Build & test") },
                        leadingIcon = { Icon(Icons.Rounded.Build, null) },
                        onClick = { showHeaderMenu = false; onOpenBuildTest() }
                    )
                    DropdownMenuItem(
                        text = { Text("Web preview (localhost)") },
                        leadingIcon = { Icon(Icons.Rounded.Language, null) },
                        onClick = { showHeaderMenu = false; showWebPreview = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Usage & stats") },
                        leadingIcon = { Icon(Icons.Rounded.QueryStats, null) },
                        onClick = { showHeaderMenu = false; onOpenStats() }
                    )
                    DropdownMenuItem(
                        text = { Text("Undo file changes") },
                        leadingIcon = { Icon(Icons.Rounded.History, null) },
                        onClick = { showHeaderMenu = false; onOpenRewind() }
                    )
                    DropdownMenuItem(
                        text = { Text("Fork conversation") },
                        leadingIcon = { Icon(Icons.Rounded.Add, null) },
                        onClick = { showHeaderMenu = false; onForkSession() }
                    )
                    DropdownMenuItem(
                        text = { Text("Autonomous goal") },
                        leadingIcon = { Icon(Icons.Rounded.Flag, null) },
                        onClick = { showHeaderMenu = false; onOpenInspector() }
                    )
                }

                if (permGroup != null) {
                    DropdownMenu(expanded = showPermissionMenu, onDismissRequest = { showPermissionMenu = false }) {
                        permGroup.options.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.name) },
                                trailingIcon = {
                                    if (opt.value == activePerm) Icon(Icons.Rounded.Check, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                                },
                                onClick = { showPermissionMenu = false; onSetConfigOption(permGroup.id, opt.value) }
                            )
                        }
                    }
                }

                DropdownMenu(expanded = showCavemanMenu, onDismissRequest = { showCavemanMenu = false }) {
                    val opts = cavemanGroup?.options?.takeIf { it.isNotEmpty() } ?: listOf(
                        com.sevensins.code.data.ConfigOptionItem("off", "Off", "Normal responses"),
                        com.sevensins.code.data.ConfigOptionItem("lite", "Lite", "Concise, no filler"),
                        com.sevensins.code.data.ConfigOptionItem("full", "Full", "Terse, ~50% fewer tokens"),
                        com.sevensins.code.data.ConfigOptionItem("ultra", "Ultra", "Telegraphic shorthand")
                    )
                    opts.forEach { opt ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(opt.name, fontWeight = FontWeight.Medium)
                                    if (opt.description.isNotBlank()) {
                                        Text(opt.description, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                    }
                                }
                            },
                            trailingIcon = {
                                if (opt.value == activeCaveman) Icon(Icons.Rounded.Check, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                            },
                            onClick = { showCavemanMenu = false; onSetConfigOption("caveman", opt.value) }
                        )
                    }
                }
            }
        }

        // Only show banner when actually disconnected (after silent quick retries fail)
        AnimatedVisibility(visible = !state.connected && !state.connecting) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(16.dp),
                color = scheme.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = state.lastError ?: "Disconnected from Linux core",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onErrorContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        onClick = onReconnect,
                        shape = CircleShape,
                        color = scheme.surfaceContainerLowest
                    ) {
                        Text(
                            text = "Reconnect",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = findOpen) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { findQuery = it },
                    placeholder = { Text("Find in chat…") },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = scheme.surfaceContainerHigh,
                        focusedContainerColor = scheme.surfaceContainerHigh,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    trailingIcon = {
                        IconButton(onClick = { findOpen = false; findQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close find")
                        }
                    }
                )
            }
        }

        if (state.activeGoal != null) {
            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                FloatingGoalPill(
                    goal = state.activeGoal,
                    onStop = onStopGoal,
                    onResume = onResumeGoal,
                    onOpenInspector = onOpenInspector
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                        })
                    },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(itemSpacing)
            ) {
                if (displayedMessages.isEmpty() && !findOpen) {
                    item {
                        ExpressiveEmptyState(
                            hasProviders = hasProviders,
                            cwd = state.cwd,
                            onSuggestion = onSendPrompt,
                            onAddProvider = onOpenProviders
                        )
                    }
                }
                items(displayedMessages, key = { it.id }) { msg ->
                    ChatMessageEntry(
                        msg = msg,
                        connected = state.connected,
                        chatFontSizeSp = chatFontSizeSp,
                        codeFontSizeSp = codeFontSizeSp,
                        onOpenFilePath = onOpenFilePath,
                        onOpenAttachment = { att -> viewerTarget = att to false },
                        onSaveAnswer = onSaveAnswer,
                        onSpeakText = onSpeakText,
                        onQuote = { snippet ->
                            val quoted = snippet.lines().take(3).joinToString("\n") { "> $it" }
                            onDraftChange("$quoted\n\n$draftText")
                        }
                    )
                }
                val latestCompleted = state.messages.lastOrNull()
                if (!state.busy && !findOpen && latestCompleted != null && latestCompleted.role == MessageRole.ASSISTANT && !latestCompleted.streaming && latestCompleted.text.isNotBlank()) {
                    item(key = "followup_chips_${latestCompleted.id}") {
                        FollowUpChipsRow(
                            lastMessage = latestCompleted,
                            activeMode = activeMode,
                            onPick = onSendPrompt
                        )
                    }
                }
            }

            // Floating jump-to-bottom pill button when scrolled up in chat history
            androidx.compose.animation.AnimatedVisibility(
                visible = showScrollToBottom && displayedMessages.isNotEmpty(),
                enter = fadeIn(tween(150)) + scaleIn(tween(170), initialScale = 0.82f),
                exit = fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.82f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
            ) {
                Surface(
                    onClick = {
                        followBottom = true
                        val end = listState.layoutInfo.totalItemsCount - 1
                        if (end >= 0) {
                            scrollScope.launch {
                                val cur = listState.firstVisibleItemIndex
                                if (end - cur > 10) {
                                    listState.scrollToItem((end - 6).coerceAtLeast(0))
                                }
                                listState.animateScrollToItem(end, 1_000_000)
                            }
                        }
                    },
                    shape = CircleShape,
                    color = scheme.surfaceContainerHighest,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowDownward,
                            contentDescription = "Scroll to bottom",
                            tint = scheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        if (sessionSubagents.isNotEmpty() && (runningSubagents > 0 || state.busy)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.Start
            ) {
                Surface(
                    onClick = { showSubagentDeck = true },
                    shape = RoundedCornerShape(50),
                    color = scheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Memory, null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(15.dp))
                        Text(
                            text = if (runningSubagents > 0) "$runningSubagents subagent(s) running · Inspect" else "${sessionSubagents.size} subagent(s) · Inspect",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSecondaryContainer
                        )
                    }
                }
            }
        }

        if (state.pendingSkills.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.pendingSkills.take(2).forEach { prop ->
                    LearnedSkillApprovalCard(
                        proposal = prop,
                        onAdd = { onApproveSkill(prop.id) },
                        onDismiss = { onDismissSkill(prop.id) }
                    )
                }
            }
        }

        if (state.pendingPermissions.isNotEmpty()) {
            val frontPerm = state.pendingPermissions.first()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                PermissionOrAskCard(
                    perm = frontPerm,
                    queueCount = state.pendingPermissions.size,
                    onResolve = { optId, auto -> onResolvePermission(frontPerm.rpcId, optId, auto) }
                )
            }
        }

        if (matchingSlash.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                shape = RoundedCornerShape(20.dp),
                color = scheme.surfaceContainerHigh
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    matchingSlash.forEach { cmd ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onDraftChange("/${cmd.name} ") }.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("/${cmd.name}", fontFamily = JetBrainsMonoFamily, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = scheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(cmd.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Slim borderless live-activity strip right above the composer
        val liveStrip = remember(state.busy, lastMsg, state.liveStatus) {
            resolveAgentStripState(lastMessage = lastMsg, liveStatus = state.liveStatus)
        }
        AgentStatusStrip(
            action = liveStrip.text,
            glyphKind = liveStrip.glyph,
            busy = state.busy,
            startedAt = busySince,
            step = liveStrip.step,
            total = liveStrip.total
        )

        // Claude-style expanding composer:
        // - Idle: compact single-row rounded pill.
        // - Focused / typing / with attachments: smoothly expands into a multi-row card with
        //   pending media thumbnails on top, full-width edge-to-edge text input in the middle,
        //   and action buttons on the bottom row.
        val composerExpanded = isComposerFocused ||
            input.isNotEmpty() ||
            pendingAttachments.isNotEmpty() ||
            isVoiceListening ||
            attachmentUploading
        val composerShape = RoundedCornerShape(if (composerExpanded) 24.dp else 28.dp)
        val outlineIntensity by animateFloatAsState(
            targetValue = if (state.busy) 1f else 0f,
            animationSpec = tween(260),
            label = "composerShimmerIntensity"
        )
        val outlinePhase by rememberInfiniteTransition(label = "composerShimmer").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
            label = "composerShimmerPhase"
        )

        val canSend = input.isNotBlank() || pendingAttachments.isNotEmpty()
        val plusActionButton: @Composable () -> Unit = {
            Box {
                FilledTonalIconButton(
                    onClick = { showPlusMenu = true },
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurfaceVariant
                    ),
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Attach or actions", modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = showPlusMenu, onDismissRequest = { showPlusMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Attach photo or video") },
                        leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp)) },
                        onClick = { showPlusMenu = false; onPickImage() }
                    )
                    DropdownMenuItem(
                        text = { Text("Attach file") },
                        leadingIcon = { Icon(Icons.Rounded.AttachFile, null, Modifier.size(18.dp)) },
                        onClick = { showPlusMenu = false; onPickAttachment() }
                    )
                    DropdownMenuItem(
                        text = { Text("Slash commands (/)") },
                        onClick = { showPlusMenu = false; onDraftChange("/") }
                    )
                    DropdownMenuItem(
                        text = { Text("New chat") },
                        onClick = { showPlusMenu = false; onNewSession() }
                    )
                    DropdownMenuItem(
                        text = { Text("Autonomous goal") },
                        onClick = { showPlusMenu = false; onOpenInspector() }
                    )
                    DropdownMenuItem(
                        text = { Text("Build & test") },
                        onClick = { showPlusMenu = false; onOpenBuildTest() }
                    )
                    DropdownMenuItem(
                        text = { Text("Web preview (localhost)") },
                        onClick = { showPlusMenu = false; showWebPreview = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Settings") },
                        onClick = { showPlusMenu = false; onOpenSettings() }
                    )
                }
            }
        }
        val trailingActionButtons: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (input.trim().length >= 6 && !state.busy) {
                    IconButton(
                        onClick = {
                            if (!improvingPrompt) {
                                onImprovePrompt(input, activeMode) { improved -> onDraftChange(improved) }
                            }
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        if (improvingPrompt) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.primary)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = "Improve prompt",
                                tint = scheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
                if (isAgyModelActive) {
                    FilledTonalIconButton(
                        onClick = {
                            onCheckAgyUsage()
                            showAgyQuotaSheet = true
                        },
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = scheme.surfaceContainerHighest,
                            contentColor = scheme.primary
                        ),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Rounded.DonutLarge, contentDescription = "Agy usage", modifier = Modifier.size(19.dp))
                    }
                }
                when {
                    state.busy && !canSend -> {
                        FilledTonalIconButton(
                            onClick = onCancelTurn,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = scheme.errorContainer,
                                contentColor = scheme.onErrorContainer
                            ),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "Stop", modifier = Modifier.size(20.dp))
                        }
                    }
                    !canSend -> {
                        FilledTonalIconButton(
                            onClick = onStartVoiceInput,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = if (isVoiceListening) scheme.errorContainer else scheme.surfaceContainerHighest,
                                contentColor = if (isVoiceListening) scheme.onErrorContainer else scheme.onSurfaceVariant
                            ),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = if (isVoiceListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = if (isVoiceListening) "Stop listening" else "Voice input",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    else -> {
                        FilledTonalIconButton(
                            onClick = {
                                val prompt = input
                                onDraftChange("")
                                focusManager.clearFocus()
                                onSendPrompt(prompt)
                            },
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = scheme.primary,
                                contentColor = scheme.onPrimary
                            ),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Send", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Surface(
                shape = composerShape,
                color = scheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = spring(dampingRatio = 0.86f, stiffness = 460f))
                    .shimmerOutline(
                        shape = composerShape,
                        base = scheme.outlineVariant.copy(alpha = 0.45f),
                        glow = scheme.primary.copy(alpha = 0.9f),
                        width = 1.4.dp,
                        arcs = 1,
                        intensity = { outlineIntensity },
                        phase = { outlinePhase }
                    )
            ) {
                // Single unified Layout keeps BasicTextField permanently mounted in the same slot
                // (never detached/moved across branches), so Android IME focus & keyboard stay 100% solid.
                Layout(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = if (composerExpanded) 10.dp else 8.dp,
                            vertical = if (composerExpanded) 10.dp else 8.dp
                        ),
                    content = {
                        Box(modifier = Modifier.layoutId("attachments")) {
                            if (pendingAttachments.isNotEmpty() || attachmentUploading) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    pendingAttachments.forEach { att ->
                                        if (att.isVisualMedia) {
                                            AttachmentThumbnailTile(
                                                attachment = att,
                                                modifier = Modifier.size(76.dp),
                                                cornerRadius = 15.dp,
                                                retryKey = state.connected,
                                                onClick = { viewerTarget = att to true },
                                                onRemove = { onRemoveAttachment(att.id) }
                                            )
                                        } else {
                                            AttachmentFilePill(
                                                attachment = att,
                                                onClick = { viewerTarget = att to true },
                                                onRemove = { onRemoveAttachment(att.id) }
                                            )
                                        }
                                    }
                                    if (attachmentUploading) {
                                        Surface(
                                            shape = RoundedCornerShape(15.dp),
                                            color = scheme.surfaceContainerHighest,
                                            modifier = Modifier.size(76.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(20.dp),
                                                    strokeWidth = 2.dp,
                                                    color = scheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.layoutId("plus"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            plusActionButton()
                            if (state.busy && input.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .height(40.dp)
                                        .padding(start = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    DotLoading(dotSize = 3.5.dp, color = scheme.primary.copy(alpha = 0.85f))
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .layoutId("input")
                                .heightIn(min = if (composerExpanded) 36.dp else 40.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    composerFocusRequester.requestFocus()
                                    keyboardController?.show()
                                }
                                .padding(
                                    horizontal = if (composerExpanded) 6.dp else 12.dp,
                                    vertical = if (composerExpanded) 4.dp else 8.dp
                                ),
                            contentAlignment = if (composerExpanded) Alignment.TopStart else Alignment.CenterStart
                        ) {
                            if (input.isEmpty()) {
                                Text(
                                    text = when {
                                        isVoiceListening -> "Listening… tap mic to stop"
                                        state.busy -> "Queue message"
                                        else -> "Message…"
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (isVoiceListening) scheme.primary else scheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = input,
                                onValueChange = onDraftChange,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                                cursorBrush = SolidColor(scheme.primary),
                                minLines = 1,
                                maxLines = if (composerExpanded) 8 else 1,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(composerFocusRequester)
                                    .onFocusChanged { isComposerFocused = it.isFocused }
                            )
                        }

                        Box(modifier = Modifier.layoutId("trailing")) {
                            trailingActionButtons()
                        }
                    }
                ) { measurables, constraints ->
                    val maxW = constraints.maxWidth.coerceAtLeast(0)
                    val loose = constraints.copy(minWidth = 0, minHeight = 0)
                    val rowGapPx = 8.dp.roundToPx()

                    val attPlaceable = measurables.first { it.layoutId == "attachments" }.measure(loose.copy(maxWidth = maxW))
                    val plusPlaceable = measurables.first { it.layoutId == "plus" }.measure(loose)
                    val trailingPlaceable = measurables.first { it.layoutId == "trailing" }.measure(loose)
                    val inputMeasurable = measurables.first { it.layoutId == "input" }

                    if (composerExpanded) {
                        val inputPlaceable = inputMeasurable.measure(loose.copy(minWidth = maxW, maxWidth = maxW))
                        val attSectionH = if (attPlaceable.height > 0) attPlaceable.height + rowGapPx else 0
                        val actionsH = maxOf(plusPlaceable.height, trailingPlaceable.height)
                        val totalH = attSectionH + inputPlaceable.height + rowGapPx + actionsH

                        layout(maxW, totalH) {
                            if (attPlaceable.height > 0) {
                                attPlaceable.placeRelative(0, 0)
                            }
                            val inputY = attSectionH
                            inputPlaceable.placeRelative(0, inputY)
                            val actionsY = inputY + inputPlaceable.height + rowGapPx
                            plusPlaceable.placeRelative(0, actionsY + (actionsH - plusPlaceable.height) / 2)
                            trailingPlaceable.placeRelative(
                                (maxW - trailingPlaceable.width).coerceAtLeast(0),
                                actionsY + (actionsH - trailingPlaceable.height) / 2
                            )
                        }
                    } else {
                        val availInputW = (maxW - plusPlaceable.width - trailingPlaceable.width).coerceAtLeast(0)
                        val inputPlaceable = inputMeasurable.measure(loose.copy(minWidth = availInputW, maxWidth = availInputW))
                        val totalH = maxOf(plusPlaceable.height, inputPlaceable.height, trailingPlaceable.height)

                        layout(maxW, totalH) {
                            plusPlaceable.placeRelative(0, (totalH - plusPlaceable.height) / 2)
                            inputPlaceable.placeRelative(plusPlaceable.width, (totalH - inputPlaceable.height) / 2)
                            trailingPlaceable.placeRelative(
                                (maxW - trailingPlaceable.width).coerceAtLeast(0),
                                (totalH - trailingPlaceable.height) / 2
                            )
                        }
                    }
                }
            }
        }
    }

    viewerTarget?.let { (att, editablePending) ->
        AttachmentViewerDialog(
            attachment = att,
            editable = editablePending,
            onDismiss = { viewerTarget = null },
            onSaveEdited = if (editablePending) { bytes -> onReplaceAttachment(att.id, bytes) } else null,
            onRemove = if (editablePending) { { onRemoveAttachment(att.id) } } else null,
            onOpenFilePath = onOpenFilePath
        )
    }

    if (showModelSheet) {
        ModalBottomSheet(
            onDismissRequest = { showModelSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = scheme.surfaceContainerLow
        ) {
            ModelPickerBottomSheet(
                groups = state.configOptions,
                onSelect = { id, value ->
                    onSetConfigOption(id, value)
                },
                onManageProviders = {
                    showModelSheet = false
                    onOpenProviders()
                }
            )
        }
    }

    if (showWebPreview) {
        WebPreviewDialog(onDismiss = { showWebPreview = false })
    }

    if (showSubagentDeck) {
        SubagentDeckSheet(
            subagents = sessionSubagents,
            onDismiss = { showSubagentDeck = false }
        )
    }

    if (showAgyQuotaSheet) {
        AgyQuotaBottomSheet(
            quota = agyQuota,
            onRefresh = onCheckAgyUsage,
            onDismiss = { showAgyQuotaSheet = false }
        )
    }
}

@Composable
private fun FollowUpChipsRow(
    lastMessage: ChatMessage,
    activeMode: String,
    onPick: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val suggestions = remember(lastMessage.id, activeMode, lastMessage.tools.size) {
        val editedFiles = lastMessage.tools.any {
            val n = it.name.lowercase()
            n.contains("edit") || n.contains("write") || n.contains("patch")
        }
        val ranTests = lastMessage.tools.any {
            val s = "${it.title} ${it.rawInput}".lowercase()
            s.contains("test") || s.contains("cargo") || s.contains("pytest") || s.contains("gradle")
        }
        val hadFailedTool = lastMessage.tools.any { it.status == "failed" || it.status == "error" }
        when {
            activeMode == "plan" -> listOf(
                "Implement this plan" to "/code",
                "Refine edge cases" to "Check edge cases and refine the plan before implementing.",
                "Summarize steps" to "Summarize the plan into 5 concise steps."
            )
            activeMode == "chat" -> listOf(
                "Explain simpler" to "Explain that more simply and briefly.",
                "Give example" to "Give a concrete example.",
                "Switch to Code mode" to "/code"
            )
            hadFailedTool -> listOf(
                "Fix the error" to "Analyze the failure above and fix the root cause.",
                "Inspect logs" to "Inspect the full error output and relevant files."
            )
            editedFiles && !ranTests -> listOf(
                "Run tests" to "Run tests and verify the changes compile cleanly.",
                "Review diff" to "/review",
                "Commit changes" to "Review git status and create a concise commit for these changes."
            )
            editedFiles -> listOf(
                "Review diff" to "/review",
                "Commit changes" to "Review git status and create a concise commit for these changes.",
                "Next step" to "What is the next highest-priority step?"
            )
            else -> listOf(
                "Continue" to "Continue with the next step.",
                "Review changes" to "/review",
                "Summarize" to "Summarize the key findings briefly."
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        suggestions.forEach { (label, prompt) ->
            Surface(
                onClick = { onPick(prompt) },
                shape = RoundedCornerShape(50),
                color = scheme.surfaceContainerHigh
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
    }
}

private data class AgentStripDisplay(
    val text: String,
    val glyph: ActivityGlyphKind,
    val step: Int = 0,
    val total: Int = 0
)

private fun resolveAgentStripState(
    lastMessage: ChatMessage?,
    liveStatus: LiveStatusState?
): AgentStripDisplay {
    val activeTool = lastMessage?.tools?.lastOrNull { it.status == "in_progress" || it.status == "running" }
    if (activeTool != null) {
        val pres = AgentActivityFormatter.present(activeTool)
        val glyph = when (pres.kind) {
            ToolActivityKind.READ, ToolActivityKind.MEMORY -> ActivityGlyphKind.READ
            ToolActivityKind.SEARCH -> ActivityGlyphKind.SEARCH
            ToolActivityKind.WEB -> if (activeTool.name.contains("search")) ActivityGlyphKind.SEARCH else ActivityGlyphKind.READ
            ToolActivityKind.EDIT -> ActivityGlyphKind.EDIT
            ToolActivityKind.COMMAND -> ActivityGlyphKind.COMMAND
            ToolActivityKind.VERIFY -> ActivityGlyphKind.VERIFY
            ToolActivityKind.SUBAGENT -> ActivityGlyphKind.AGENT
            else -> ActivityGlyphKind.WORKING
        }
        val cmdLine = pres.detail?.lineSequence()?.firstOrNull()?.trim()?.take(60)
        val line = if (!cmdLine.isNullOrBlank() && !pres.activeTitle.contains(cmdLine.take(18))) {
            "${pres.activeTitle} $cmdLine"
        } else {
            pres.activeTitle
        }
        return AgentStripDisplay(text = line, glyph = glyph)
    }
    val statusPhase = liveStatus?.phase?.takeIf { it.isNotBlank() }
    if (statusPhase != null) {
        val detail = liveStatus.detail.takeIf { it.isNotBlank() }
        val text = if (detail != null) "$statusPhase · $detail" else statusPhase
        val glyph = if (liveStatus.tone == "network") ActivityGlyphKind.NETWORK else ActivityGlyphKind.WORKING
        return AgentStripDisplay(
            text = text,
            glyph = glyph,
            step = liveStatus.step,
            total = liveStatus.total
        )
    }
    return when {
        lastMessage != null && lastMessage.streaming && lastMessage.text.isNotBlank() ->
            AgentStripDisplay(text = "Writing response…", glyph = ActivityGlyphKind.WRITE)
        lastMessage != null && lastMessage.streaming && lastMessage.thought.isNotBlank() ->
            AgentStripDisplay(text = "Thinking…", glyph = ActivityGlyphKind.THINK)
        else ->
            AgentStripDisplay(text = "Working…", glyph = ActivityGlyphKind.WORKING)
    }
}

@Composable
private fun ChatMessageEntry(
    msg: ChatMessage,
    connected: Boolean,
    chatFontSizeSp: Float,
    codeFontSizeSp: Float,
    onOpenFilePath: (String) -> Unit,
    onOpenAttachment: (AttachmentItem) -> Unit,
    onSaveAnswer: (String) -> Unit,
    onSpeakText: (String) -> Unit,
    onQuote: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    when (msg.role) {
        MessageRole.USER -> UserMessageBubble(
            text = msg.text,
            attachments = msg.attachments,
            chatFontSizeSp = chatFontSizeSp,
            retryKey = connected,
            onAttachmentClick = onOpenAttachment
        )
        MessageRole.SYSTEM -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = scheme.surfaceContainerLow
            ) {
                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = JetBrainsMonoFamily,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
        MessageRole.ASSISTANT -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (msg.thought.isNotBlank()) {
                    ThinkingAccordionCard(thought = msg.thought, streaming = msg.streaming)
                }
                if (msg.plan.isNotEmpty()) {
                    PlanChecklistCard(msg.plan)
                }
                if (msg.tools.isNotEmpty()) {
                    // Turns saved before this fix can still carry busy tools. A manual
                    // /compact card runs on a finished message, so leave it alone.
                    val tools = if (msg.streaming) msg.tools else msg.tools.map {
                        val busy = it.status == "in_progress" || it.status == "running" || it.status == "pending"
                        if (busy && it.kind != "compaction") it.copy(status = "cancelled") else it
                    }
                    ToolExecutionTimeline(tools, onOpenFile = onOpenFilePath)
                }
                if (msg.text.isNotBlank()) {
                    MarkdownTextBlock(msg.text, chatFontSizeSp = chatFontSizeSp, codeFontSizeSp = codeFontSizeSp)
                    if (!msg.streaming) {
                        Row(
                            modifier = Modifier.padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("reply", msg.text)))
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onSaveAnswer(msg.text) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Save answer", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onQuote(msg.text.take(260)) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.FormatQuote, contentDescription = "Quote reply", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onSpeakText(msg.text) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Read aloud", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                if (!msg.error.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = scheme.errorContainer
                    ) {
                        Text(
                            text = msg.error,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = JetBrainsMonoFamily,
                            color = scheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpressiveEmptyState(
    hasProviders: Boolean,
    cwd: String,
    onSuggestion: (String) -> Unit,
    onAddProvider: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp, bottom = 24.dp, start = 8.dp, end = 8.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        scheme.primaryContainer.copy(alpha = 0.22f),
                        Color.Transparent
                    )
                )
            )
            .padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!hasProviders) {
            Text("Connect a provider", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface, textAlign = TextAlign.Center)
            Text(
                text = "Add an API key for OpenAI, Anthropic, Gemini, or any OpenAI-compatible gateway to start coding natively in Linux.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 340.dp)
            )
            Spacer(Modifier.height(4.dp))
            Button(onClick = onAddProvider, shape = RoundedCornerShape(50)) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add provider")
            }
        } else {
            Text("What are we building?", style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface, textAlign = TextAlign.Center)
            Text(cwd.ifBlank { "/root/workspace" }, style = MaterialTheme.typography.labelMedium, fontFamily = JetBrainsMonoFamily, color = scheme.onSurfaceVariant)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Map repository" to "/map",
                    "Review changes" to "/review",
                    "Plan a feature" to "/plan",
                    "System check" to "/doctor"
                ).forEach { (label, cmd) ->
                    Surface(
                        onClick = { onSuggestion(cmd) },
                        shape = RoundedCornerShape(50),
                        color = scheme.surfaceContainerHigh
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.onSurface, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelPickerBottomSheet(
    groups: List<ConfigOptionGroup>,
    onSelect: (String, String) -> Unit,
    onManageProviders: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val modelGroup = groups.firstOrNull { it.id == "model" || it.category == "model" }
    val thoughtGroup = groups.firstOrNull { it.id == "thought_level" || it.id == "thinking" }
    val planGroup = groups.firstOrNull { it.id == "plan_model" }
    val subGroup = groups.firstOrNull { it.id == "subagent_model" }

    // Group models by provider (OpenCode Infinite first when installed, then Custom Providers)
    val providersMap = remember(modelGroup?.options) {
        val grouped = LinkedHashMap<String, Pair<String, MutableList<ConfigOptionItem>>>()
        modelGroup?.options.orEmpty().forEach { opt ->
            val pid = opt.providerId.ifBlank { opt.value.substringBefore('/', "provider") }
            val pname = opt.providerName.ifBlank { opt.description.ifBlank { pid } }
            grouped.getOrPut(pid) { pname to mutableListOf() }.second.add(opt)
        }
        grouped
    }

    val currentProviderId = remember(modelGroup?.currentValue, providersMap) {
        val curVal = modelGroup?.currentValue.orEmpty()
        val fromVal = curVal.substringBefore('/', "")
        if (fromVal in providersMap) fromVal else providersMap.keys.firstOrNull().orEmpty()
    }
    var selectedProviderId by remember(currentProviderId) {
        mutableStateOf(currentProviderId)
    }
    var modelSearch by remember(selectedProviderId) { mutableStateOf("") }
    // null | "plan_model" | "subagent_model"
    var secondaryTarget by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.88f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Model & Thinking", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
            Surface(
                onClick = onManageProviders,
                shape = CircleShape,
                color = scheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
                    Text("Providers", style = MaterialTheme.typography.labelMedium, color = scheme.onPrimaryContainer)
                }
            }
        }

        if (modelGroup == null || providersMap.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = scheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "No provider configured yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "Sign in to Agy Account, add a Custom Provider, or install OpenCode Infinite to select models.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(onClick = onManageProviders, shape = CircleShape) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Setup Models & Providers")
                    }
                }
            }
            return@Column
        }

        // 1) Provider-First Selector (OpenCode Infinite + Custom Providers)
        val providerEntries = providersMap.entries.toList()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ExpressiveSectionLabel("Provider")
            Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                providerEntries.forEachIndexed { idx, (pid, pair) ->
                    val (pname, pModels) = pair
                    val browsing = pid == selectedProviderId
                    val isActiveProvider = pid == currentProviderId
                    ExpressiveSegment(
                        index = idx,
                        count = providerEntries.size,
                        selected = browsing,
                        onClick = { selectedProviderId = pid }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 15.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pname,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (browsing) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (browsing) scheme.onSecondaryContainer else scheme.onSurface
                                )
                                Text(
                                    text = "${pModels.size} model(s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            if (isActiveProvider) {
                                Icon(Icons.Rounded.Check, contentDescription = "Active", tint = scheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 2) Models under selected provider
        val providerModels = providersMap[selectedProviderId]?.second.orEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpressiveSectionLabel("Model")
            if (providerModels.size > 6) {
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    placeholder = { Text("Search models…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (modelSearch.isNotEmpty()) {
                            IconButton(onClick = { modelSearch = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = scheme.surfaceContainerHigh,
                        focusedContainerColor = scheme.surfaceContainerHigh,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val visibleModels = remember(providerModels, modelSearch) {
                val q = modelSearch.trim().lowercase()
                if (q.isEmpty()) providerModels
                else providerModels.filter { it.name.lowercase().contains(q) || it.value.lowercase().contains(q) }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                visibleModels.forEach { opt ->
                    val selected = opt.value == modelGroup.currentValue
                    Surface(
                        onClick = { onSelect(modelGroup.id, opt.value) },
                        shape = CircleShape,
                        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = opt.name,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) scheme.onPrimaryContainer else scheme.onSurface
                            )
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        // 3) Dynamic Per-Model Thinking Effort
        if (thoughtGroup != null && thoughtGroup.options.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ExpressiveSectionLabel("Thinking Effort")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    thoughtGroup.options.forEach { opt ->
                        val selected = opt.value == thoughtGroup.currentValue
                        Surface(
                            onClick = { onSelect(thoughtGroup.id, opt.value) },
                            shape = CircleShape,
                            color = if (selected) scheme.primary else scheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = opt.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) scheme.onPrimary else scheme.onSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }

        // 4) Dual Planning Model & Subagent Model Buttons
        if (planGroup != null || subGroup != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ExpressiveSectionLabel("Specialized Models")
                val rows = buildList {
                    if (planGroup != null) add("plan_model" to ("Dual Planning Model" to planGroup))
                    if (subGroup != null) add("subagent_model" to ("Subagent Model" to subGroup))
                }
                Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                    rows.forEachIndexed { idx, (key, info) ->
                        val (label, grp) = info
                        val activeOpt = grp.options.firstOrNull { it.value == grp.currentValue }
                        val valueLabel = activeOpt?.name ?: "Same as active model"
                        val expanded = secondaryTarget == key
                        ExpressiveSegment(
                            index = idx,
                            count = rows.size,
                            selected = expanded,
                            onClick = { secondaryTarget = if (expanded) null else key }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 15.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(label, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                                        Text(
                                            text = valueLabel,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 11.5.sp,
                                            color = scheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = scheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                if (expanded) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        grp.options.forEach { opt ->
                                            val sel = opt.value == grp.currentValue
                                            val chipText = if (opt.value == "same") "Same as active"
                                            else if (opt.providerName.isNotBlank()) "${opt.providerName} · ${opt.name}"
                                            else opt.name
                                            Surface(
                                                onClick = {
                                                    onSelect(grp.id, opt.value)
                                                    secondaryTarget = null
                                                },
                                                shape = CircleShape,
                                                color = if (sel) scheme.primary else scheme.surfaceContainerHigh
                                            ) {
                                                Text(
                                                    text = chipText,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (sel) scheme.onPrimary else scheme.onSurface,
                                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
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
        }
    }
}
