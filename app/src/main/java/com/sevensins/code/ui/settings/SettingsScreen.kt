package com.sevensins.code.ui.settings

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AgyOAuthStateData
import com.sevensins.code.data.AgyOverviewData
import com.sevensins.code.data.AgyQuotaData
import com.sevensins.code.data.AndroidStorageMode
import com.sevensins.code.data.AutomationItemData
import com.sevensins.code.data.ChatDensity
import com.sevensins.code.data.ConfigFileData
import com.sevensins.code.data.CustomProvider
import com.sevensins.code.data.DeviceBridgeStatusData
import com.sevensins.code.data.DroidspacesStatus
import com.sevensins.code.data.EcosystemOverviewData
import com.sevensins.code.data.EnvDoctorData
import com.sevensins.code.data.EnvToolCheck
import com.sevensins.code.data.EnvToolJobData
import com.sevensins.code.data.HookItemData
import com.sevensins.code.data.InfiniteOptionsData
import com.sevensins.code.data.InfiniteOverviewData
import com.sevensins.code.data.ProviderApiMode
import com.sevensins.code.data.ProviderCustomHeader
import com.sevensins.code.data.ProviderTestResult
import com.sevensins.code.data.RepoMapData
import com.sevensins.code.data.RequestLogItemData
import com.sevensins.code.data.SearchConfigData
import com.sevensins.code.data.StructuredMemoryData
import com.sevensins.code.data.TelegramConfigData
import com.sevensins.code.data.ThemeMode
import com.sevensins.code.data.ThemePalette
import com.sevensins.code.ui.theme.BadgeTone
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveNavRow
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.ExpressiveSegment
import com.sevensins.code.ui.theme.ExpressiveSwitchRow
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.SettingsSegmentGap
import kotlinx.coroutines.launch
import java.util.Locale

