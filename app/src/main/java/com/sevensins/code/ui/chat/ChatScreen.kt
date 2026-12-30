package com.sevensins.code.ui.chat

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.ChatMessage
import com.sevensins.code.data.ConfigOptionGroup
import com.sevensins.code.data.EngineUiState
import com.sevensins.code.data.MessageRole
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.expressivePanelBorder
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    state: EngineUiState,
    hasProviders: Boolean,
    containerName: String,
    onOpenDrawer: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenRewind: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProviders: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onCancelTurn: () -> Unit,
    onResolvePermission: (rpcId: String, optionId: String, autoApprove: Boolean) -> Unit,
    onSetConfigOption: (configId: String, value: String) -> Unit,
    onForkSession: () -> Unit,
    onStopGoal: () -> Unit,
    onResumeGoal: () -> Unit,
    onNewSession: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var input by remember { mutableStateOf("") }
    var showModelSheet by remember { mutableStateOf(false) }
    var showHeaderMenu by remember { mutableStateOf(false) }
    var showThinkingMenu by remember { mutableStateOf(false) }
    var showPermissionMenu by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val modelGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "model" || it.category == "model" }
    }
    val thoughtGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "thought_level" || it.id == "thinking" }
    }
    val modeGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "mode" }
    }
    val permGroup = remember(state.configOptions) {
        state.configOptions.firstOrNull { it.id == "permission_mode" }
    }

    val activeModelLabel = remember(modelGroup) {
        modelGroup?.options?.firstOrNull { it.value == modelGroup.currentValue }?.name
            ?: modelGroup?.currentValue?.substringAfter("::")
            ?: "Select model"
    }
    val activeThoughtLabel = remember(thoughtGroup) {
        thoughtGroup?.options?.firstOrNull { it.value == thoughtGroup.currentValue }?.name
            ?: thoughtGroup?.currentValue?.replaceFirstChar { it.uppercase() }
            ?: "Medium"
    }
    val activeMode = modeGroup?.currentValue ?: "act"
    val activePerm = permGroup?.currentValue ?: "confirm_risky"

    val displayedMessages = remember(state.messages, findOpen, findQuery) {
        if (!findOpen || findQuery.isBlank()) state.messages
        else state.messages.filter {
            it.text.contains(findQuery, ignoreCase = true) ||
                it.thought.contains(findQuery, ignoreCase = true)
        }
    }

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length) {
        if (state.messages.isNotEmpty() && !findOpen) {
            listState.animateScrollToItem(state.messages.lastIndex)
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
        // MainHeader: Menu | Model Picker + Thinking Pill | Files | Overflow Menu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Rounded.Menu, contentDescription = "Navigation", tint = scheme.onSurface)
            }

            // Center: Model Picker + Thinking Pill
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
                                if (activeMode == "plan") " · Plan" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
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
                        text = { Text(if (activeMode == "plan") "Switch to Act mode" else "Plan mode") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.EditNote, null,
                                tint = if (activeMode == "plan") scheme.primary else scheme.onSurfaceVariant
                            )
                        },
                        trailingIcon = {
                            if (activeMode == "plan") Icon(Icons.Rounded.Check, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                        },
                        onClick = {
                            showHeaderMenu = false
                            onSetConfigOption("mode", if (activeMode == "plan") "act" else "plan")
                        }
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
                        text = { Text("Terminal") },
                        leadingIcon = { Icon(Icons.Rounded.Terminal, null) },
                        onClick = { showHeaderMenu = false; onOpenTerminal() }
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
                                    if (opt.value == activePerm) {
                                        Icon(Icons.Rounded.Check, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                                    }
                                },
                                onClick = {
                                    showPermissionMenu = false
                                    onSetConfigOption(permGroup.id, opt.value)
                                }
                            )
                        }
                    }
                }
            }
        }

        // Find in chat bar
        AnimatedVisibility(visible = findOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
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

        // Active Goal pill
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

        // Transcript
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                ChatMessageEntry(msg = msg)
            }
        }

        // Pending permission / ask_user cards
        if (state.pendingPermissions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.pendingPermissions.forEach { perm ->
                    PermissionOrAskCard(
                        perm = perm,
                        onResolve = { optId, auto -> onResolvePermission(perm.rpcId, optId, auto) }
                    )
                }
            }
        }

        // Slash autocomplete card above pill composer
        if (matchingSlash.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                shape = RoundedCornerShape(20.dp),
                color = scheme.surfaceContainerHigh,
                border = expressivePanelBorder()
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    matchingSlash.forEach { cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { input = "/${cmd.name} " }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "/${cmd.name}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.primary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = cmd.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Floating Pill MessageComposer (Material 3 Expressive)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = scheme.surfaceContainerHigh,
                border = expressivePanelBorder(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Box {
                        FilledTonalIconButton(
                            onClick = { showPlusMenu = true },
                            shape = RoundedCornerShape(18.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = scheme.surfaceContainerHighest,
                                contentColor = scheme.onSurfaceVariant
                            ),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Quick actions", modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(expanded = showPlusMenu, onDismissRequest = { showPlusMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("New chat") },
                                onClick = { showPlusMenu = false; onNewSession() }
                            )
                            DropdownMenuItem(
                                text = { Text("Slash commands (/)") },
                                onClick = { showPlusMenu = false; input = "/" }
                            )
                            DropdownMenuItem(
                                text = { Text("Autonomous goal") },
                                onClick = { showPlusMenu = false; onOpenInspector() }
                            )
                            DropdownMenuItem(
                                text = { Text("Workspace files") },
                                onClick = { showPlusMenu = false; onOpenFiles() }
                            )
                            DropdownMenuItem(
                                text = { Text("Linux terminal") },
                                onClick = { showPlusMenu = false; onOpenTerminal() }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                onClick = { showPlusMenu = false; onOpenSettings() }
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (input.isEmpty()) {
                            Text(
                                text = if (state.busy) "Steer agent or type /…" else "Ask SevensinsCode…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = { input = it },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (state.busy && input.isBlank()) {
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
                    } else {
                        val canSend = input.isNotBlank()
                        FilledTonalIconButton(
                            onClick = {
                                if (canSend) {
                                    val prompt = input
                                    input = ""
                                    onSendPrompt(prompt)
                                }
                            },
                            enabled = canSend,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = if (canSend) scheme.primary else scheme.surfaceContainerHighest,
                                contentColor = if (canSend) scheme.onPrimary else scheme.onSurfaceVariant
                            ),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Send", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    if (showModelSheet) {
        ModalBottomSheet(
            onDismissRequest = { showModelSheet = false },
            containerColor = scheme.surfaceContainerLow
        ) {
            ModelPickerBottomSheet(
                groups = state.configOptions,
                onSelect = { id, value ->
                    onSetConfigOption(id, value)
                    if (id == "model") showModelSheet = false
                },
                onManageProviders = {
                    showModelSheet = false
                    onOpenProviders()
                }
            )
        }
    }
}

@Composable
private fun ChatMessageEntry(msg: ChatMessage) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    when (msg.role) {
        MessageRole.USER -> UserMessageBubble(msg.text)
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
                    ToolExecutionTimeline(msg.tools)
                }
                if (msg.text.isNotBlank()) {
                    MarkdownTextBlock(msg.text)
                    if (!msg.streaming) {
                        Row(
                            modifier = Modifier.padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("reply", msg.text)))
                                    }
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy response",
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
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
            .padding(top = 56.dp, bottom = 24.dp, start = 8.dp, end = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!hasProviders) {
            Text(
                text = "Connect a provider",
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Add an API key for OpenAI, Anthropic, Gemini, or any OpenAI-compatible gateway to start coding natively in Linux.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 340.dp)
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onAddProvider,
                shape = RoundedCornerShape(50)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add provider")
            }
        } else {
            Text(
                text = "What are we building?",
                style = MaterialTheme.typography.headlineSmall,
                color = scheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = cwd.ifBlank { "/root/workspace" },
                style = MaterialTheme.typography.labelMedium,
                fontFamily = JetBrainsMonoFamily,
                color = scheme.onSurfaceVariant
            )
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
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPickerBottomSheet(
    groups: List<ConfigOptionGroup>,
    onSelect: (String, String) -> Unit,
    onManageProviders: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val modelGroup = groups.firstOrNull { it.id == "model" || it.category == "model" }
    val planGroup = groups.firstOrNull { it.id == "plan_model" }
    val subGroup = groups.firstOrNull { it.id == "subagent_model" }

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
            Text("Models", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
            Surface(
                onClick = onManageProviders,
                shape = RoundedCornerShape(50),
                color = scheme.primaryContainer
            ) {
                Text(
                    text = "Manage providers",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (modelGroup == null || modelGroup.options.isEmpty()) {
            Text(
                text = "No models discovered yet. Tap Manage providers to add an API key.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                modelGroup.options.take(16).forEach { opt ->
                    val selected = opt.value == modelGroup.currentValue
                    Surface(
                        onClick = { onSelect(modelGroup.id, opt.value) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(opt.name, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                                if (opt.description.isNotBlank()) {
                                    Text(opt.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                }
                            }
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        if (planGroup != null && planGroup.options.isNotEmpty()) {
            Text("Dual Planning Model", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            Text(
                text = "Current: ${planGroup.options.firstOrNull { it.value == planGroup.currentValue }?.name ?: "Same as active"}",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
        if (subGroup != null && subGroup.options.isNotEmpty()) {
            Text("Subagent Model", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            Text(
                text = "Current: ${subGroup.options.firstOrNull { it.value == subGroup.currentValue }?.name ?: "Same as active"}",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}
