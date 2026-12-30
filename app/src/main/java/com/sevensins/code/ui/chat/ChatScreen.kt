package com.sevensins.code.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.ChatMessage
import com.sevensins.code.data.ConfigOptionGroup
import com.sevensins.code.data.EngineUiState
import com.sevensins.code.data.MessageRole
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: EngineUiState,
    containerName: String,
    onOpenDrawer: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenSettings: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onCancelTurn: () -> Unit,
    onResolvePermission: (rpcId: String, optionId: String, autoApprove: Boolean) -> Unit,
    onSetConfigOption: (configId: String, value: String) -> Unit,
    onSetAutoApprove: (Boolean) -> Unit,
    onStopGoal: () -> Unit,
    onResumeGoal: () -> Unit,
    onNewSession: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    var showConfigSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val activeModelLabel = remember(state.configOptions) {
        val modelGroup = state.configOptions.firstOrNull { it.id == "model" || it.category == "model" }
        modelGroup?.options?.firstOrNull { it.value == modelGroup.currentValue }?.name
            ?: modelGroup?.currentValue?.substringAfter("::")
            ?: "Configure Provider"
    }

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val matchingSlash = remember(input, state.availableCommands) {
        if (!input.startsWith("/") || input.contains(" ")) emptyList()
        else {
            val q = input.removePrefix("/").lowercase()
            state.availableCommands.filter { it.name.lowercase().contains(q) }.take(6)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top cockpit bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeColors.Surface)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onOpenDrawer, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Menu, contentDescription = "Sessions", tint = CodeColors.TextPrimary, modifier = Modifier.size(20.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { showConfigSheet = true }
                    .padding(horizontal = 4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (state.connected) CodeColors.Success else CodeColors.Warning)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = state.title.ifBlank { "SevensinsCode" },
                        color = CodeColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "$activeModelLabel · ${containerName.ifBlank { "linux" }}",
                    color = CodeColors.TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onOpenInspector, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Tune, contentDescription = "Session Inspector", tint = CodeColors.TextSecondary, modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onOpenFiles, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = "Files", tint = CodeColors.TextSecondary, modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onOpenTerminal, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Terminal, contentDescription = "Terminal", tint = CodeColors.TextSecondary, modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = CodeColors.TextSecondary, modifier = Modifier.size(19.dp))
            }
        }
        HorizontalDivider(color = CodeColors.Border, thickness = 1.dp)

        // Active goal pill if any
        if (state.activeGoal != null) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                FloatingGoalPill(
                    goal = state.activeGoal,
                    onStop = onStopGoal,
                    onResume = onResumeGoal,
                    onOpenInspector = onOpenInspector
                )
            }
        }

        // Chat feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.messages.isEmpty()) {
                item {
                    EmptyChatCockpit(
                        cwd = state.cwd,
                        onQuickAction = { onSendPrompt(it) },
                        onOpenSettings = onOpenSettings
                    )
                }
            }

            items(state.messages, key = { it.id }) { msg ->
                ChatMessageRow(msg)
            }
        }

        // Pending permission or ask_user cards
        if (state.pendingPermissions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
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

        // Slash autocomplete popup
        if (matchingSlash.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                color = CodeColors.SurfaceElevated,
                border = BorderStroke(1.dp, CodeColors.BorderStrong)
            ) {
                Column {
                    matchingSlash.forEach { cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { input = "/${cmd.name} " }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "/${cmd.name}",
                                color = CodeColors.Accent,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = cmd.description,
                                color = CodeColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Composer bar
        HorizontalDivider(color = CodeColors.Border, thickness = 1.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeColors.Surface)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                IconButton(
                    onClick = onNewSession,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "New session", tint = CodeColors.TextSecondary)
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            text = if (state.busy) "Queue steering note or /command…" else "Ask SevensinsCode or type /…",
                            color = CodeColors.TextMuted,
                            fontSize = 13.5.sp
                        )
                    },
                    maxLines = 5,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CodeColors.Accent,
                        unfocusedBorderColor = CodeColors.Border,
                        focusedContainerColor = CodeColors.Bg,
                        unfocusedContainerColor = CodeColors.Bg,
                        focusedTextColor = CodeColors.TextPrimary,
                        unfocusedTextColor = CodeColors.TextPrimary
                    )
                )
                Spacer(Modifier.width(6.dp))
                if (state.busy && input.isBlank()) {
                    Surface(
                        onClick = onCancelTurn,
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Danger
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop",
                            tint = CodeColors.TextPrimary,
                            modifier = Modifier.padding(10.dp).size(18.dp)
                        )
                    }
                } else {
                    Surface(
                        onClick = {
                            if (input.isNotBlank()) {
                                val textToSend = input
                                input = ""
                                onSendPrompt(textToSend)
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (input.isNotBlank()) CodeColors.Accent else CodeColors.SurfaceElevated
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = "Send",
                            tint = if (input.isNotBlank()) CodeColors.Bg else CodeColors.TextMuted,
                            modifier = Modifier.padding(10.dp).size(18.dp)
                        )
                    }
                }
            }
        }
    }

    if (showConfigSheet) {
        ModalBottomSheet(
            onDismissRequest = { showConfigSheet = false },
            containerColor = CodeColors.Surface,
            contentColor = CodeColors.TextPrimary
        ) {
            RuntimeConfigSheetContent(
                groups = state.configOptions,
                autoApprove = state.autoApprove,
                onSelect = onSetConfigOption,
                onSetAutoApprove = onSetAutoApprove,
                onOpenProviders = {
                    showConfigSheet = false
                    onOpenSettings()
                }
            )
        }
    }
}