enum class SettingsPage(
    val title: String,
    val subtitle: String,
    val group: String,
    val icon: ImageVector,
    val keywords: String
) {
    MODELS("Models & Providers", "Agy Account, Custom Providers & OpenCode Infinite", "AI Models", Icons.Rounded.AutoAwesome, "models providers agy antigravity account google oauth usage quota backup restore api key openai anthropic gemini infinite warp tor fallback discover test"),
    CODING("Coding & Agent", "Auto-approve, skills & lifecycle hooks", "Your Assistant", Icons.Rounded.Code, "coding agent skills hooks approval behavior auto approve"),
    CONFIG_EDITOR("Config & AGENTS.md", "Edit sevensinscode.json, AGENTS.md & mcp.json", "Your Assistant", Icons.Rounded.Description, "config json sevensinscode agents md mcp editor instructions"),
    CODE_INTEL("Code Intelligence", "Live repository symbol map for current workspace", "Your Assistant", Icons.Rounded.AccountTree, "codegraph repo map symbols index intelligence"),
    MEMORY("Memory", "Saved facts, preferences, workflows & project notes", "Your Assistant", Icons.Rounded.Psychology, "memory remember facts preferences pinned triggers"),
    VOICE("Voice & Speech", "Voice input & Android text-to-speech read aloud", "Your Assistant", Icons.Rounded.Mic, "voice speech tts read aloud microphone rate"),
    SEARCH("Web Search", "Exa, Tavily, Brave, Serper & Jina search keys", "Integrations", Icons.Rounded.Language, "web search exa tavily brave serper jina keys"),
    MCP("MCP Servers", "Connect stdio and HTTP Model Context Protocol tools", "Integrations", Icons.Rounded.Extension, "mcp servers tools stdio http integrations"),
    TELEGRAM("Telegram Bot", "Remote control your Linux agent from Telegram", "Integrations", Icons.AutoMirrored.Rounded.Send, "telegram bot token chat ids gateway"),
    AUTOMATIONS("Scheduled Tasks", "Recurring daily and interval autonomous prompts", "Integrations", Icons.Rounded.Schedule, "cron scheduled tasks automations timer"),
    APPEARANCE("Appearance", "Theme mode, Material You, palette, density & code size", "Look & Feel", Icons.Rounded.Palette, "theme dark light amoled dynamic color wallpaper palette density font"),
    PRIVACY("Privacy & Security", "Hide app preview in Android Recents (FLAG_SECURE)", "Device & Privacy", Icons.Rounded.Lock, "privacy security flag secure screenshot recents"),
    BACKUP("Backup & Export", "Export or restore local settings & saved answers JSON", "Device & Privacy", Icons.Rounded.Backup, "backup export import json transfer restore"),
    CONTAINER("Container Setup", "Active container, storage mount, start & stop containers", "Linux Engine & Device", Icons.Rounded.Dns, "droidspaces container setup linux storage mount port root"),
    LINUX_TOOLS("Linux Tools", "Install, update & manage Linux environment packages", "Linux Engine & Device", Icons.Rounded.Build, "linux tools packages apt npm doctor git rg fd jq python node cargo sqlite chromium playwright update install"),
    DEBUG("Device Bridge & Debug", "Reverse-RPC status, usage stats & LLM request log", "Linux Engine & Device", Icons.Rounded.BugReport, "debug request log device bridge rpc tokens latency stats")
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    initialPage: SettingsPage? = null,
    agyOverview: AgyOverviewData,
    agyOAuth: AgyOAuthStateData,
    agyQuota: AgyQuotaData,
    providers: List<CustomProvider>,
    fallbackModels: List<String>,
    infiniteOverview: InfiniteOverviewData,
    checkingInfiniteUpdates: Boolean,
    ecosystem: EcosystemOverviewData,
    repoMap: RepoMapData,
    hooks: List<HookItemData>,
    telegramConfig: TelegramConfigData,
    searchConfig: SearchConfigData,
    automations: List<AutomationItemData>,
    memories: List<StructuredMemoryData>,
    requestLog: List<RequestLogItemData>,
    deviceBridge: DeviceBridgeStatusData,
    droidspacesStatus: DroidspacesStatus,
    envDoctor: EnvDoctorData,
    envToolJobs: Map<String, EnvToolJobData>,
    checkingToolUpdates: Boolean,
    configFile: ConfigFileData,
    storageMode: AndroidStorageMode,
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    themePalette: ThemePalette,
    chatDensity: ChatDensity,
    codeFontSizeSp: Float,
    hideScreenPreview: Boolean,
    ttsAutoSpeak: Boolean,
    ttsSpeechRate: Float,
    autoApprove: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onLoadTools: () -> Unit,
    onCheckToolUpdates: () -> Unit,
    onRunToolAction: (toolId: String, action: String) -> Unit,
    onOpenStats: () -> Unit,
    onLoadConfigFile: (String) -> Unit,
    onSaveConfigFile: (target: String, content: String) -> Unit,
    onDeleteConfigFile: (String) -> Unit,
    onTestTts: (String) -> Unit,
    onExportBackupJson: () -> String,
    onImportBackupJson: (String) -> Unit,
    onUpsertProvider: (id: String?, name: String, mode: ProviderApiMode, baseUrl: String, apiKey: String, extraKeys: String, headers: List<ProviderCustomHeader>, models: List<String>, defaultModel: String) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onTestProvider: suspend (String) -> ProviderTestResult,
    onDiscoverModels: suspend (id: String?, mode: ProviderApiMode, baseUrl: String, apiKey: String, headers: List<ProviderCustomHeader>) -> ProviderTestResult,
    onSaveFallbackModels: (String) -> Unit,
    onRefreshAgy: () -> Unit,
    onSwitchAgyAccount: (String) -> Unit,
    onLogoutAgyAccount: (String) -> Unit,
    onFetchAgyUsage: (String?) -> Unit,
    onStartAgyOAuth: () -> Unit,
    onSubmitAgyOAuthCode: (String) -> Unit,
    onCancelAgyOAuth: () -> Unit,
    onBackupAgyVault: () -> Unit,
    onRestoreAgyVault: () -> Unit,
    onRefreshInfinite: (Boolean) -> Unit,
    onRunInfiniteAction: (String) -> Unit,
    onStartInfiniteSidecar: () -> Unit,
    onStopInfiniteSidecar: () -> Unit,
    onSetInfiniteMode: (String) -> Unit,
    onInfiniteNewIp: () -> Unit,
    onInfiniteCheckIp: () -> Unit,
    onInfiniteClearBurned: () -> Unit,
    onInfiniteCancelRotation: () -> Unit,
    onInfiniteAutoConnect: () -> Unit,
    onRefreshInfiniteModels: () -> Unit,
    onSaveInfiniteOptions: (InfiniteOptionsData) -> Unit,
    onResetInfiniteDefaults: () -> Unit,
    onFetchInfiniteProxyList: suspend (String) -> Result<String>,
    onLoadInfiniteDiagnostics: suspend () -> Result<String>,
    onUpsertMcp: (name: String, transport: String, command: String, argsText: String, url: String) -> Unit,
    onDeleteMcp: (String) -> Unit,
    onReloadMcp: () -> Unit,
    onSaveTelegram: (enabled: Boolean, token: String, chatIds: String, defaultCwd: String) -> Unit,
    onSaveSearchKeys: (exa: String, tavily: String, brave: String, serper: String, jina: String) -> Unit,
    onCreateAutomation: (name: String, prompt: String, cwd: String, kind: String, value: String) -> Unit,
    onToggleAutomation: (String, Boolean) -> Unit,
    onDeleteAutomation: (String) -> Unit,
    onUpsertMemory: (folder: String, scope: String, content: String, triggersCsv: String, pinned: Boolean) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onSetAutoApprove: (Boolean) -> Unit,
    onSetStorageMode: (AndroidStorageMode) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetThemePalette: (ThemePalette) -> Unit,
    onSetChatDensity: (ChatDensity) -> Unit,
    onSetCodeFontSize: (Float) -> Unit,
    onSetHideScreenPreview: (Boolean) -> Unit,
    onSetTtsAutoSpeak: (Boolean) -> Unit,
    onSetTtsSpeechRate: (Float) -> Unit,
    onOpenContainerSetup: () -> Unit,
    onStartContainer: (String) -> Unit,
    onStopContainer: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var currentPage by remember(initialPage) { mutableStateOf(initialPage) }
    var modelsSubRoute by remember(initialPage) { mutableStateOf(ModelsSubRoute.HUB) }
    var editingProvider by remember { mutableStateOf<CustomProvider?>(null) }
    var showAddAgyDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var importDraft by remember { mutableStateOf("") }

    fun navigateBackOneStep() {
        if (currentPage == SettingsPage.MODELS && modelsSubRoute != ModelsSubRoute.HUB) {
            modelsSubRoute = when (modelsSubRoute) {
                ModelsSubRoute.PROVIDER_EDITOR -> ModelsSubRoute.CUSTOM_PROVIDERS
                else -> ModelsSubRoute.HUB
            }
        } else if (currentPage != null) {
            currentPage = null
            modelsSubRoute = ModelsSubRoute.HUB
        } else {
            onBack()
        }
    }

    BackHandler(enabled = currentPage != null) {
        navigateBackOneStep()
    }

    val topTitle = when {
        currentPage == SettingsPage.MODELS -> when (modelsSubRoute) {
            ModelsSubRoute.HUB -> "Models & Providers"
            ModelsSubRoute.AGY_ACCOUNTS -> "Agy Account"
            ModelsSubRoute.CUSTOM_PROVIDERS -> "Custom Provider"
            ModelsSubRoute.PROVIDER_EDITOR -> if (editingProvider == null) "Add Provider" else "Edit Provider"
            ModelsSubRoute.OPENCODE_INFINITE -> "OpenCode Infinite"
        }
        else -> currentPage?.title ?: "Settings"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = ::navigateBackOneStep) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onSurface)
            }
            Text(topTitle, style = MaterialTheme.typography.titleLarge, color = scheme.onSurface, modifier = Modifier.weight(1f).padding(start = 4.dp))
            if (currentPage == SettingsPage.MODELS && modelsSubRoute == ModelsSubRoute.AGY_ACCOUNTS) {
                Button(
                    onClick = { showAddAgyDialog = true },
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.padding(end = 6.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            } else if (currentPage == SettingsPage.MODELS && modelsSubRoute == ModelsSubRoute.CUSTOM_PROVIDERS) {
                Button(
                    onClick = {
                        editingProvider = null
                        modelsSubRoute = ModelsSubRoute.PROVIDER_EDITOR
                    },
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.padding(end = 6.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            } else {
                IconButton(onClick = {
                    if (currentPage == SettingsPage.MODELS && modelsSubRoute == ModelsSubRoute.OPENCODE_INFINITE) {
                        onRefreshInfinite(true)
                    } else {
                        onRefresh()
                    }
                }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = scheme.onSurfaceVariant)
                }
            }
        }

        if (currentPage == null) {
            val filteredPages = remember(searchQuery) {
                val q = searchQuery.trim().lowercase()
                if (q.isEmpty()) SettingsPage.entries
                else SettingsPage.entries.filter {
                    it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q) || it.keywords.contains(q)
                }
            }
            val grouped = remember(filteredPages) { filteredPages.groupBy { it.group }.entries.toList() }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                item(key = "search") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search settings…") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Rounded.Close, contentDescription = "Clear") }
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

                grouped.forEachIndexed { grpIdx, (groupTitle, pages) ->
                    item(key = "group_$groupTitle") {
                        val tone = BadgeTone.entries[grpIdx % BadgeTone.entries.size]
                        Column {
                            ExpressiveSectionLabel(groupTitle)
                            Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                                pages.forEachIndexed { idx, page ->
                                    val badge = when (page) {
                                        SettingsPage.MODELS -> {
                                            val total = providers.size +
                                                (if (infiniteOverview.installed) 1 else 0) +
                                                (if (agyOverview.accounts.isNotEmpty()) 1 else 0)
                                            if (total > 0) "$total" else "Setup"
                                        }
                                        SettingsPage.MCP -> if (ecosystem.mcpServers.isNotEmpty()) "${ecosystem.mcpServers.size}" else null
                                        SettingsPage.MEMORY -> if (memories.isNotEmpty()) "${memories.size}" else null
                                        SettingsPage.AUTOMATIONS -> if (automations.isNotEmpty()) "${automations.size}" else null
                                        SettingsPage.TELEGRAM -> if (telegramConfig.enabled) "On" else null
                                        SettingsPage.CONTAINER -> droidspacesStatus.selectedContainer.ifBlank { null }
                                        else -> null
                                    }
                                    ExpressiveNavRow(
                                        index = idx,
                                        count = pages.size,
                                        title = page.title,
                                        subtitle = page.subtitle,
                                        icon = page.icon,
                                        tone = tone,
                                        badgeText = badge,
                                        onClick = { currentPage = page }
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "bottom_pad") { Spacer(Modifier.height(16.dp)) }
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (currentPage) {
                SettingsPage.MODELS -> when (modelsSubRoute) {
                    ModelsSubRoute.HUB -> ModelsProvidersHubPage(
                        agyOverview = agyOverview,
                        providers = providers,
                        fallbackModels = fallbackModels,
                        infinite = infiniteOverview,
                        infiniteJob = envToolJobs["opencode-infinite"],
                        checkingInfiniteUpdates = checkingInfiniteUpdates,
                        onOpenAgyAccounts = { modelsSubRoute = ModelsSubRoute.AGY_ACCOUNTS },
                        onOpenCustomProviders = { modelsSubRoute = ModelsSubRoute.CUSTOM_PROVIDERS },
                        onOpenInfiniteSetup = { modelsSubRoute = ModelsSubRoute.OPENCODE_INFINITE },
                        onCheckInfiniteUpdates = { onRefreshInfinite(true) },
                        onRunInfiniteAction = onRunInfiniteAction,
                        onSaveFallbackModels = onSaveFallbackModels
                    )

                    ModelsSubRoute.AGY_ACCOUNTS -> AgyAccountsPage(
                        overview = agyOverview,
                        oauth = agyOAuth,
                        quota = agyQuota,
                        showAddDialog = showAddAgyDialog,
                        onDismissAddDialog = { showAddAgyDialog = false },
                        onOpenAddDialog = { showAddAgyDialog = true },
                        onRefresh = onRefreshAgy,
                        onSwitchAccount = onSwitchAgyAccount,
                        onLogoutAccount = onLogoutAgyAccount,
                        onFetchUsage = onFetchAgyUsage,
                        onStartOAuth = onStartAgyOAuth,
                        onSubmitOAuthCode = onSubmitAgyOAuthCode,
                        onCancelOAuth = onCancelAgyOAuth,
                        onBackupVault = onBackupAgyVault,
                        onRestoreVault = onRestoreAgyVault
                    )

                    ModelsSubRoute.CUSTOM_PROVIDERS -> CustomProvidersListPage(
                        providers = providers,
                        onAddProvider = {
                            editingProvider = null
                            modelsSubRoute = ModelsSubRoute.PROVIDER_EDITOR
                        },
                        onEditProvider = { prov ->
                            editingProvider = prov
                            modelsSubRoute = ModelsSubRoute.PROVIDER_EDITOR
                        },
                        onDeleteProvider = onDeleteProvider,
                        onTestProvider = onTestProvider,
                        onQuickPickModels = { prov, picked ->
                            val defModel = prov.defaultModel.takeIf { it in picked } ?: picked.firstOrNull().orEmpty()
                            onUpsertProvider(
                                prov.id,
                                prov.name,
                                prov.apiMode,
                                prov.baseUrl,
                                "",
                                "",
                                prov.headers,
                                picked,
                                defModel
                            )
                        }
                    )

                    ModelsSubRoute.PROVIDER_EDITOR -> CustomProviderEditorPage(
                        provider = editingProvider,
                        onBack = { modelsSubRoute = ModelsSubRoute.CUSTOM_PROVIDERS },
                        onDiscover = onDiscoverModels,
                        onSave = { id, name, mode, baseUrl, apiKey, extraKeys, headers, models, defaultModel ->
                            onUpsertProvider(id, name, mode, baseUrl, apiKey, extraKeys, headers, models, defaultModel)
                            modelsSubRoute = ModelsSubRoute.CUSTOM_PROVIDERS
                        }
                    )

                    ModelsSubRoute.OPENCODE_INFINITE -> OpenCodeInfiniteSetupPage(
                        state = infiniteOverview,
                        job = envToolJobs["opencode-infinite"],
                        onRefresh = { onRefreshInfinite(false) },
                        onRunAction = onRunInfiniteAction,
                        onStartSidecar = onStartInfiniteSidecar,
                        onStopSidecar = onStopInfiniteSidecar,
                        onSetMode = onSetInfiniteMode,
                        onNewIp = onInfiniteNewIp,
                        onCheckIp = onInfiniteCheckIp,
                        onClearBurned = onInfiniteClearBurned,
                        onCancelRotation = onInfiniteCancelRotation,
                        onAutoConnect = onInfiniteAutoConnect,
                        onRefreshModels = onRefreshInfiniteModels,
                        onSaveOptions = onSaveInfiniteOptions,
                        onResetDefaults = onResetInfiniteDefaults,
                        onFetchProxyList = onFetchInfiniteProxyList,
                        onLoadDiagnostics = onLoadInfiniteDiagnostics
                    )
                }

                SettingsPage.CODING -> {
                    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                        ExpressiveSwitchRow(0, 1, "Auto-approve tool calls", "Skip confirmation prompts for shell, file edits, and git actions", autoApprove, onSetAutoApprove)
                    }
                    ExpressiveSectionLabel("Discovered Skills (${ecosystem.skills.size})")
                    if (ecosystem.skills.isEmpty()) {
                        ExpressiveCard {
                            Text("Place SKILL.md files in ~/.sevensinscode/skills or project .skills/ to extend workflows.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                        }
                    } else {
                        ecosystem.skills.forEach { sk ->
                            ExpressiveCard {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${sk.name} · ${sk.source}", style = MaterialTheme.typography.titleSmall)
                                    if (sk.description.isNotBlank()) Text(sk.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    ExpressiveSectionLabel("Lifecycle Hooks (${hooks.size})")
                    if (hooks.isEmpty()) {
                        ExpressiveCard {
                            Text("Configure pre/post tool hooks in ~/.sevensinscode/hooks.json or .sevensinscode/hooks.json.", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                        }
                    } else {
                        hooks.forEach { h ->
                            ExpressiveCard {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("${h.event} (${h.matcher.ifBlank { "*" }})", style = MaterialTheme.typography.titleSmall)
                                    Text(h.command, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                SettingsPage.CODE_INTEL -> {
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Repository Symbol Map", style = MaterialTheme.typography.titleMedium)
                            Text(repoMap.cwd.ifBlank { "/root/workspace" }, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.primary)
                            Surface(shape = RoundedCornerShape(14.dp), color = scheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
                                SelectionContainer {
                                    Text(
                                        text = repoMap.repoMap.ifBlank { "Tap refresh to index symbols in current Linux workspace." },
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsPage.MEMORY -> MemorySettingsPage(memories, onUpsertMemory, onDeleteMemory)

                SettingsPage.VOICE -> {
                    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                        ExpressiveSwitchRow(0, 1, "Auto-read assistant replies", "Automatically speak completed replies using Android TTS", ttsAutoSpeak, onSetTtsAutoSpeak)
                    }
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Speech rate: ${String.format(Locale.US, "%.2fx", ttsSpeechRate)}", style = MaterialTheme.typography.titleSmall)
                            Slider(value = ttsSpeechRate, onValueChange = onSetTtsSpeechRate, valueRange = 0.6f..1.8f)
                            OutlinedButton(onClick = { onTestTts("SevensinsCode voice engine ready on Linux.") }, shape = CircleShape) {
                                Text("Test speech output")
                            }
                        }
                    }
                }

                SettingsPage.SEARCH -> SearchKeysSettingsPage(searchConfig, onSaveSearchKeys)
                SettingsPage.CONFIG_EDITOR -> ConfigEditorSettingsPage(configFile, onLoadConfigFile, onSaveConfigFile, onDeleteConfigFile)
                SettingsPage.MCP -> McpSettingsPage(ecosystem, onUpsertMcp, onDeleteMcp, onReloadMcp)
                SettingsPage.TELEGRAM -> TelegramSettingsPage(telegramConfig, onSaveTelegram)
                SettingsPage.AUTOMATIONS -> AutomationsSettingsPage(automations, onCreateAutomation, onToggleAutomation, onDeleteAutomation)

                SettingsPage.APPEARANCE -> {
                    ExpressiveSectionLabel("Theme Mode")
                    ExpressiveCard {
                        FlowRow(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemeMode.entries.forEach { m -> FilterChip(selected = themeMode == m, onClick = { onSetThemeMode(m) }, label = { Text(m.label) }) }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                        ExpressiveSwitchRow(0, 1, "Wallpaper dynamic color", "Use Material You colors from your Android wallpaper (Android 12+)", dynamicColor, onSetDynamicColor)
                    }
                    if (!dynamicColor) {
                        ExpressiveSectionLabel("Color Palette")
                        ExpressiveCard {
                            FlowRow(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ThemePalette.entries.forEach { pal -> FilterChip(selected = themePalette == pal, onClick = { onSetThemePalette(pal) }, label = { Text(pal.label) }) }
                            }
                        }
                    }
                    ExpressiveSectionLabel("Chat Density")
                    ExpressiveCard {
                        FlowRow(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChatDensity.entries.forEach { d -> FilterChip(selected = chatDensity == d, onClick = { onSetChatDensity(d) }, label = { Text(d.label) }) }
                        }
                    }
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Code block font size: ${codeFontSizeSp.toInt()}sp", style = MaterialTheme.typography.titleSmall)
                            Slider(value = codeFontSizeSp, onValueChange = onSetCodeFontSize, valueRange = 10f..16f)
                        }
                    }
                }

                SettingsPage.PRIVACY -> {
                    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                        ExpressiveSwitchRow(
                            index = 0,
                            count = 1,
                            title = "Hide screen preview in Recents",
                            subtitle = "Applies FLAG_SECURE to block screenshots and app-switcher thumbnails",
                            checked = hideScreenPreview,
                            onCheckedChange = onSetHideScreenPreview
                        )
                    }
                }

                SettingsPage.BACKUP -> {
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Export local preferences & saved answers", style = MaterialTheme.typography.titleMedium)
                            Button(
                                onClick = {
                                    val json = onExportBackupJson()
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("sevensinscode-backup", json)))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = CircleShape
                            ) { Text("Copy backup JSON to clipboard") }
                        }
                    }
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Import backup JSON", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(value = importDraft, onValueChange = { importDraft = it }, label = { Text("Paste backup JSON here") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(
                                onClick = { if (importDraft.isNotBlank()) { onImportBackupJson(importDraft); importDraft = "" } },
                                enabled = importDraft.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = CircleShape
                            ) { Text("Restore backup") }
                        }
                    }
                }

                SettingsPage.CONTAINER -> {
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Active container: ${droidspacesStatus.selectedContainer.ifBlank { "None" }}", style = MaterialTheme.typography.titleMedium)
                            Text(droidspacesStatus.daemonUrl.ifBlank { "Not connected" }, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = scheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    AndroidStorageMode.READ_ONLY to "Storage: Read-Only",
                                    AndroidStorageMode.READ_WRITE to "Storage: Read-Write",
                                    AndroidStorageMode.OFF to "Storage: Off"
                                ).forEach { (m, lbl) -> FilterChip(selected = storageMode == m, onClick = { onSetStorageMode(m) }, label = { Text(lbl) }) }
                            }
                            Button(onClick = onOpenContainerSetup, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Switch or provision container") }
                        }
                    }
                    droidspacesStatus.containers.forEach { c ->
                        ExpressiveCard {
                            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(c.name, style = MaterialTheme.typography.titleMedium)
                                    Text((if (c.running) "Running" else "Stopped") + (c.daemonPort?.let { " · port $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = if (c.running) statusColors.success else scheme.onSurfaceVariant)
                                }
                                if (c.running) {
                                    OutlinedButton(onClick = { onStopContainer(c.name) }, shape = CircleShape) { Text("Stop", color = scheme.error) }
                                } else {
                                    OutlinedButton(onClick = { onStartContainer(c.name) }, shape = CircleShape) { Text("Start") }
                                }
                            }
                        }
                    }
                }

                SettingsPage.LINUX_TOOLS -> {
                    LinuxToolsSettingsPage(
                        envDoctor = envDoctor,
                        jobs = envToolJobs,
                        checkingUpdates = checkingToolUpdates,
                        onLoadTools = onLoadTools,
                        onCheckUpdates = onCheckToolUpdates,
                        onRunAction = onRunToolAction
                    )
                }

                SettingsPage.DEBUG -> {
                    ExpressiveCard {
                        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = if (deviceBridge.connected) statusColors.success else scheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Android Host Device Bridge", style = MaterialTheme.typography.titleMedium)
                                Text(if (deviceBridge.connected) "Online · ${deviceBridge.connectedClients} WebSocket client(s)" else "Disconnected", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = onOpenStats, shape = CircleShape) { Text("Stats") }
                        }
                    }
                    ExpressiveSectionLabel("Recent LLM Requests (${requestLog.size})")
                    requestLog.forEach { r ->
                        ExpressiveCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${r.providerId} :: ${r.modelId}", fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("in ${r.inputTokens} · out ${r.outputTokens} · cache ${r.cacheReadTokens} · TTFT ${r.firstTokenMs}ms · total ${r.durationMs}ms · ${r.status}", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                null -> Unit
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

private sealed interface LinuxToolRow {
    data class ToolItem(val tool: EnvToolCheck, val job: EnvToolJobData?) : LinuxToolRow
    data class ProgressItem(val tool: EnvToolCheck, val job: EnvToolJobData) : LinuxToolRow
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LinuxToolsSettingsPage(
    envDoctor: EnvDoctorData,
    jobs: Map<String, EnvToolJobData>,
    checkingUpdates: Boolean,
    onLoadTools: () -> Unit,
    onCheckUpdates: () -> Unit,
    onRunAction: (toolId: String, action: String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val installedCount = envDoctor.tools.count { it.installed }
    val updatesCount = envDoctor.tools.count { it.installed && it.hasUpdate }

    LaunchedEffect(Unit) {
        if (envDoctor.tools.isEmpty()) {
            onLoadTools()
        }
    }

    ExpressiveCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "${envDoctor.os.ifBlank { "Linux Container" }} · ${envDoctor.arch.ifBlank { "aarch64" }}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
                Text(
                    text = "$installedCount / ${envDoctor.tools.size} installed" +
                        if (updatesCount > 0) " · $updatesCount update(s)" else "",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onCheckUpdates,
                enabled = !checkingUpdates,
                shapes = ButtonDefaults.shapes()
            ) {
                if (checkingUpdates) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Checking…")
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Check updates")
                }
            }
        }
    }

    if (envDoctor.tools.isEmpty()) {
        ExpressiveCard {
            Text(
                text = "Tap Refresh above to inspect installed Linux tools in this container.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
        return
    }

    val rows = remember(envDoctor.tools, jobs) {
        buildList {
            envDoctor.tools.forEach { tool ->
                val job = jobs[tool.id]
                add(LinuxToolRow.ToolItem(tool, job))
                if (job != null && (job.status == "running" || job.status == "error")) {
                    add(LinuxToolRow.ProgressItem(tool, job))
                }
            }
        }
    }

    ExpressiveSectionLabel("Environment Packages")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        rows.forEachIndexed { idx, row ->
            when (row) {
                is LinuxToolRow.ToolItem -> {
                    val tool = row.tool
                    val isBusy = row.job?.status == "running"
                    ExpressiveSegment(index = idx, count = rows.size) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = tool.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurface
                                )
                                if (tool.recommended) {
                                    Surface(
                                        shape = CircleShape,
                                        color = scheme.primaryContainer
                                    ) {
                                        Text(
                                            text = "Recommended",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = tool.pkgManager,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            }

                            Text(
                                text = tool.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )

                            if (tool.installed && tool.installedVersion.isNotBlank()) {
                                val verText = if (tool.hasUpdate && tool.candidateVersion.isNotBlank()) {
                                    "v${tool.installedVersion} → v${tool.candidateVersion}"
                                } else {
                                    "v${tool.installedVersion}"
                                }
                                Text(
                                    text = verText,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = if (tool.hasUpdate) scheme.primary else scheme.onSurfaceVariant
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!tool.installed) {
                                    FilledTonalButton(
                                        onClick = { onRunAction(tool.id, "install") },
                                        enabled = !isBusy,
                                        shapes = ButtonDefaults.shapes()
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text(if (isBusy) "Installing…" else "Install")
                                    }
                                } else {
                                    if (tool.hasUpdate) {
                                        Button(
                                            onClick = { onRunAction(tool.id, "update") },
                                            enabled = !isBusy,
                                            shapes = ButtonDefaults.shapes()
                                        ) {
                                            Icon(Icons.Rounded.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text(if (isBusy) "Updating…" else "Update")
                                        }
                                    } else {
                                        Surface(
                                            shape = CircleShape,
                                            color = statusColors.success.copy(alpha = 0.16f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = statusColors.success,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = "Latest",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = statusColors.success
                                                )
                                            }
                                        }
                                    }

                                    Surface(
                                        onClick = { if (!isBusy) onRunAction(tool.id, "uninstall") },
                                        shape = CircleShape,
                                        color = scheme.surfaceContainerHigh
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Uninstall",
                                                tint = scheme.error,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Uninstall",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = scheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                is LinuxToolRow.ProgressItem -> {
                    val job = row.job
                    val isErr = job.status == "error"
                    ExpressiveSegment(index = idx, count = rows.size) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isErr) scheme.errorContainer.copy(alpha = 0.45f) else scheme.surfaceContainerHigh)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isErr) {
                                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = scheme.error, modifier = Modifier.size(16.dp))
                                } else {
                                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = scheme.primary)
                                }
                                Text(
                                    text = "${job.action.replaceFirstChar { it.uppercase() }} ${row.tool.name} · ${job.phase}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isErr) scheme.error else scheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!isErr) {
                                    Text(
                                        text = "${(job.progress * 100).toInt()}%",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = scheme.primary
                                    )
                                }
                            }
                            if (!isErr) {
                                if (job.progress <= 0.1f) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(
                                        progress = { job.progress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            val tailLines = job.log.lines().filter { it.isNotBlank() }.takeLast(4).joinToString("\n")
                            if (tailLines.isNotBlank()) {
                                Text(
                                    text = tailLines,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigEditorSettingsPage(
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
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete file?") },
            text = { Text(configFile.path.ifBlank { activeTarget }) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    onDelete(activeTarget)
                    confirmDelete = false
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            "sevensinscode" to "sevensinscode.json",
            "agents" to "AGENTS.md",
            "mcp" to "mcp.json"
        ).forEach { (id, label) ->
            FilterChip(
                selected = activeTarget == id,
                onClick = { activeTarget = id },
                label = { Text(label) }
            )
        }
    }

    ExpressiveCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = configFile.path.ifBlank { activeTarget } + if (configFile.exists) "" else "  (not created yet)",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                minLines = 10,
                maxLines = 22,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily, lineHeight = 18.sp),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onLoad(activeTarget) },
                    modifier = Modifier.weight(1f),
                    shape = CircleShape
                ) { Text("Reload") }
                Button(
                    onClick = { onSave(activeTarget, draft) },
                    modifier = Modifier.weight(1f),
                    shape = CircleShape
                ) { Text("Save") }
            }
            if (configFile.exists) {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape
                ) { Text("Delete file", color = scheme.error) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemorySettingsPage(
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

    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Add structured memory", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Fact", "Preference", "Workflow", "Pitfall").forEach { f -> FilterChip(selected = memFolder == f, onClick = { memFolder = f }, label = { Text(f) }) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("global", "project").forEach { sc -> FilterChip(selected = memScope == sc, onClick = { memScope = sc }, label = { Text(sc) }) }
            }
            OutlinedTextField(value = memContent, onValueChange = { memContent = it }, label = { Text("Memory note") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = memTriggers, onValueChange = { memTriggers = it }, label = { Text("Trigger keywords (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pin always in prompt", style = MaterialTheme.typography.bodyMedium)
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
                shape = CircleShape
            ) { Text("Save memory") }
        }
    }

    memories.forEach { m ->
        ExpressiveCard {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${m.folder} · ${m.scope}" + if (m.pinned) " · Pinned" else "", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                    Text(m.content, style = MaterialTheme.typography.bodyMedium)
                }
                IconButton(onClick = { onDeleteMemory(m.id) }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error) }
            }
        }
    }
}

@Composable
private fun SearchKeysSettingsPage(
    searchConfig: SearchConfigData,
    onSaveSearchKeys: (exa: String, tavily: String, brave: String, serper: String, jina: String) -> Unit
) {
    var kExa by remember { mutableStateOf("") }
    var kTavily by remember { mutableStateOf("") }
    var kBrave by remember { mutableStateOf("") }
    var kSerper by remember { mutableStateOf("") }
    var kJina by remember { mutableStateOf("") }

    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Web search provider keys", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = kExa, onValueChange = { kExa = it }, label = { Text("Exa (${if (searchConfig.exa.configured) searchConfig.exa.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = kTavily, onValueChange = { kTavily = it }, label = { Text("Tavily (${if (searchConfig.tavily.configured) searchConfig.tavily.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = kBrave, onValueChange = { kBrave = it }, label = { Text("Brave (${if (searchConfig.brave.configured) searchConfig.brave.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = kSerper, onValueChange = { kSerper = it }, label = { Text("Serper (${if (searchConfig.serper.configured) searchConfig.serper.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = kJina, onValueChange = { kJina = it }, label = { Text("Jina (${if (searchConfig.jina.configured) searchConfig.jina.preview else "not set"})") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = { onSaveSearchKeys(kExa, kTavily, kBrave, kSerper, kJina); kExa = ""; kTavily = ""; kBrave = ""; kSerper = ""; kJina = "" },
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape
            ) { Text("Update search keys") }
        }
    }
}

@Composable
private fun McpSettingsPage(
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

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OutlinedButton(onClick = onReloadMcp, shape = CircleShape) { Text("Reload all MCP tools") }
    }
    ecosystem.mcpServers.forEach { srv ->
        ExpressiveCard {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${srv.name} (${srv.transport})", style = MaterialTheme.typography.titleSmall)
                    Text(srv.target, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
                }
                IconButton(onClick = { onDeleteMcp(srv.name) }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error) }
            }
        }
    }
    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Add MCP server", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("stdio", "http").forEach { m -> FilterChip(selected = transport == m, onClick = { transport = m }, label = { Text(m.uppercase()) }) }
            }
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Server name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (transport == "stdio") {
                OutlinedTextField(value = command, onValueChange = { command = it }, label = { Text("Command (e.g. npx)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = args, onValueChange = { args = it }, label = { Text("Arguments (space-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("HTTP MCP URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onUpsertMcp(name.trim(), transport, command.trim(), args.trim(), url.trim())
                        name = ""; command = ""; args = ""; url = ""
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape
            ) { Text("Add MCP server") }
        }
    }
}

@Composable
private fun TelegramSettingsPage(
    telegramConfig: TelegramConfigData,
    onSaveTelegram: (enabled: Boolean, token: String, chatIds: String, defaultCwd: String) -> Unit
) {
    val statusColors = LocalStatusColors.current
    var tgEnabled by remember(telegramConfig) { mutableStateOf(telegramConfig.enabled) }
    var tgToken by remember { mutableStateOf("") }
    var tgIds by remember(telegramConfig) { mutableStateOf(telegramConfig.allowedChatIds.joinToString(", ")) }
    var tgCwd by remember(telegramConfig) { mutableStateOf(telegramConfig.defaultCwd) }

    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Enable Telegram bot", style = MaterialTheme.typography.titleMedium)
                Switch(checked = tgEnabled, onCheckedChange = { tgEnabled = it })
            }
            if (telegramConfig.hasToken) {
                Text("Token configured: ${telegramConfig.tokenPreview}", fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = statusColors.success)
            }
            OutlinedTextField(value = tgToken, onValueChange = { tgToken = it }, label = { Text("Bot token (leave blank to keep)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = tgIds, onValueChange = { tgIds = it }, label = { Text("Allowed chat IDs (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = tgCwd, onValueChange = { tgCwd = it }, label = { Text("Default workspace path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { onSaveTelegram(tgEnabled, tgToken, tgIds, tgCwd); tgToken = "" }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Save Telegram settings") }
        }
    }
}

@Composable
private fun AutomationsSettingsPage(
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

    automations.forEach { a ->
        ExpressiveCard {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(a.name, style = MaterialTheme.typography.titleSmall)
                    Text("${a.scheduleKind} ${a.scheduleValue} · runs ${a.runCount} · ${a.lastStatus}", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
                }
                Switch(checked = a.enabled, onCheckedChange = { onToggleAutomation(a.id, it) })
                IconButton(onClick = { onDeleteAutomation(a.id) }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error) }
            }
        }
    }

    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Add scheduled task", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = cronName, onValueChange = { cronName = it }, label = { Text("Task name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = cronPrompt, onValueChange = { cronPrompt = it }, label = { Text("Prompt to run") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = cronKind, onValueChange = { cronKind = it }, label = { Text("daily / interval") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = cronValue, onValueChange = { cronValue = it }, label = { Text("09:00 or 30m") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Button(
                onClick = {
                    if (cronName.isNotBlank() && cronPrompt.isNotBlank()) {
                        onCreateAutomation(cronName.trim(), cronPrompt.trim(), "", cronKind.trim(), cronValue.trim())
                        cronName = ""; cronPrompt = ""
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape
            ) { Text("Create scheduled task") }
        }
    }
}
