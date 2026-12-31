package com.sevensins.code.ui.settings

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AndroidStorageMode
import com.sevensins.code.data.AppFontFamily
import com.sevensins.code.data.AutomationItemData
import com.sevensins.code.data.ChatDensity
import com.sevensins.code.data.CodeFontFamily
import com.sevensins.code.data.ConfigFileData
import com.sevensins.code.data.DroidspacesStatus
import com.sevensins.code.data.EcosystemOverviewData
import com.sevensins.code.data.SearchConfigData
import com.sevensins.code.data.StructuredMemoryData
import com.sevensins.code.data.TelegramConfigData
import com.sevensins.code.data.ThemeMode
import com.sevensins.code.data.ThemePalette
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.FormChoiceChips
import com.sevensins.code.ui.theme.FormList
import com.sevensins.code.ui.theme.FormPrimaryButton
import com.sevensins.code.ui.theme.FormSegmentBar
import com.sevensins.code.ui.theme.FormStatusChip
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.FormTonalButton
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import kotlinx.coroutines.launch
import java.util.Locale

// All pages below are composed ONLY from FormKit (ui/theme/FormKit.kt) so every settings
// screen shares the "Add Provider" look. Add new pages the same way.

// ─── Config & AGENTS.md ─────────────────────────────────────────────────────

@Composable
internal fun ConfigEditorSettingsPage(
    configFile: ConfigFileData,
    onLoad: (String) -> Unit,
    onSave: (target: String, content: String) -> Unit,
    onDelete: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var confirmDelete by remember { mutableStateOf(false) }
    var activeTarget by remember { mutableStateOf("sevensinscode") }
    var draft by remember(configFile.target, configFile.content) { mutableStateOf(configFile.content) }

    LaunchedEffect(activeTarget) { onLoad(activeTarget) }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete file?") },
            text = { Text(configFile.path.ifBlank { activeTarget }) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(activeTarget)
                    confirmDelete = false
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }

    FormList {
        section("File") {
            FormSegmentBar(
                options = listOf("sevensinscode" to "Config", "agents" to "AGENTS.md", "mcp" to "MCP"),
                selected = activeTarget,
                onSelect = { activeTarget = it }
            )
        }
        section("Content") {
            Text(
                text = configFile.path.ifBlank { activeTarget } + if (configFile.exists) "" else "  (not created yet)",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
            FormTextField(
                value = draft,
                placeholder = "File content",
                mono = true,
                singleLine = false,
                minLines = 10,
                maxLines = 22,
                onValueChange = { draft = it }
            )
        }
        footer {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormTonalButton("Reload", onClick = { onLoad(activeTarget) }, modifier = Modifier.weight(1f), icon = Icons.Rounded.Refresh)
                FormPrimaryButton("Save", onClick = { onSave(activeTarget, draft) }, modifier = Modifier.weight(1f), icon = Icons.Rounded.Check)
            }
            if (configFile.exists) {
                FormTonalButton("Delete file", onClick = { confirmDelete = true }, icon = Icons.Rounded.Delete, destructive = true)
            }
        }
    }
}

// ─── Memory ─────────────────────────────────────────────────────────────────

@Composable
internal fun MemorySettingsPage(
    memories: List<StructuredMemoryData>,
    onUpsertMemory: (folder: String, scope: String, content: String, triggersCsv: String, pinned: Boolean) -> Unit,
    onDeleteMemory: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var memFolder by remember { mutableStateOf("Fact") }
    var memScope by remember { mutableStateOf("global") }
    var memContent by remember { mutableStateOf("") }
    var memTriggers by remember { mutableStateOf("") }
    var memPinned by remember { mutableStateOf(false) }

    FormList {
        section("Type") {
            FormChoiceChips(
                options = listOf("Fact", "Preference", "Workflow", "Pitfall").map { it to it },
                selected = memFolder,
                onSelect = { memFolder = it }
            )
        }
        section("Scope") {
            FormSegmentBar(
                options = listOf("global" to "Global", "project" to "This project"),
                selected = memScope,
                onSelect = { memScope = it }
            )
        }
        section("Memory note") {
            FormTextField(memContent, "What should I remember?", singleLine = false, minLines = 3, maxLines = 8) { memContent = it }
        }
        section("Trigger keywords") {
            FormTextField(memTriggers, "Optional, comma-separated") { memTriggers = it }
        }
        switchRow("Pin always in prompt", "Always include this note, ignoring triggers", memPinned) { memPinned = it }
        footer {
            FormPrimaryButton(
                label = "Save memory",
                enabled = memContent.isNotBlank(),
                icon = Icons.Rounded.Check,
                onClick = {
                    onUpsertMemory(memFolder, memScope, memContent.trim(), memTriggers, memPinned)
                    memContent = ""
                    memTriggers = ""
                }
            )
        }
    }

    if (memories.isNotEmpty()) {
        ExpressiveSectionLabel("Saved memories (${memories.size})")
        FormList {
            memories.forEach { m ->
                section {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "${m.folder} · ${m.scope}" + if (m.pinned) " · Pinned" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = scheme.primary
                            )
                            Text(m.content, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                        }
                        IconButton(onClick = { onDeleteMemory(m.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error)
                        }
                    }
                }
            }
        }
    }
}

