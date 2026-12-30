package com.sevensins.code.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryScrollableTabRow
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AndroidStorageMode
import com.sevensins.code.data.AutomationItemData
import com.sevensins.code.data.CustomProvider
import com.sevensins.code.data.DeviceBridgeStatusData
import com.sevensins.code.data.DroidspacesStatus
import com.sevensins.code.data.ProviderApiMode
import com.sevensins.code.data.ProviderTestResult
import com.sevensins.code.data.RequestLogItemData
import com.sevensins.code.data.SearchConfigData
import com.sevensins.code.data.StructuredMemoryData
import com.sevensins.code.data.TelegramConfigData
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@Composable
fun SettingsScreen(
    providers: List<CustomProvider>,
    fallbackModels: List<String>,
    providerTestResult: ProviderTestResult?,
    telegramConfig: TelegramConfigData,
    searchConfig: SearchConfigData,
    automations: List<AutomationItemData>,
    memories: List<StructuredMemoryData>,
    requestLog: List<RequestLogItemData>,
    deviceBridge: DeviceBridgeStatusData,
    droidspacesStatus: DroidspacesStatus,
    storageMode: AndroidStorageMode,
    autoApprove: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onUpsertProvider: (id: String?, name: String, mode: ProviderApiMode, baseUrl: String, apiKey: String, extraKeys: String, modelsCsv: String, defaultModel: String, setActive: Boolean) -> Unit,
    onActivateProvider: (String) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onTestProvider: (String) -> Unit,
    onDiscoverModels: (id: String?, mode: ProviderApiMode, baseUrl: String, apiKey: String, onDiscovered: (List<String>) -> Unit) -> Unit,
    onSaveFallbackModels: (String) -> Unit,
    onSaveTelegram: (enabled: Boolean, token: String, chatIds: String, defaultCwd: String) -> Unit,
    onSaveSearchKeys: (exa: String, tavily: String, brave: String, serper: String, jina: String) -> Unit,
    onCreateAutomation: (name: String, prompt: String, cwd: String, kind: String, value: String) -> Unit,
    onToggleAutomation: (String, Boolean) -> Unit,
    onDeleteAutomation: (String) -> Unit,
    onUpsertMemory: (folder: String, scope: String, content: String, triggersCsv: String, pinned: Boolean) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onSetAutoApprove: (Boolean) -> Unit,
    onSetStorageMode: (AndroidStorageMode) -> Unit,
    onOpenContainerSetup: () -> Unit,
    onStartContainer: (String) -> Unit,
    onStopContainer: (String) -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }

    // Provider form state
    var editingId by remember { mutableStateOf<String?>(null) }
    var pName by remember { mutableStateOf("") }
    var pMode by remember { mutableStateOf(ProviderApiMode.OPENAI_COMPATIBLE) }
    var pUrl by remember { mutableStateOf("") }
    var pKey by remember { mutableStateOf("") }
    var pExtraKeys by remember { mutableStateOf("") }
    var pModels by remember { mutableStateOf("") }
    var pDefault by remember { mutableStateOf("") }
    var fallbackDraft by remember(fallbackModels) { mutableStateOf(fallbackModels.joinToString("\n")) }

    // Telegram & Search & Cron
    var tgEnabled by remember(telegramConfig) { mutableStateOf(telegramConfig.enabled) }
    var tgToken by remember { mutableStateOf("") }
    var tgIds by remember(telegramConfig) { mutableStateOf(telegramConfig.allowedChatIds.joinToString(", ")) }
    var tgCwd by remember(telegramConfig) { mutableStateOf(telegramConfig.defaultCwd) }

    var kExa by remember { mutableStateOf("") }
    var kTavily by remember { mutableStateOf("") }
    var kBrave by remember { mutableStateOf("") }
    var kSerper by remember { mutableStateOf("") }
    var kJina by remember { mutableStateOf("") }

    var cronName by remember { mutableStateOf("") }
    var cronPrompt by remember { mutableStateOf("") }
    var cronKind by remember { mutableStateOf("daily") }
    var cronValue by remember { mutableStateOf("09:00") }

    // Memory form
    var memFolder by remember { mutableStateOf("Fact") }
    var memScope by remember { mutableStateOf("global") }
    var memContent by remember { mutableStateOf("") }
    var memTriggers by remember { mutableStateOf("") }
    var memPinned by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeColors.Surface)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = CodeColors.TextPrimary)
            }
            Text("Settings", color = CodeColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = CodeColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
        }
        PrimaryScrollableTabRow(
            selectedTabIndex = tab,
            containerColor = CodeColors.Surface,
            contentColor = CodeColors.Accent,
            edgePadding = 8.dp
        ) {
            listOf("Providers", "Bot & Cron", "Memory", "Debug", "Container").forEachIndexed { idx, label ->
                Tab(selected = tab == idx, onClick = { tab = idx }, text = { Text(label, fontSize = 12.5.sp) })
            }
        }
        HorizontalDivider(color = CodeColors.Border)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tab) {
                0 -> {
                    providers.forEach { prov ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CodeColors.Surface,
                            border = BorderStroke(1.dp, if (prov.active) CodeColors.Accent else CodeColors.Border)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(prov.name + if (prov.active) " (Active)" else "", color = CodeColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        Text("${prov.apiMode.label} · ${prov.baseUrl}", color = CodeColors.TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                                        Text("Default: ${prov.defaultModel.ifBlank { "none" }} · ${prov.models.size} model(s)", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                                    }
                                    IconButton(onClick = { onDeleteProvider(prov.id) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = CodeColors.Danger, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!prov.active) {
                                        OutlinedButton(onClick = { onActivateProvider(prov.id) }) {
                                            Text("Activate", fontSize = 11.5.sp, color = CodeColors.Accent)
                                        }
                                    }
                                    OutlinedButton(onClick = { onTestProvider(prov.id) }) {
                                        Text("Test", fontSize = 11.5.sp, color = CodeColors.TextPrimary)
                                    }
                                    OutlinedButton(onClick = {
                                        editingId = prov.id
                                        pName = prov.name
                                        pMode = prov.apiMode
                                        pUrl = prov.baseUrl
                                        pKey = ""
                                        pExtraKeys = ""
                                        pModels = prov.models.joinToString("\n")
                                        pDefault = prov.defaultModel
                                    }) {
                                        Text("Edit", fontSize = 11.5.sp, color = CodeColors.TextSecondary)
                                    }
                                }
                            }
                        }
                    }

                    if (providerTestResult != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = if (providerTestResult.ok) CodeColors.SuccessDim else CodeColors.DangerDim,
                            border = BorderStroke(1.dp, if (providerTestResult.ok) CodeColors.Success else CodeColors.Danger)
                        ) {
                            Text(
                                text = (if (providerTestResult.ok) "OK" else "FAIL") +
                                    " (${providerTestResult.latencyMs}ms): ${providerTestResult.message}",
                                color = if (providerTestResult.ok) CodeColors.Success else CodeColors.Danger,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    // Add / edit provider form
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (editingId == null) "ADD PROVIDER" else "EDIT PROVIDER ($editingId)", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                            OutlinedTextField(value = pName, onValueChange = { pName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ProviderApiMode.entries.forEach { m ->
                                    FilterChip(
                                        selected = pMode == m,
                                        onClick = { pMode = m },
                                        label = { Text(m.label.substringBefore(" "), fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = CodeColors.AccentDim, selectedLabelColor = CodeColors.Accent)
                                    )
                                }
                            }
                            OutlinedTextField(value = pUrl, onValueChange = { pUrl = it }, label = { Text("Base URL (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = pKey, onValueChange = { pKey = it }, label = { Text("API Key (leave blank to keep)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = pExtraKeys, onValueChange = { pExtraKeys = it }, label = { Text("Extra rotation keys (optional, comma/newline)") }, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        onDiscoverModels(editingId, pMode, pUrl, pKey) { found ->
                                            pModels = found.joinToString("\n")
                                            if (pDefault.isBlank() && found.isNotEmpty()) pDefault = found.first()
                                        }
                                    },
                                    enabled = pUrl.isNotBlank()
                                ) {
                                    Text("Discover Models", color = CodeColors.Accent, fontSize = 12.sp)
                                }
                            }
                            OutlinedTextField(value = pModels, onValueChange = { pModels = it }, label = { Text("Models (comma or newline)") }, minLines = 2, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = pDefault, onValueChange = { pDefault = it }, label = { Text("Default model") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Button(
                                onClick = {
                                    if (pName.isNotBlank() && pUrl.isNotBlank()) {
                                        onUpsertProvider(editingId, pName.trim(), pMode, pUrl.trim(), pKey.trim(), pExtraKeys, pModels, pDefault.trim(), providers.isEmpty())
                                        editingId = null; pName = ""; pUrl = ""; pKey = ""; pExtraKeys = ""; pModels = ""; pDefault = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Save Provider", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // Fallback chain
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("FALLBACK MODEL CHAIN (provider_id::model_id)", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                            OutlinedTextField(value = fallbackDraft, onValueChange = { fallbackDraft = it }, minLines = 2, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedButton(onClick = { onSaveFallbackModels(fallbackDraft) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Save Fallback Chain", color = CodeColors.Accent)
                            }
                        }
                    }
                }

                1 -> {
                    // Telegram
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("TELEGRAM BOT", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                                Switch(checked = tgEnabled, onCheckedChange = { tgEnabled = it })
                            }
                            if (telegramConfig.hasToken) {
                                Text("Current token: ${telegramConfig.tokenPreview}", color = CodeColors.Success, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                            }
                            OutlinedTextField(value = tgToken, onValueChange = { tgToken = it }, label = { Text("Bot Token (leave blank to keep)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = tgIds, onValueChange = { tgIds = it }, label = { Text("Allowed Chat IDs (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = tgCwd, onValueChange = { tgCwd = it }, label = { Text("Default Workspace CWD") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Button(
                                onClick = { onSaveTelegram(tgEnabled, tgToken, tgIds, tgCwd); tgToken = "" },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Save Telegram Bot")
                            }
                        }
                    }

                    // Automations
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SCHEDULED AUTOMATIONS (${automations.size})", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                            automations.forEach { a ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(a.name, color = CodeColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                        Text("${a.scheduleKind} ${a.scheduleValue} · runs ${a.runCount} · ${a.lastStatus}", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                                    }
                                    Switch(checked = a.enabled, onCheckedChange = { onToggleAutomation(a.id, it) })
                                    IconButton(onClick = { onDeleteAutomation(a.id) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = CodeColors.Danger, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            OutlinedTextField(value = cronName, onValueChange = { cronName = it }, label = { Text("Job name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = cronPrompt, onValueChange = { cronPrompt = it }, label = { Text("Prompt to run") }, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value = cronKind, onValueChange = { cronKind = it }, label = { Text("daily / interval") }, singleLine = true, modifier = Modifier.weight(1f), colors = settingsFieldColors())
                                OutlinedTextField(value = cronValue, onValueChange = { cronValue = it }, label = { Text("09:00 or 30m") }, singleLine = true, modifier = Modifier.weight(1f), colors = settingsFieldColors())
                            }
                            Button(
                                onClick = {
                                    if (cronName.isNotBlank() && cronPrompt.isNotBlank()) {
                                        onCreateAutomation(cronName.trim(), cronPrompt.trim(), "", cronKind.trim(), cronValue.trim())
                                        cronName = ""; cronPrompt = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Add Automation")
                            }
                        }
                    }

                    // Search Keys
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("WEB SEARCH API KEYS", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                            OutlinedTextField(value = kExa, onValueChange = { kExa = it }, label = { Text("Exa (${if (searchConfig.exa.configured) searchConfig.exa.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = kTavily, onValueChange = { kTavily = it }, label = { Text("Tavily (${if (searchConfig.tavily.configured) searchConfig.tavily.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = kBrave, onValueChange = { kBrave = it }, label = { Text("Brave (${if (searchConfig.brave.configured) searchConfig.brave.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = kSerper, onValueChange = { kSerper = it }, label = { Text("Serper (${if (searchConfig.serper.configured) searchConfig.serper.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = kJina, onValueChange = { kJina = it }, label = { Text("Jina (${if (searchConfig.jina.configured) searchConfig.jina.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Button(
                                onClick = {
                                    onSaveSearchKeys(kExa, kTavily, kBrave, kSerper, kJina)
                                    kExa = ""; kTavily = ""; kBrave = ""; kSerper = ""; kJina = ""
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Update Search Keys")
                            }
                        }
                    }
                }

                2 -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ADD STRUCTURED MEMORY", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Fact", "Preference", "Workflow", "Pitfall").forEach { f ->
                                    FilterChip(
                                        selected = memFolder == f,
                                        onClick = { memFolder = f },
                                        label = { Text(f, fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = CodeColors.AccentDim, selectedLabelColor = CodeColors.Accent)
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("global", "project").forEach { sc ->
                                    FilterChip(
                                        selected = memScope == sc,
                                        onClick = { memScope = sc },
                                        label = { Text(sc, fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = CodeColors.AccentDim, selectedLabelColor = CodeColors.Accent)
                                    )
                                }
                            }
                            OutlinedTextField(value = memContent, onValueChange = { memContent = it }, label = { Text("Memory note") }, minLines = 2, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            OutlinedTextField(value = memTriggers, onValueChange = { memTriggers = it }, label = { Text("Triggers (comma-separated, optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = settingsFieldColors())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Pin always in prompt", color = CodeColors.TextSecondary, fontSize = 12.sp)
                                Switch(checked = memPinned, onCheckedChange = { memPinned = it })
                            }
                            Button(
                                onClick = {
                                    if (memContent.isNotBlank()) {
                                        onUpsertMemory(memFolder, memScope, memContent.trim(), memTriggers, memPinned)
                                        memContent = ""; memTriggers = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Save Memory")
                            }
                        }
                    }

                    memories.forEach { m ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CodeColors.Surface,
                            border = BorderStroke(1.dp, CodeColors.Border)
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("[${m.folder} · ${m.scope}]" + if (m.pinned) " PINNED" else "", color = CodeColors.Accent, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                                    Spacer(Modifier.height(3.dp))
                                    Text(m.content, color = CodeColors.TextPrimary, fontSize = 13.sp)
                                }
                                IconButton(onClick = { onDeleteMemory(m.id) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = CodeColors.Danger, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                3 -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = if (deviceBridge.connected) CodeColors.Success else CodeColors.TextMuted)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Android Host Device Bridge", color = CodeColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                                Text(
                                    if (deviceBridge.connected) "Online · ${deviceBridge.connectedClients} WS client(s)" else "Disconnected",
                                    color = CodeColors.TextSecondary,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    Text("RECENT LLM REQUESTS (${requestLog.size})", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp)
                    requestLog.forEach { r ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = CodeColors.Surface,
                            border = BorderStroke(1.dp, CodeColors.Border)
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("${r.providerId} :: ${r.modelId}", color = CodeColors.TextPrimary, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp)
                                Text(
                                    "in ${r.inputTokens} · out ${r.outputTokens} · cache ${r.cacheReadTokens} · TTFT ${r.firstTokenMs}ms · total ${r.durationMs}ms · ${r.status}",
                                    color = CodeColors.TextSecondary,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp
                                )
                            }
                        }
                    }
                }

                4 -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Auto-Approve Tool Calls", color = CodeColors.TextPrimary, fontSize = 13.5.sp)
                                Switch(checked = autoApprove, onCheckedChange = onSetAutoApprove)
                            }
                            Text("Active container: ${droidspacesStatus.selectedContainer.ifBlank { "none" }}", color = CodeColors.TextSecondary, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp)
                            Text("Daemon URL: ${droidspacesStatus.daemonUrl.ifBlank { "none" }}", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    AndroidStorageMode.READ_ONLY to "RO",
                                    AndroidStorageMode.READ_WRITE to "RW",
                                    AndroidStorageMode.OFF to "Off"
                                ).forEach { (m, lbl) ->
                                    FilterChip(
                                        selected = storageMode == m,
                                        onClick = { onSetStorageMode(m) },
                                        label = { Text("Storage: $lbl", fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = CodeColors.AccentDim, selectedLabelColor = CodeColors.Accent)
                                    )
                                }
                            }
                            Button(
                                onClick = onOpenContainerSetup,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg)
                            ) {
                                Text("Switch / Manage Containers")
                            }
                        }
                    }

                    droidspacesStatus.containers.forEach { c ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = CodeColors.Surface,
                            border = BorderStroke(1.dp, CodeColors.Border)
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(c.name, color = CodeColors.TextPrimary, fontWeight = FontWeight.Medium)
                                    Text(if (c.running) "running" else "stopped", color = if (c.running) CodeColors.Success else CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp)
                                }
                                if (c.running) {
                                    OutlinedButton(onClick = { onStopContainer(c.name) }) {
                                        Text("Stop", color = CodeColors.Danger, fontSize = 11.5.sp)
                                    }
                                } else {
                                    OutlinedButton(onClick = { onStartContainer(c.name) }) {
                                        Text("Start", color = CodeColors.Success, fontSize = 11.5.sp)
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
private fun settingsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = CodeColors.Accent,
    unfocusedBorderColor = CodeColors.Border,
    focusedTextColor = CodeColors.TextPrimary,
    unfocusedTextColor = CodeColors.TextPrimary,
    focusedLabelColor = CodeColors.Accent,
    unfocusedLabelColor = CodeColors.TextMuted
)
