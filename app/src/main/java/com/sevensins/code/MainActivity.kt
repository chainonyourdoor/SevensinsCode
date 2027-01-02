package com.sevensins.code

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sevensins.code.ui.buildtest.BuildTestScreen
import com.sevensins.code.ui.chat.ChatScreen
import com.sevensins.code.ui.chat.MemorySheet
import com.sevensins.code.ui.drawer.SessionDrawerContent
import com.sevensins.code.ui.files.FilesEditorScreen
import com.sevensins.code.ui.git.GitHubSheet
import com.sevensins.code.ui.inspector.SessionInspectorSheet
import com.sevensins.code.ui.settings.SettingsPage
import com.sevensins.code.ui.settings.SettingsScreen
import com.sevensins.code.ui.setup.ContainerSetupScreen
import com.sevensins.code.ui.stats.StatsScreen
import com.sevensins.code.ui.terminal.TerminalScreen
import com.sevensins.code.ui.theme.SevensinsCodeTheme
import com.sevensins.code.ui.workspace.WorkspaceSwitcherSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val voiceDraft = MutableStateFlow<String?>(null)
    private val voiceListening = MutableStateFlow(false)
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceRecognitionNow()
        } else {
            vm.notifyMessage("Microphone permission is required for voice input")
        }
    }

    private val attachLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            readAndUploadUri(uri)
        }
    }

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(6)
    ) { uris: List<Uri> ->
        uris.forEach { readAndUploadUri(it) }
    }

    private val agyBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            vm.exportAgyVault { bytes ->
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("Could not open destination file")
                }
            }
        }
    }

    private val agyRestoreLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
                vm.importAgyVaultBytes(bytes)
            }
        }
    }

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim()
            if (!spoken.isNullOrBlank()) {
                voiceDraft.value = spoken
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                ttsReady = true
            }
        }

        setContent {
            val prefs by vm.prefs.collectAsState()
            val spokenText by voiceDraft.collectAsState()
            val listening by voiceListening.collectAsState()

            LaunchedEffect(prefs.hideScreenPreview) {
                if (prefs.hideScreenPreview) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            SevensinsCodeTheme(
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColor,
                palette = prefs.themePalette,
                appFontFamily = prefs.appFontFamily,
                codeFontFamily = prefs.codeFontFamily,
                progressBarStyle = prefs.progressBarStyle
            ) {
                SevensinsCodeApp(
                    vm = vm,
                    voiceDraftText = spokenText,
                    isVoiceListening = listening,
                    onConsumeVoiceDraft = { voiceDraft.value = null },
                    onPickImage = {
                        imagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    onPickAttachment = { attachLauncher.launch(arrayOf("*/*")) },
                    onBackupAgyVault = { agyBackupLauncher.launch("sevensins-agy-accounts.zip") },
                    onRestoreAgyVault = { agyRestoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    onStartVoiceInput = { launchVoiceRecognition() },
                    onSpeakText = { text -> speakText(text, prefs.ttsSpeechRate) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onAppResumed()
    }

    override fun onDestroy() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    private fun launchVoiceRecognition() {
        if (voiceListening.value) {
            runCatching { speechRecognizer?.stopListening() }
            voiceListening.value = false
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startVoiceRecognitionNow()
    }

    private fun startVoiceRecognitionNow() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to SevensinsCode")
        }

        // 1) Try native system SpeechRecognizer directly in-app (no external Activity needed)
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            runCatching {
                speechRecognizer?.destroy()
                val sr = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer = sr
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        voiceListening.value = true
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        voiceListening.value = false
                    }

                    override fun onError(error: Int) {
                        voiceListening.value = false
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that — try again"
                            SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied"
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice recognition needs network or offline speech pack"
                            else -> "Voice input error ($error)"
                        }
                        vm.notifyMessage(msg)
                    }

                    override fun onResults(results: Bundle?) {
                        voiceListening.value = false
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                        if (!spoken.isNullOrBlank()) {
                            voiceDraft.value = spoken
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                voiceListening.value = true
                sr.startListening(intent)
            }.onSuccess { return }
        }

        // 2) Fallback to external speech recognizer activity intent
        voiceListening.value = false
        runCatching { voiceLauncher.launch(intent) }
            .onFailure {
                vm.notifyMessage("No speech recognition service installed on this device")
            }
    }

    private fun speakText(raw: String, rate: Float) {
        if (!ttsReady || raw.isBlank()) return
        val clean = raw.replace(Regex("```[\\s\\S]*?```"), " code block ").take(1500)
        tts?.setSpeechRate(rate.coerceIn(0.6f, 1.8f))
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "reply-${System.currentTimeMillis()}")
    }

    private fun readAndUploadUri(uri: Uri) {
        vm.uploadAttachmentFromUri(uri)
    }
}

@Composable
private fun SevensinsCodeApp(
    vm: MainViewModel,
    voiceDraftText: String?,
    isVoiceListening: Boolean,
    onConsumeVoiceDraft: () -> Unit,
    onPickImage: () -> Unit,
    onPickAttachment: () -> Unit,
    onBackupAgyVault: () -> Unit,
    onRestoreAgyVault: () -> Unit,
    onStartVoiceInput: () -> Unit,
    onSpeakText: (String) -> Unit
) {
    val activeScreen by vm.activeScreen.collectAsState()
    val droidspacesStatus by vm.droidspacesStatus.collectAsState()
    val engineState by vm.engineState.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val toastMessage by vm.toastMessage.collectAsState()

    val agyOverview by vm.agyOverview.collectAsState()
    val checkingAgyUpdates by vm.checkingAgyUpdates.collectAsState()
    val agyOAuth by vm.agyOAuth.collectAsState()
    val agyQuota by vm.agyQuota.collectAsState()
    val profilesOverview by vm.profilesOverview.collectAsState()
    val selectedProfileDetail by vm.selectedProfileDetail.collectAsState()
    val providers by vm.providers.collectAsState()
    val fallbackModels by vm.fallbackModels.collectAsState()
    val infiniteOverview by vm.infiniteOverview.collectAsState()
    val checkingInfiniteUpdates by vm.checkingInfiniteUpdates.collectAsState()
    val sessionContext by vm.sessionContext.collectAsState()
    val checkpoints by vm.checkpoints.collectAsState()
    val gitStatus by vm.gitStatus.collectAsState()
    val gitCommits by vm.gitCommits.collectAsState()
    val selectedGitDiff by vm.selectedGitDiff.collectAsState()
    val sshHosts by vm.sshHosts.collectAsState()
    val workspaceProjects by vm.workspaceProjects.collectAsState()
    val configFile by vm.configFile.collectAsState()
    val ecosystem by vm.ecosystem.collectAsState()
    val dirListing by vm.dirListing.collectAsState()
    val openedFile by vm.openedFile.collectAsState()
    val telegramConfig by vm.telegramConfig.collectAsState()
    val searchConfig by vm.searchConfig.collectAsState()
    val automations by vm.automations.collectAsState()
    val requestLog by vm.requestLog.collectAsState()
    val deviceBridge by vm.deviceBridgeStatus.collectAsState()
    val pendingAttachments by vm.pendingAttachments.collectAsState()
    val attachmentUploading by vm.attachmentUploading.collectAsState()
    val chatDraft by vm.chatDraft.collectAsState()
    val savedAnswers by vm.savedAnswers.collectAsState()
    val usageStats by vm.usageStats.collectAsState()
    val improvingPrompt by vm.improvingPrompt.collectAsState()
    val repoMap by vm.repoMap.collectAsState()
    val hooks by vm.hooks.collectAsState()
    val buildTestRunning by vm.buildTestRunning.collectAsState()
    val buildTestResult by vm.buildTestResult.collectAsState()
    val contextBreakdown by vm.contextBreakdown.collectAsState()
    val envDoctor by vm.envDoctor.collectAsState()
    val envToolJobs by vm.envToolJobs.collectAsState()
    val checkingToolUpdates by vm.checkingToolUpdates.collectAsState()
    val terminalInitialCommand by vm.terminalInitialCommand.collectAsState()

    var activeToast by remember { mutableStateOf<String?>(null) }
    var toastVisible by remember { mutableStateOf(false) }
    var toastSeq by remember { mutableIntStateOf(0) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showInspector by remember { mutableStateOf(false) }
    var inspectorTab by remember { mutableIntStateOf(0) }
    var showWorkspaces by remember { mutableStateOf(false) }
    var showGitSheet by remember { mutableStateOf(false) }
    var initialSettingsPage by remember { mutableStateOf<SettingsPage?>(null) }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage
        if (!msg.isNullOrBlank()) {
            activeToast = msg
            toastSeq++
            toastVisible = true
            vm.clearToast()
        }
    }

    LaunchedEffect(toastSeq, toastVisible) {
        if (toastVisible && !activeToast.isNullOrBlank()) {
            delay(2400L)
            toastVisible = false
        }
    }

    // Layered system back / swipe-back navigation (never exit app from sub-screens or open drawer)
    BackHandler(enabled = activeScreen != AppScreen.CHAT && (activeScreen != AppScreen.SETUP || droidspacesStatus.daemonReady)) {
        vm.navigateTo(AppScreen.CHAT)
    }
    BackHandler(enabled = activeScreen == AppScreen.CHAT && drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface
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
                                drawerOpen = drawerState.isOpen,
                                sessions = engineState.sessions,
                                activeSessionId = engineState.sessionId,
                                connected = engineState.connected,
                                connecting = engineState.connecting,
                                pinnedIds = prefs.pinnedSessionIds,
                                archivedIds = prefs.archivedSessionIds,
                                savedAnswers = savedAnswers,
                                cwd = engineState.cwd,
                                gitChangesCount = gitStatus.files.size,
                                containerName = droidspacesStatus.selectedContainer,
                                daemonUrl = droidspacesStatus.daemonUrl,
                                onNewSession = {
                                    vm.createNewSession()
                                    scope.launch { drawerState.close() }
                                },
                                onRefreshSessions = vm::refreshSessions,
                                onSelectSession = { sid ->
                                    vm.loadSession(sid)
                                    scope.launch { drawerState.close() }
                                },
                                onRenameSession = vm::renameSession,
                                onTogglePin = vm::togglePinSession,
                                onToggleArchive = vm::toggleArchiveSession,
                                onDeleteSession = vm::deleteSession,
                                onDeleteSavedAnswer = vm::deleteSavedAnswer,
                                onOpenTerminal = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.TERMINAL)
                                },
                                onOpenBuildTest = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.BUILD_TEST)
                                },
                                onOpenStats = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.STATS)
                                },
                                onOpenFiles = {
                                    scope.launch { drawerState.close() }
                                    vm.navigateTo(AppScreen.FILES)
                                },
                                onOpenWorkspaces = {
                                    scope.launch { drawerState.close() }
                                    vm.refreshWorkspaceProjects()
                                    showWorkspaces = true
                                },
                                onOpenGit = {
                                    scope.launch { drawerState.close() }
                                    vm.refreshGitPanel()
                                    showGitSheet = true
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
                        var showMemory by remember { mutableStateOf(false) }
                        if (showMemory) {
                            MemorySheet(
                                memories = vm.memories.collectAsState().value,
                                onAdd = { content, scope -> vm.upsertMemory("Fact", scope, content, "", false) },
                                onDelete = vm::deleteMemory,
                                onDismiss = { showMemory = false }
                            )
                        }
                        ChatScreen(
                            state = engineState,
                            hasProviders = providers.isNotEmpty() || infiniteOverview.installed || agyOverview.accounts.isNotEmpty(),
                            agyQuota = agyQuota,
                            containerName = droidspacesStatus.selectedContainer,
                            chatDensity = prefs.chatDensity,
                            chatFontSizeSp = prefs.chatFontSizeSp,
                            codeFontSizeSp = prefs.codeFontSizeSp,
                            draftText = chatDraft,
                            onDraftChange = vm::updateChatDraft,
                            pendingAttachments = pendingAttachments,
                            attachmentUploading = attachmentUploading,
                            improvingPrompt = improvingPrompt,
                            voiceDraftText = voiceDraftText,
                            isVoiceListening = isVoiceListening,
                            onConsumeVoiceDraft = onConsumeVoiceDraft,
                            onCheckAgyUsage = { vm.fetchAgyUsage(null) },
                            onImprovePrompt = vm::improvePrompt,
                            onOpenDrawer = {
                                vm.refreshInspector()
                                scope.launch { drawerState.open() }
                            },
                            onOpenInspector = {
                                vm.refreshInspector()
                                inspectorTab = 0
                                showInspector = true
                            },
                            onOpenMemory = {
                                vm.refreshMemories()
                                showMemory = true
                            },
                            onOpenRewind = {
                                vm.refreshInspector()
                                inspectorTab = 1
                                showInspector = true
                            },
                            onOpenFiles = { vm.navigateTo(AppScreen.FILES) },
                            onOpenFilePath = { path ->
                                vm.navigateTo(AppScreen.FILES)
                                vm.openFile(path)
                            },
                            onOpenWorkspaces = {
                                vm.refreshWorkspaceProjects()
                                showWorkspaces = true
                            },
                            onOpenGit = {
                                vm.refreshGitPanel()
                                showGitSheet = true
                            },
                            onOpenTerminal = { vm.navigateTo(AppScreen.TERMINAL) },
                            onOpenBuildTest = { vm.navigateTo(AppScreen.BUILD_TEST) },
                            onOpenStats = { vm.navigateTo(AppScreen.STATS) },
                            onOpenSettings = {
                                initialSettingsPage = null
                                vm.navigateTo(AppScreen.SETTINGS)
                            },
                            onOpenProviders = {
                                initialSettingsPage = SettingsPage.MODELS
                                vm.navigateTo(AppScreen.SETTINGS)
                            },
                            onPickImage = onPickImage,
                            onPickAttachment = onPickAttachment,
                            onRemoveAttachment = vm::removePendingAttachment,
                            onReplaceAttachment = vm::replacePendingAttachment,
                            onStartVoiceInput = onStartVoiceInput,
                            onSpeakText = onSpeakText,
                            onSaveAnswer = vm::saveAnswerBookmark,
                            onSendPrompt = vm::sendPrompt,
                            failedDraft = vm.failedDraft.collectAsState().value,
                            onConsumeFailedDraft = { vm.failedDraft.value = null },
                            onCancelTurn = vm::cancelTurn,
                            onResolvePermission = vm::resolvePermission,
                            onApproveSkill = vm::approvePendingSkill,
                            onDismissSkill = vm::dismissPendingSkill,
                            onSetConfigOption = vm::setConfigOption,
                            onForkSession = vm::forkSession,
                            onStopGoal = vm::stopGoal,
                            onResumeGoal = vm::resumeGoal,
                            onNewSession = { vm.createNewSession() },
                            onReconnect = vm::reconnectNow
                        )
                    }

                    if (showInspector) {
                        SessionInspectorSheet(
                            initialTab = inspectorTab,
                            contextUsage = engineState.contextUsage,
                            contextBreakdown = contextBreakdown,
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

                    if (showWorkspaces) {
                        WorkspaceSwitcherSheet(
                            currentCwd = engineState.cwd,
                            workspaceProjects = workspaceProjects,
                            sshHosts = sshHosts,
                            onDismiss = { showWorkspaces = false },
                            onRefresh = vm::refreshWorkspaceProjects,
                            onSwitchWorkspace = vm::switchToWorkspace,
                            onCreateWorkspace = vm::createAndOpenWorkspace,
                            onUpsertSshHost = vm::upsertSshHost,
                            onDeleteSshHost = vm::deleteSshHost,
                            onTestSshHost = vm::testSshHost,
                            onOpenSshTerminal = vm::openSshInTerminal
                        )
                    }

                    if (showGitSheet) {
                        GitHubSheet(
                            gitStatus = gitStatus,
                            gitCommits = gitCommits,
                            selectedDiff = selectedGitDiff,
                            onDismiss = { showGitSheet = false },
                            onRefresh = vm::refreshGitPanel,
                            onLoadDiff = vm::loadGitDiff,
                            onClearDiff = vm::clearGitDiff,
                            onCommitAll = vm::gitCommitAll,
                            onPush = vm::gitPush,
                            onPull = vm::gitPull,
                            onCloneRepo = vm::cloneGitRepo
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
                        onDeleteEntry = vm::deleteFsEntry,
                        onRenameEntry = vm::renameFsEntry,
                        onUseFolder = vm::useFolderAsWorkspace
                    )
                }

                AppScreen.TERMINAL -> {
                    TerminalScreen(
                        containerName = droidspacesStatus.selectedContainer,
                        cwd = engineState.cwd,
                        initialCommand = terminalInitialCommand,
                        onConsumeInitialCommand = vm::consumeTerminalInitialCommand,
                        onBack = { vm.navigateTo(AppScreen.CHAT) }
                    )
                }

                AppScreen.STATS -> {
                    StatsScreen(
                        usage = usageStats,
                        requestLog = requestLog,
                        onBack = { vm.navigateTo(AppScreen.CHAT) },
                        onRefresh = vm::refreshUsageStats
                    )
                }

                AppScreen.BUILD_TEST -> {
                    BuildTestScreen(
                        cwd = engineState.cwd,
                        dirListing = dirListing,
                        running = buildTestRunning,
                        result = buildTestResult,
                        onBack = { vm.navigateTo(AppScreen.CHAT) },
                        onRunCommand = vm::runBuildTestCommand,
                        onSendErrorToAgent = { prompt ->
                            vm.navigateTo(AppScreen.CHAT)
                            vm.sendPrompt(prompt)
                        }
                    )
                }

                AppScreen.SETTINGS -> {
                    SettingsScreen(
                        initialPage = initialSettingsPage,
                        agyOverview = agyOverview,
                        checkingAgyUpdates = checkingAgyUpdates,
                        agyOAuth = agyOAuth,
                        agyQuota = agyQuota,
                        profilesOverview = profilesOverview,
                        selectedProfileDetail = selectedProfileDetail,
                        providers = providers,
                        fallbackModels = fallbackModels,
                        infiniteOverview = infiniteOverview,
                        checkingInfiniteUpdates = checkingInfiniteUpdates,
                        ecosystem = ecosystem,
                        repoMap = repoMap,
                        hooks = hooks,
                        telegramConfig = telegramConfig,
                        searchConfig = searchConfig,
                        automations = automations,
                        requestLog = requestLog,
                        deviceBridge = deviceBridge,
                        droidspacesStatus = droidspacesStatus,
                        envDoctor = envDoctor,
                        envToolJobs = envToolJobs,
                        checkingToolUpdates = checkingToolUpdates,
                        configFile = configFile,
                        storageMode = prefs.androidStorageMode,
                        themeMode = prefs.themeMode,
                        dynamicColor = prefs.dynamicColor,
                        themePalette = prefs.themePalette,
                        appFontFamily = prefs.appFontFamily,
                        codeFontFamily = prefs.codeFontFamily,
                        progressBarStyle = prefs.progressBarStyle,
                        chatDensity = prefs.chatDensity,
                        chatFontSizeSp = prefs.chatFontSizeSp,
                        codeFontSizeSp = prefs.codeFontSizeSp,
                        hideScreenPreview = prefs.hideScreenPreview,
                        ttsAutoSpeak = prefs.ttsAutoSpeak,
                        ttsSpeechRate = prefs.ttsSpeechRate,
                        autoApprove = engineState.autoApprove,
                        onBack = { vm.navigateTo(AppScreen.CHAT) },
                        onRefresh = {
                            vm.refreshAllSettings()
                            vm.refreshInspector()
                            vm.refreshCodeIntelligence()
                        },
                        onLoadTools = { vm.refreshEnvTools(checkUpdates = false) },
                        onCheckToolUpdates = { vm.refreshEnvTools(checkUpdates = true) },
                        onRunToolAction = vm::runEnvToolAction,
                        onOpenStats = { vm.navigateTo(AppScreen.STATS) },
                        onLoadConfigFile = vm::loadConfigFile,
                        onSaveConfigFile = vm::saveConfigFile,
                        onDeleteConfigFile = vm::deleteConfigFile,
                        onTestTts = onSpeakText,
                        onExportBackupJson = vm::exportBackupJson,
                        onImportBackupJson = vm::importBackupJson,
                        onUpsertProvider = vm::upsertProvider,
                        onDeleteProvider = vm::deleteProvider,
                        onTestProvider = vm::testProviderDirect,
                        onDiscoverModels = vm::discoverProviderModelsDirect,
                        onSaveFallbackModels = vm::saveFallbackModels,
                        onRefreshAgy = vm::refreshAgyOverview,
                        onRunAgyBinaryAction = vm::runAgyBinaryAction,
                        onSwitchAgyAccount = vm::switchAgyAccount,
                        onLogoutAgyAccount = vm::logoutAgyAccount,
                        onFetchAgyUsage = vm::fetchAgyUsage,
                        onStartAgyOAuth = vm::startAgyOAuth,
                        onSubmitAgyOAuthCode = vm::submitAgyOAuthCode,
                        onCancelAgyOAuth = vm::cancelAgyOAuth,
                        onBackupAgyVault = onBackupAgyVault,
                        onRestoreAgyVault = onRestoreAgyVault,
                        onRefreshProfiles = vm::refreshProfiles,
                        onOpenProfileDetail = vm::openProfileDetail,
                        onCloseProfileDetail = vm::closeProfileDetail,
                        onCreateProfile = vm::createAgentProfile,
                        onUpdateProfileMeta = vm::updateAgentProfileMeta,
                        onActivateProfile = vm::activateAgentProfile,
                        onDeleteProfile = vm::deleteAgentProfile,
                        onSaveProfileFile = vm::saveAgentProfileFile,
                        onAddProfileMemory = vm::addAgentProfileMemory,
                        onUpdateProfileMemory = vm::updateAgentProfileMemory,
                        onDeleteProfileMemory = vm::deleteAgentProfileMemory,
                        onUpsertProfileSkill = vm::upsertAgentProfileSkill,
                        onToggleProfileSkill = vm::toggleAgentProfileSkill,
                        onDeleteProfileSkill = vm::deleteAgentProfileSkill,
                        onApprovePendingSkill = vm::approvePendingSkill,
                        onDismissPendingSkill = vm::dismissPendingSkill,
                        onRefreshInfinite = vm::refreshInfiniteOverview,
                        onRunInfiniteAction = vm::runInfiniteAction,
                        onStartInfiniteSidecar = vm::startInfiniteSidecar,
                        onStopInfiniteSidecar = vm::stopInfiniteSidecar,
                        onSetInfiniteMode = vm::setInfiniteMode,
                        onInfiniteNewIp = vm::infiniteNewIp,
                        onInfiniteCheckIp = vm::infiniteCheckIp,
                        onInfiniteClearBurned = vm::infiniteClearBurned,
                        onInfiniteCancelRotation = vm::infiniteCancelRotation,
                        onInfiniteAutoConnect = vm::infiniteAutoConnect,
                        onRefreshInfiniteModels = vm::refreshInfiniteModels,
                        onSaveInfiniteOptions = vm::saveInfiniteOptions,
                        onResetInfiniteDefaults = vm::resetInfiniteDefaults,
                        onFetchInfiniteProxyList = vm::fetchInfiniteProxyList,
                        onLoadInfiniteDiagnostics = vm::loadInfiniteDiagnostics,
                        onUpsertMcp = vm::upsertMcpServer,
                        onDeleteMcp = vm::deleteMcpServer,
                        onReloadMcp = vm::reloadMcpTools,
                        onSaveTelegram = vm::saveTelegramConfig,
                        onSaveSearchKeys = vm::saveSearchKeys,
                        onCreateAutomation = vm::createAutomation,
                        onToggleAutomation = vm::toggleAutomation,
                        onDeleteAutomation = vm::deleteAutomation,
                        onSetAutoApprove = vm::setAutoApprove,
                        onSetStorageMode = vm::setStorageMode,
                        onSetThemeMode = vm::setThemeMode,
                        onSetDynamicColor = vm::setDynamicColor,
                        onSetThemePalette = vm::setThemePalette,
                        onSetAppFontFamily = vm::setAppFontFamily,
                        onSetCodeFontFamily = vm::setCodeFontFamily,
                        onSetProgressBarStyle = vm::setProgressBarStyle,
                        onSetChatDensity = vm::setChatDensity,
                        onSetChatFontSize = vm::setChatFontSize,
                        onSetCodeFontSize = vm::setCodeFontSize,
                        onSetHideScreenPreview = vm::setHideScreenPreview,
                        onSetTtsAutoSpeak = vm::setTtsAutoSpeak,
                        onSetTtsSpeechRate = vm::setTtsSpeechRate,
                        onOpenContainerSetup = { vm.navigateTo(AppScreen.SETUP) },
                        onStartContainer = vm::startContainer,
                        onStopContainer = vm::stopContainer
                    )
                }
            }

            // Sleek floating top pill toast (never covers composer, adapts cleanly to Dark/AMOLED/Light)
            val toastScheme = MaterialTheme.colorScheme
            val currentToast = activeToast.orEmpty()
            val isErrorToast = remember(currentToast) {
                val low = currentToast.lowercase()
                low.contains("fail") || low.contains("error") || low.contains("too large") || low.contains("denied")
            }
            AnimatedVisibility(
                visible = toastVisible && currentToast.isNotBlank(),
                enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
                exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 54.dp, start = 20.dp, end = 20.dp)
            ) {
                Surface(
                    onClick = { toastVisible = false },
                    shape = CircleShape,
                    color = toastScheme.surfaceContainerHighest,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, toastScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.widthIn(max = 320.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isErrorToast) toastScheme.error else toastScheme.primary)
                        )
                        Text(
                            text = currentToast,
                            style = MaterialTheme.typography.labelLarge,
                            color = toastScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