@Composable
private fun ChatMessageRow(msg: ChatMessage) {
    when (msg.role) {
        MessageRole.USER -> {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CodeColors.AccentDim,
                    border = BorderStroke(1.dp, CodeColors.Accent.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = msg.text,
                        color = CodeColors.TextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
        }
        MessageRole.SYSTEM -> {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = CodeColors.SurfaceMuted,
                border = BorderStroke(1.dp, CodeColors.Border)
            ) {
                Text(
                    text = msg.text,
                    color = CodeColors.TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
        MessageRole.ASSISTANT -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
                }
                if (!msg.error.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = CodeColors.DangerDim,
                        border = BorderStroke(1.dp, CodeColors.Danger.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = msg.error,
                            color = CodeColors.Danger,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyChatCockpit(
    cwd: String,
    onQuickAction: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "SevensinsCode",
            color = CodeColors.TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = cwd.ifBlank { "/root/workspace" },
            color = CodeColors.TextMuted,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.5.sp
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("/map" to "Repo Map", "/plan" to "Plan Mode", "/review" to "Code Review", "/doctor" to "Doctor").forEach { (cmd, label) ->
                Surface(
                    onClick = { onQuickAction(cmd) },
                    shape = RoundedCornerShape(10.dp),
                    color = CodeColors.Surface,
                    border = BorderStroke(1.dp, CodeColors.Border)
                ) {
                    Text(
                        text = label,
                        color = CodeColors.TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
        Text(
            text = "Configure LLM providers in Settings",
            color = CodeColors.Accent,
            fontSize = 12.sp,
            modifier = Modifier.clickable(onClick = onOpenSettings)
        )
    }
}

@Composable
private fun RuntimeConfigSheetContent(
    groups: List<ConfigOptionGroup>,
    autoApprove: Boolean,
    onSelect: (String, String) -> Unit,
    onSetAutoApprove: (Boolean) -> Unit,
    onOpenProviders: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Runtime Configuration", color = CodeColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(
                text = "Providers",
                color = CodeColors.Accent,
                fontSize = 12.5.sp,
                modifier = Modifier.clickable(onClick = onOpenProviders)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Auto-Approve Tool Calls", color = CodeColors.TextPrimary, fontSize = 13.5.sp)
                Text("Skip interactive confirmation prompts", color = CodeColors.TextSecondary, fontSize = 11.5.sp)
            }
            Switch(checked = autoApprove, onCheckedChange = onSetAutoApprove)
        }

        groups.forEach { grp ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = grp.name.uppercase(),
                    color = CodeColors.TextMuted,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    grp.options.forEach { opt ->
                        val selected = opt.value == grp.currentValue
                        FilterChip(
                            selected = selected,
                            onClick = { onSelect(grp.id, opt.value) },
                            label = { Text(opt.name, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CodeColors.AccentDim,
                                selectedLabelColor = CodeColors.Accent,
                                containerColor = CodeColors.SurfaceElevated,
                                labelColor = CodeColors.TextSecondary
                            )
                        )
                    }
                }
            }
        }
    }
}
