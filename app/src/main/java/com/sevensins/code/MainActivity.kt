package com.sevensins.code

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.sevensins.code.ui.chat.ChatScreen
import com.sevensins.code.ui.drawer.SessionDrawerContent
import com.sevensins.code.ui.files.FilesEditorScreen
import com.sevensins.code.ui.inspector.SessionInspectorSheet
import com.sevensins.code.ui.settings.SettingsPage
import com.sevensins.code.ui.settings.SettingsScreen
import com.sevensins.code.ui.setup.ContainerSetupScreen
import com.sevensins.code.ui.terminal.TerminalScreen
import com.sevensins.code.ui.theme.SevensinsCodeTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setContent {
            val prefs by vm.prefs.collectAsState()
            SevensinsCodeTheme(
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColor,
                palette = prefs.themePalette
            ) {
                SevensinsCodeApp(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onAppResumed()
    }
}

@Composable
private fun SevensinsCodeApp(vm: MainViewModel) {
    val activeScreen by vm.activeScreen.collectAsState()
    val droidspacesStatus by vm.droidspacesStatus.collectAsState()
    val engineState by vm.engineState.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val toastMessage by vm.toastMessage.collectAsState()

    val providers by vm.providers.collectAsState()
    val fallbackModels by vm.fallbackModels.collectAsState()
    val providerTestResult by vm.providerTestResult.collectAsState()
    val sessionContext by vm.sessionContext.collectAsState()
    val checkpoints by vm.checkpoints.collectAsState()
    val gitStatus by vm.gitStatus.collectAsState()
    val selectedGitDiff by vm.selectedGitDiff.collectAsState()
    val ecosystem by vm.ecosystem.collectAsState()
    val dirListing by vm.dirListing.collectAsState()
    val openedFile by vm.openedFile.collectAsState()
    val terminalState by vm.terminalState.collectAsState()
    val telegramConfig by vm.telegramConfig.collectAsState()
    val searchConfig by vm.searchConfig.collectAsState()
    val automations by vm.automations.collectAsState()
    val memories by vm.memories.collectAsState()
    val requestLog by vm.requestLog.collectAsState()
    val deviceBridge by vm.deviceBridgeStatus.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showInspector by remember { mutableStateOf(false) }
    var inspectorTab by remember { mutableIntStateOf(0) }
    var initialSettingsPage by remember { mutableStateOf<SettingsPage?>(null) }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(bottom = innerPadding.calculateBottomPadding())) {
            when (activeScreen) {
                AppScreen.SETUP -> {
                    ContainerSetupScreen(
                        status = droidspacesStatus,
                        storageMode = prefs.androidStorageMode,
                        daemonUrlOverride = prefs.daemonUrlOverride,
                        onScan = vm::scanContainers,
                        onSelectContainer = vm::selectContainer,
                        onStorageModeChange = vm::setStorageMode,
                        onConnectContainer = vm::connectSelectedContainer,
                        onConnectManual = vm::connectManual
                    )
                }

                AppScreen.CHAT -> {
                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        drawerContent = {
                            SessionDrawerContent(
                                sessions = engineState.sessions,
                                activeSessionId = engineState.sessionId,
                                pinnedIds = prefs.pinnedSessionIds,
                                archivedIds = prefs.archivedSessionIds,
                                cwd = engineState.cwd,
                                gitChangesCount = gitStatus.files.size,
                                containerName = droidspacesStatus.selectedContainer,
                                daemonUrl = droidspacesStatus.daemonUrl,
                                onNewSession = {
                                    vm.createNewSession()
                                    scope.launch { drawerState.close() }
                                },
                                onSelectSession = { sid ->
                                    vm.loadSession(sid)
                                    scope.launch { drawerState.close() }
                                },
                                onRenameSession = vm::renameSession,
                                onTogglePin = vm::togglePinSession,
                                onToggleArchive = vm::toggleArchiveSession,
                                onDeleteSession = vm::deleteSession,
                                onOpenTerminal = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.TERMINAL)
                                },
                                onOpenFiles = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.FILES)
                                },
                                onOpenChanges = {
                                    scope.launch { drawerState.close() }
                                    vm.refreshInspector()
                                    inspectorTab = 1
                                    showInspector = true
                                },
                                onOpenAutomations = {
                                    scope.launch { drawerState.close() }
                                    initialSettingsPage = SettingsPage.AUTOMATIONS
                                    vm.navigateTo(AppScreen.SETTINGS)
                                },
                                onOpenProviders = {
                                    scope.launch { drawerState.close() }
                                    initialSettingsPage = SettingsPage.MODELS
                                    vm.navigateTo(AppScreen.SETTINGS)
                                },
                                onOpenSettings = {
                                    scope.launch { drawerState.close() }
                                    initialSettingsPage = null
                                    vm.navigateTo(AppScreen.SETTINGS)
                                },
                                onSwitchContainer = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.SETUP)
                                }
                            )
                        }
                    ) {
                        ChatScreen(
                            state = engineState,
                            hasProviders = providers.isNotEmpty(),
                            containerName = droidspacesStatus.selectedContainer,
                            onOpenDrawer = {
                                vm.refreshInspector()
                                scope.launch { drawerState.open() }
                            },
                            onOpenInspector = {
                                vm.refreshInspector()
                                inspectorTab = 0
                                showInspector = true
                            },
                            onOpenRewind = {
                                vm.refreshInspector()
                                inspectorTab = 1
                                showInspector = true
                            },
                            onOpenFiles = { vm.navigateTo(AppScreen.FILES) },
                            onOpenTerminal = { vm.navigateTo(AppScreen.TERMINAL) },
                            onOpenSettings = {
                                initialSettingsPage = null
                                vm.navigateTo(AppScreen.SETTINGS)
                            },
                            onOpenProviders = {
                                initialSettingsPage = SettingsPage.MODELS
                                vm.navigateTo(AppScreen.SETTINGS)
                            },
                            onSendPrompt = vm::sendPrompt,
                            onCancelTurn = vm::cancelTurn,
                            onResolvePermission = vm::resolvePermission,
                            onSetConfigOption = vm::setConfigOption,
                            onForkSession = vm::forkSession,
                            onStopGoal = vm::stopGoal,
                            onResumeGoal = vm::resumeGoal,
                            onNewSession = { vm.createNewSession() }
                        )
                    }

                    if (showInspector) {
                        SessionInspectorSheet(
                            initialTab = inspectorTab,
                            contextUsage = engineState.contextUsage,
                            sessionContext = sessionContext,
                            activeGoal = engineState.activeGoal,
                            checkpoints = checkpoints,
                            gitStatus = gitStatus,
                            selectedGitDiff = selectedGitDiff,
                            ecosystem = ecosystem,
                            onDismiss = { showInspector = false },
                            onRefresh = vm::refreshInspector,
                            onRunSlash = vm::runSlashCommand,
                            onForkSession = vm::forkSession,
                            onOpenTerminal = { vm.navigateTo(AppScreen.TERMINAL) },
                            onStartGoal = vm::startGoal,
                            onStopGoal = vm::stopGoal,
                            onResumeGoal = vm::resumeGoal,
                            onSaveContext = vm::saveSessionContext,
                            onRewindCheckpoint = vm::rewindCheckpoint,
                            onLoadGitDiff = vm::loadGitDiff,
                            onClearGitDiff = vm::clearGitDiff,
                            onUpsertMcp = vm::upsertMcpServer,
                            onDeleteMcp = vm::deleteMcpServer,
                            onReloadMcp = vm::reloadMcpTools
                        )
                    }
                }

                AppScreen.FILES -> {
                    FilesEditorScreen(
                        listing = dirListing,
                        openedFile = openedFile,
                        onBack = { vm.navigateTo(AppScreen.CHAT) },
                        onLoadDir = { vm.loadDir(it) },
                        onOpenFile = vm::openFile,
                        onCloseFile = vm::closeOpenedFile,
                        onSaveFile = vm::saveOpenedFile,
                        onCreateFile = vm::createNewFile,
                        onCreateDir = vm::createNewDir,
                        onDeleteEntry = vm::deleteFsEntry
                    )
                }

                AppScreen.TERMINAL -> {
                    TerminalScreen(
                        snapshot = terminalState,
                        onBack = { vm.navigateTo(AppScreen.CHAT) },
                        onSendInput = vm::sendTerminalInput,
                        onRestart = vm::restartTerminal,
                        onStop = vm::stopTerminal
                    )
                }

                AppScreen.SETTINGS -> {
                    SettingsScreen(
                        initialPage = initialSettingsPage,
                        providers = providers,
                        fallbackModels = fallbackModels,
                        providerTestResult = providerTestResult,
                        ecosystem = ecosystem,
                        telegramConfig = telegramConfig,
                        searchConfig = searchConfig,
                        automations = automations,
                        memories = memories,
                        requestLog = requestLog,
                        deviceBridge = deviceBridge,
                        droidspacesStatus = droidspacesStatus,
                        storageMode = prefs.androidStorageMode,
                        themeMode = prefs.themeMode,
                        dynamicColor = prefs.dynamicColor,
                        themePalette = prefs.themePalette,
                        autoApprove = engineState.autoApprove,
                        onBack = { vm.navigateTo(AppScreen.CHAT) },
                        onRefresh = {
                            vm.refreshAllSettings()
                            vm.refreshInspector()
                        },
                        onUpsertProvider = vm::upsertProvider,
                        onActivateProvider = vm::activateProvider,
                        onDeleteProvider = vm::deleteProvider,
                        onTestProvider = vm::testProvider,
                        onDiscoverModels = vm::discoverProviderModels,
                        onSaveFallbackModels = vm::saveFallbackModels,
                        onUpsertMcp = vm::upsertMcpServer,
                        onDeleteMcp = vm::deleteMcpServer,
                        onReloadMcp = vm::reloadMcpTools,
                        onSaveTelegram = vm::saveTelegramConfig,
                        onSaveSearchKeys = vm::saveSearchKeys,
                        onCreateAutomation = vm::createAutomation,
                        onToggleAutomation = vm::toggleAutomation,
                        onDeleteAutomation = vm::deleteAutomation,
                        onUpsertMemory = vm::upsertMemory,
                        onDeleteMemory = vm::deleteMemory,
                        onSetAutoApprove = vm::setAutoApprove,
                        onSetStorageMode = vm::setStorageMode,
                        onSetThemeMode = vm::setThemeMode,
                        onSetDynamicColor = vm::setDynamicColor,
                        onSetThemePalette = vm::setThemePalette,
                        onOpenContainerSetup = { vm.navigateTo(AppScreen.SETUP) },
                        onStartContainer = vm::startContainer,
                        onStopContainer = vm::stopContainer
                    )
                }
            }
        }
    }
}