// ─── Web Search keys ────────────────────────────────────────────────────────

@Composable
internal fun SearchKeysSettingsPage(
    searchConfig: SearchConfigData,
    onSaveSearchKeys: (exa: String, tavily: String, brave: String, serper: String, jina: String) -> Unit
) {
    val drafts = remember { mutableStateMapOf<String, String>() }
    val rows = listOf(
        Triple("Exa", "exa", searchConfig.exa),
        Triple("Tavily", "tavily", searchConfig.tavily),
        Triple("Brave", "brave", searchConfig.brave),
        Triple("Serper", "serper", searchConfig.serper),
        Triple("Jina", "jina", searchConfig.jina)
    )

    FormList {
        rows.forEach { (label, key, status) ->
            section(
                title = label,
                actions = {
                    FormStatusChip(if (status.configured) status.preview.ifBlank { "Set" } else "Not set", status.configured)
                }
            ) {
                FormTextField(
                    value = drafts[key].orEmpty(),
                    placeholder = if (status.configured) "Paste new key to replace" else "Paste API key",
                    password = true,
                    mono = true,
                    onValueChange = { drafts[key] = it }
                )
            }
        }
        footer {
            FormPrimaryButton(
                label = "Update search keys",
                icon = Icons.Rounded.Check,
                onClick = {
                    onSaveSearchKeys(
                        drafts["exa"].orEmpty(),
                        drafts["tavily"].orEmpty(),
                        drafts["brave"].orEmpty(),
                        drafts["serper"].orEmpty(),
                        drafts["jina"].orEmpty()
                    )
                    drafts.clear()
                }
            )
        }
    }
}

// ─── MCP servers ────────────────────────────────────────────────────────────

@Composable
internal fun McpSettingsPage(
    ecosystem: EcosystemOverviewData,
    onUpsertMcp: (name: String, transport: String, command: String, argsText: String, url: String) -> Unit,
    onDeleteMcp: (String) -> Unit,
    onReloadMcp: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var name by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf("stdio") }
    var command by remember { mutableStateOf("") }
    var args by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    if (ecosystem.mcpServers.isNotEmpty()) {
        ExpressiveSectionLabel("Servers (${ecosystem.mcpServers.size})")
        FormList {
            ecosystem.mcpServers.forEach { srv ->
                section {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${srv.name} (${srv.transport})", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                            Text(srv.target, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onDeleteMcp(srv.name) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error)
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
                selected = transport,
                onSelect = { transport = it }
            )
        }
        section("Server name") { FormTextField(name, "my-server") { name = it } }
        if (transport == "stdio") {
            section("Command") { FormTextField(command, "npx", mono = true) { command = it } }
            section("Arguments") { FormTextField(args, "-y @scope/server (space-separated)", mono = true) { args = it } }
        } else {
            section("URL") { FormTextField(url, "https://example.com/mcp", mono = true) { url = it } }
        }
        footer {
            FormPrimaryButton(
                label = "Add MCP server",
                enabled = name.isNotBlank(),
                icon = Icons.Rounded.Add,
                onClick = {
                    onUpsertMcp(name.trim(), transport, command.trim(), args.trim(), url.trim())
                    name = ""
                    command = ""
                    args = ""
                    url = ""
                }
            )
            FormTonalButton("Reload all MCP tools", onClick = onReloadMcp, icon = Icons.Rounded.Refresh)
        }
    }
}

// ─── Telegram ───────────────────────────────────────────────────────────────

@Composable
internal fun TelegramSettingsPage(
    telegramConfig: TelegramConfigData,
    onSaveTelegram: (enabled: Boolean, token: String, chatIds: String, defaultCwd: String) -> Unit
) {
    var tgEnabled by remember(telegramConfig) { mutableStateOf(telegramConfig.enabled) }
    var tgToken by remember { mutableStateOf("") }
    var tgIds by remember(telegramConfig) { mutableStateOf(telegramConfig.allowedChatIds.joinToString(", ")) }
    var tgCwd by remember(telegramConfig) { mutableStateOf(telegramConfig.defaultCwd) }

    FormList {
        switchRow("Enable Telegram bot", "Control this Linux agent remotely from Telegram", tgEnabled) { tgEnabled = it }
        section(
            title = "Bot token",
            actions = {
                if (telegramConfig.hasToken) FormStatusChip(telegramConfig.tokenPreview.ifBlank { "Saved" }, true)
            }
        ) {
            FormTextField(
                value = tgToken,
                placeholder = if (telegramConfig.hasToken) "Leave blank to keep current token" else "123456:ABC-DEF…",
                password = true,
                mono = true,
                onValueChange = { tgToken = it }
            )
        }
        section("Allowed chat IDs") { FormTextField(tgIds, "Comma-separated", mono = true) { tgIds = it } }
        section("Default workspace path") { FormTextField(tgCwd, "/root/workspace", mono = true) { tgCwd = it } }
        footer {
            FormPrimaryButton(
                label = "Save Telegram settings",
                icon = Icons.Rounded.Check,
                onClick = {
                    onSaveTelegram(tgEnabled, tgToken, tgIds, tgCwd)
                    tgToken = ""
                }
            )
        }
    }
}

// ─── Scheduled tasks ────────────────────────────────────────────────────────

@Composable
internal fun AutomationsSettingsPage(
    automations: List<AutomationItemData>,
    onCreateAutomation: (name: String, prompt: String, cwd: String, kind: String, value: String) -> Unit,
    onToggleAutomation: (String, Boolean) -> Unit,
    onDeleteAutomation: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var cronName by remember { mutableStateOf("") }
    var cronPrompt by remember { mutableStateOf("") }
    var cronKind by remember { mutableStateOf("daily") }
    var cronValue by remember { mutableStateOf("09:00") }

    if (automations.isNotEmpty()) {
        ExpressiveSectionLabel("Tasks (${automations.size})")
        FormList {
            automations.forEach { a ->
                section {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(a.name, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                            Text(
                                "${a.scheduleKind} ${a.scheduleValue} · runs ${a.runCount} · ${a.lastStatus}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = a.enabled, onCheckedChange = { onToggleAutomation(a.id, it) })
                        IconButton(onClick = { onDeleteAutomation(a.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error)
                        }
                    }
                }
            }
        }
    }

    ExpressiveSectionLabel("Add scheduled task")
    FormList {
        section("Task name") { FormTextField(cronName, "Nightly review") { cronName = it } }
        section("Prompt to run") {
            FormTextField(cronPrompt, "What should the agent do?", singleLine = false, minLines = 3, maxLines = 8) { cronPrompt = it }
        }
        section("Schedule") {
            FormSegmentBar(
                options = listOf("daily" to "Daily", "interval" to "Interval"),
                selected = cronKind,
                onSelect = { next ->
                    if (next != cronKind) {
                        cronKind = next
                        cronValue = if (next == "daily") "09:00" else "30m"
                    }
                }
            )
            FormTextField(
                value = cronValue,
                placeholder = if (cronKind == "daily") "09:00" else "30m",
                mono = true,
                onValueChange = { cronValue = it }
            )
        }
        footer {
            FormPrimaryButton(
                label = "Create scheduled task",
                enabled = cronName.isNotBlank() && cronPrompt.isNotBlank(),
                icon = Icons.Rounded.Add,
                onClick = {
                    onCreateAutomation(cronName.trim(), cronPrompt.trim(), "", cronKind.trim(), cronValue.trim())
                    cronName = ""
                    cronPrompt = ""
                }
            )
        }
    }
}

// ─── Voice ──────────────────────────────────────────────────────────────────

@Composable
internal fun VoiceSettingsPage(
    ttsAutoSpeak: Boolean,
    ttsSpeechRate: Float,
    onSetTtsAutoSpeak: (Boolean) -> Unit,
    onSetTtsSpeechRate: (Float) -> Unit,
    onTestTts: (String) -> Unit
) {
    FormList {
        switchRow("Auto-read assistant replies", "Automatically speak completed replies using Android TTS", ttsAutoSpeak, onSetTtsAutoSpeak)
        section("Speech rate: ${String.format(Locale.US, "%.2fx", ttsSpeechRate)}") {
            Slider(value = ttsSpeechRate, onValueChange = onSetTtsSpeechRate, valueRange = 0.6f..1.8f)
        }
        footer {
            FormTonalButton(
                label = "Test speech output",
                icon = Icons.Rounded.PlayArrow,
                onClick = { onTestTts("SevensinsCode voice engine ready on Linux.") }
            )
        }
    }
}

// ─── Appearance ─────────────────────────────────────────────────────────────

@Composable
internal fun AppearanceSettingsPage(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    themePalette: ThemePalette,
    appFontFamily: AppFontFamily,
    codeFontFamily: CodeFontFamily,
    chatDensity: ChatDensity,
    chatFontSizeSp: Float,
    codeFontSizeSp: Float,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetThemePalette: (ThemePalette) -> Unit,
    onSetAppFontFamily: (AppFontFamily) -> Unit,
    onSetCodeFontFamily: (CodeFontFamily) -> Unit,
    onSetChatDensity: (ChatDensity) -> Unit,
    onSetChatFontSize: (Float) -> Unit,
    onSetCodeFontSize: (Float) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    FormList {
        section("Theme mode") {
            FormSegmentBar(ThemeMode.entries.map { it to it.label }, themeMode, onSetThemeMode)
        }
        switchRow(
            title = "Wallpaper dynamic color",
            subtitle = "Use Material You colors from your Android wallpaper (Android 12+)",
            checked = dynamicColor,
            onCheckedChange = onSetDynamicColor
        )
        if (!dynamicColor) {
            section("Color palette") {
                FormChoiceChips(ThemePalette.entries.map { it to it.label }, themePalette, onSetThemePalette)
            }
        }
        section("App font") {
            FormChoiceChips(AppFontFamily.entries.map { it to it.label }, appFontFamily, onSetAppFontFamily)
            Text(
                text = if (appFontFamily == AppFontFamily.SYSTEM) {
                    "Uses your Android system font across menus and chat."
                } else {
                    "The quick brown fox jumps over the lazy dog · 0123456789"
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
        section("Code font") {
            FormSegmentBar(CodeFontFamily.entries.map { it to it.label }, codeFontFamily, onSetCodeFontFamily)
        }
        section("Chat density") {
            FormSegmentBar(ChatDensity.entries.map { it to it.label }, chatDensity, onSetChatDensity)
        }
        section("Chat text size: ${chatFontSizeSp.toInt()}sp") {
            Slider(value = chatFontSizeSp, onValueChange = onSetChatFontSize, valueRange = 13f..19f)
        }
        section("Code block font size: ${codeFontSizeSp.toInt()}sp") {
            Slider(value = codeFontSizeSp, onValueChange = onSetCodeFontSize, valueRange = 10f..16f)
        }
    }
}

// ─── Backup & Export ────────────────────────────────────────────────────────

@Composable
internal fun BackupSettingsPage(
    onExportBackupJson: () -> String,
    onImportBackupJson: (String) -> Unit
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var importDraft by remember { mutableStateOf("") }

    FormList {
        section("Export") {
            Text(
                text = "Local preferences and saved answers as JSON.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FormPrimaryButton(
                label = "Copy backup JSON to clipboard",
                icon = Icons.Rounded.ContentCopy,
                onClick = {
                    val json = onExportBackupJson()
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("sevensinscode-backup", json)))
                    }
                }
            )
        }
        section("Import") {
            FormTextField(
                value = importDraft,
                placeholder = "Paste backup JSON here",
                mono = true,
                singleLine = false,
                minLines = 4,
                maxLines = 10,
                onValueChange = { importDraft = it }
            )
            FormTonalButton(
                label = "Restore backup",
                enabled = importDraft.isNotBlank(),
                icon = Icons.Rounded.Restore,
                onClick = {
                    onImportBackupJson(importDraft)
                    importDraft = ""
                }
            )
        }
    }
}

// ─── Container Setup ────────────────────────────────────────────────────────

@Composable
internal fun ContainerSettingsPage(
    status: DroidspacesStatus,
    storageMode: AndroidStorageMode,
    onSetStorageMode: (AndroidStorageMode) -> Unit,
    onOpenContainerSetup: () -> Unit,
    onStartContainer: (String) -> Unit,
    onStopContainer: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current

    FormList {
        section("Active container") {
            Text(
                text = status.selectedContainer.ifBlank { "None" },
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurface
            )
            Text(
                text = status.daemonUrl.ifBlank { "Not connected" },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant
            )
        }
        section("Android storage access") {
            FormSegmentBar(
                options = listOf(
                    AndroidStorageMode.READ_ONLY to "Read-Only",
                    AndroidStorageMode.READ_WRITE to "Read-Write",
                    AndroidStorageMode.OFF to "Off"
                ),
                selected = storageMode,
                onSelect = onSetStorageMode
            )
        }
        footer {
            FormPrimaryButton("Switch or provision container", onClick = onOpenContainerSetup)
        }
    }

    if (status.containers.isNotEmpty()) {
        ExpressiveSectionLabel("Containers")
        FormList {
            status.containers.forEach { c ->
                section {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                            Text(
                                text = (if (c.running) "Running" else "Stopped") + (c.daemonPort?.let { " · port $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (c.running) statusColors.success else scheme.onSurfaceVariant
                            )
                        }
                        if (c.running) {
                            FormTonalButton("Stop", onClick = { onStopContainer(c.name) }, modifier = Modifier.padding(start = 8.dp), destructive = true)
                        } else {
                            FormTonalButton("Start", onClick = { onStartContainer(c.name) }, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}
