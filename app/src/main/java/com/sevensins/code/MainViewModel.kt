package com.sevensins.code

import com.sevensins.code.data.shrinkImageForModel
import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sevensins.code.data.AgentProfileDetail
import com.sevensins.code.data.AgyOAuthStateData
import com.sevensins.code.data.AgyOverviewData
import com.sevensins.code.data.AgyQuotaData
import com.sevensins.code.data.AndroidStorageMode
import com.sevensins.code.data.AppFontFamily
import com.sevensins.code.data.AttachmentItem
import com.sevensins.code.data.AttachmentMediaCache
import com.sevensins.code.data.AutomationItemData
import com.sevensins.code.data.ChatDensity
import com.sevensins.code.data.CodeFontFamily
import com.sevensins.code.data.ConfigFileData
import com.sevensins.code.data.ConnectionManager
import com.sevensins.code.data.ContextBreakdownData
import com.sevensins.code.data.CustomProvider
import com.sevensins.code.data.DaemonClient
import com.sevensins.code.data.DeviceBridgeStatusData
import com.sevensins.code.data.DirListingData
import com.sevensins.code.data.DroidspacesController
import com.sevensins.code.data.DroidspacesStatus
import com.sevensins.code.data.EcosystemOverviewData
import com.sevensins.code.data.EngineContextData
import com.sevensins.code.data.EngineUiState
import com.sevensins.code.data.EnvDoctorData
import com.sevensins.code.data.EnvToolJobData
import com.sevensins.code.data.FileCheckpointData
import com.sevensins.code.data.FilePreviewData
import com.sevensins.code.data.GitCommitItem
import com.sevensins.code.data.GitDiffData
import com.sevensins.code.data.GitStatusData
import com.sevensins.code.data.HookItemData
import com.sevensins.code.data.InfiniteOptionsData
import com.sevensins.code.data.InfiniteOverviewData
import com.sevensins.code.data.PrefsStore
import com.sevensins.code.data.ProfilesOverviewData
import com.sevensins.code.data.ProgressBarStyle
import com.sevensins.code.data.ProviderApiMode
import com.sevensins.code.data.ProviderCustomHeader
import com.sevensins.code.data.ProviderTestResult
import com.sevensins.code.data.RepoMapData
import com.sevensins.code.data.RequestLogItemData
import com.sevensins.code.data.SavedAnswerItem
import com.sevensins.code.data.SearchConfigData
import com.sevensins.code.data.SshHostData
import com.sevensins.code.data.StructuredMemoryData
import com.sevensins.code.data.TelegramConfigData
import com.sevensins.code.data.TerminalSnapshotData
import com.sevensins.code.data.ThemeMode
import com.sevensins.code.data.ThemePalette
import com.sevensins.code.data.UsageStatsBundle
import com.sevensins.code.data.UserPrefs
import com.sevensins.code.data.WorkspaceExecResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AppScreen {
    SETUP,
    CHAT,
    FILES,
    TERMINAL,
    STATS,
    BUILD_TEST,
    SETTINGS
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val prefsStore = PrefsStore(application)
    private val controller = DroidspacesController(application)

    private val daemonClient: DaemonClient = DaemonClient(
        appContext = application,
        scope = viewModelScope,
        onAuthRejected = {
            viewModelScope.launch {
                val recovered = connectionManager.resyncTokenAndReconnect()
                if (!recovered) {
                    _activeScreen.value = AppScreen.SETUP
                    showToast("Daemon token expired. Reconnect container.")
                }
            }
        }
    )

    private val connectionManager: ConnectionManager =
        ConnectionManager(prefsStore, controller, daemonClient)

    val droidspacesStatus: StateFlow<DroidspacesStatus> = connectionManager.status
    val engineState: StateFlow<EngineUiState> = daemonClient.state

    private val _prefs = MutableStateFlow(prefsStore.loadPrefs())
    val prefs: StateFlow<UserPrefs> = _prefs.asStateFlow()

    private val _activeScreen = MutableStateFlow(AppScreen.SETUP)
    val activeScreen: StateFlow<AppScreen> = _activeScreen.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _providers = MutableStateFlow<List<CustomProvider>>(emptyList())
    val providers: StateFlow<List<CustomProvider>> = _providers.asStateFlow()

    private val _fallbackModels = MutableStateFlow<List<String>>(emptyList())
    val fallbackModels: StateFlow<List<String>> = _fallbackModels.asStateFlow()

    private val _providerTestResult = MutableStateFlow<ProviderTestResult?>(null)
    val providerTestResult: StateFlow<ProviderTestResult?> = _providerTestResult.asStateFlow()

    private val _sessionContext = MutableStateFlow(EngineContextData())
    val sessionContext: StateFlow<EngineContextData> = _sessionContext.asStateFlow()

    private val _checkpoints = MutableStateFlow<List<FileCheckpointData>>(emptyList())
    val checkpoints: StateFlow<List<FileCheckpointData>> = _checkpoints.asStateFlow()

    private val _gitStatus = MutableStateFlow(GitStatusData())
    val gitStatus: StateFlow<GitStatusData> = _gitStatus.asStateFlow()

    private val _selectedGitDiff = MutableStateFlow<GitDiffData?>(null)
    val selectedGitDiff: StateFlow<GitDiffData?> = _selectedGitDiff.asStateFlow()

    private val _ecosystem = MutableStateFlow(EcosystemOverviewData())
    val ecosystem: StateFlow<EcosystemOverviewData> = _ecosystem.asStateFlow()

    private val _dirListing = MutableStateFlow(DirListingData())
    val dirListing: StateFlow<DirListingData> = _dirListing.asStateFlow()

    private val _openedFile = MutableStateFlow<FilePreviewData?>(null)
    val openedFile: StateFlow<FilePreviewData?> = _openedFile.asStateFlow()

    private val _terminalState = MutableStateFlow(TerminalSnapshotData())
    val terminalState: StateFlow<TerminalSnapshotData> = _terminalState.asStateFlow()

    private val _telegramConfig = MutableStateFlow(TelegramConfigData())
    val telegramConfig: StateFlow<TelegramConfigData> = _telegramConfig.asStateFlow()

    private val _searchConfig = MutableStateFlow(SearchConfigData())
    val searchConfig: StateFlow<SearchConfigData> = _searchConfig.asStateFlow()

    private val _automations = MutableStateFlow<List<AutomationItemData>>(emptyList())
    val automations: StateFlow<List<AutomationItemData>> = _automations.asStateFlow()

    private val _memories = MutableStateFlow<List<StructuredMemoryData>>(emptyList())
    val memories: StateFlow<List<StructuredMemoryData>> = _memories.asStateFlow()

    private val _requestLog = MutableStateFlow<List<RequestLogItemData>>(emptyList())
    val requestLog: StateFlow<List<RequestLogItemData>> = _requestLog.asStateFlow()

    private val _deviceBridgeStatus = MutableStateFlow(DeviceBridgeStatusData())
    val deviceBridgeStatus: StateFlow<DeviceBridgeStatusData> = _deviceBridgeStatus.asStateFlow()

    /** Text of a prompt that failed to send, handed back to the composer. */
    val failedDraft = MutableStateFlow<String?>(null)
    private val _pendingAttachments = MutableStateFlow<List<AttachmentItem>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachmentItem>> = _pendingAttachments.asStateFlow()

    private val _attachmentUploading = MutableStateFlow(false)
    val attachmentUploading: StateFlow<Boolean> = _attachmentUploading.asStateFlow()

    private val _chatDraft = MutableStateFlow("")
    val chatDraft: StateFlow<String> = _chatDraft.asStateFlow()

    fun updateChatDraft(text: String) {
        _chatDraft.value = text
    }

    private val _savedAnswers = MutableStateFlow(prefsStore.loadSavedAnswers())
    val savedAnswers: StateFlow<List<SavedAnswerItem>> = _savedAnswers.asStateFlow()

    private val _usageStats = MutableStateFlow(UsageStatsBundle())
    val usageStats: StateFlow<UsageStatsBundle> = _usageStats.asStateFlow()

    private val _improvingPrompt = MutableStateFlow(false)
    val improvingPrompt: StateFlow<Boolean> = _improvingPrompt.asStateFlow()

    private val _repoMap = MutableStateFlow(RepoMapData())
    val repoMap: StateFlow<RepoMapData> = _repoMap.asStateFlow()

    private val _profilesOverview = MutableStateFlow(ProfilesOverviewData())
    val profilesOverview: StateFlow<ProfilesOverviewData> = _profilesOverview.asStateFlow()

    private val _selectedProfileDetail = MutableStateFlow<AgentProfileDetail?>(null)
    val selectedProfileDetail: StateFlow<AgentProfileDetail?> = _selectedProfileDetail.asStateFlow()

    private val _hooks = MutableStateFlow<List<HookItemData>>(emptyList())
    val hooks: StateFlow<List<HookItemData>> = _hooks.asStateFlow()

    private val _buildTestRunning = MutableStateFlow(false)
    val buildTestRunning: StateFlow<Boolean> = _buildTestRunning.asStateFlow()

    private val _buildTestResult = MutableStateFlow<WorkspaceExecResult?>(null)
    val buildTestResult: StateFlow<WorkspaceExecResult?> = _buildTestResult.asStateFlow()

    private val _contextBreakdown = MutableStateFlow(ContextBreakdownData())
    val contextBreakdown: StateFlow<ContextBreakdownData> = _contextBreakdown.asStateFlow()

    private val _envDoctor = MutableStateFlow(EnvDoctorData())
    val envDoctor: StateFlow<EnvDoctorData> = _envDoctor.asStateFlow()

    private val _gitCommits = MutableStateFlow<List<GitCommitItem>>(emptyList())
    val gitCommits: StateFlow<List<GitCommitItem>> = _gitCommits.asStateFlow()

    private val _sshHosts = MutableStateFlow<List<SshHostData>>(emptyList())
    val sshHosts: StateFlow<List<SshHostData>> = _sshHosts.asStateFlow()

    private val _workspaceProjects = MutableStateFlow(DirListingData())
    val workspaceProjects: StateFlow<DirListingData> = _workspaceProjects.asStateFlow()

    private val _configFile = MutableStateFlow(ConfigFileData())
    val configFile: StateFlow<ConfigFileData> = _configFile.asStateFlow()

    private val _envToolJobs = MutableStateFlow<Map<String, EnvToolJobData>>(emptyMap())
    val envToolJobs: StateFlow<Map<String, EnvToolJobData>> = _envToolJobs.asStateFlow()

    private val _checkingToolUpdates = MutableStateFlow(false)
    val checkingToolUpdates: StateFlow<Boolean> = _checkingToolUpdates.asStateFlow()

    private val _infiniteOverview = MutableStateFlow(InfiniteOverviewData())
    val infiniteOverview: StateFlow<InfiniteOverviewData> = _infiniteOverview.asStateFlow()

    private val _checkingInfiniteUpdates = MutableStateFlow(false)
    val checkingInfiniteUpdates: StateFlow<Boolean> = _checkingInfiniteUpdates.asStateFlow()

    private val _agyOverview = MutableStateFlow(AgyOverviewData())
    val agyOverview: StateFlow<AgyOverviewData> = _agyOverview.asStateFlow()

    private val _checkingAgyUpdates = MutableStateFlow(false)
    val checkingAgyUpdates: StateFlow<Boolean> = _checkingAgyUpdates.asStateFlow()

    private val _agyOAuth = MutableStateFlow(AgyOAuthStateData())
    val agyOAuth: StateFlow<AgyOAuthStateData> = _agyOAuth.asStateFlow()

    private val _agyQuota = MutableStateFlow(AgyQuotaData())
    val agyQuota: StateFlow<AgyQuotaData> = _agyQuota.asStateFlow()

    private var agyOAuthPollJob: Job? = null

    private val _terminalInitialCommand = MutableStateFlow<String?>(null)
    val terminalInitialCommand: StateFlow<String?> = _terminalInitialCommand.asStateFlow()

    private var toolJobsPollJob: Job? = null

    private var terminalPollJob: Job? = null

    init {
        viewModelScope.launch {
            val fast = connectionManager.tryFastAutoConnect()
            if (fast) {
                _activeScreen.value = AppScreen.CHAT
                refreshProviders()
                refreshInfiniteOverview(checkUpdates = false)
                refreshAgyOverview()
            } else {
                connectionManager.scanContainers()
            }
        }
    }

    fun onAppResumed() {
        daemonClient.ensureConnected()
        viewModelScope.launch {
            daemonClient.refreshState()
        }
    }

    fun reconnectNow() {
        daemonClient.ensureConnected()
        viewModelScope.launch {
            val ok = daemonClient.refreshState().isSuccess
            if (!ok) {
                val resynced = connectionManager.resyncTokenAndReconnect()
                if (resynced) {
                    daemonClient.refreshState()
                } else {
                    showToast("Reconnecting to Linux container…")
                }
            }
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    private fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun navigateTo(screen: AppScreen) {
        _activeScreen.value = screen
        if (screen != AppScreen.TERMINAL) {
            stopTerminalPolling()
        }
        when (screen) {
            AppScreen.FILES -> loadDir(engineState.value.cwd.ifBlank { null })
            AppScreen.TERMINAL -> Unit
            AppScreen.STATS -> refreshUsageStats()
            AppScreen.BUILD_TEST -> loadDir(engineState.value.cwd.ifBlank { null })
            AppScreen.SETTINGS -> refreshAllSettings()
            AppScreen.SETUP -> scanContainers()
            AppScreen.CHAT -> Unit
        }
    }

    // ─── Containers & Setup ─────────────────────────────────────────────────

    fun scanContainers() {
        viewModelScope.launch {
            connectionManager.scanContainers()
        }
    }

    fun selectContainer(name: String) {
        connectionManager.selectContainer(name)
        _prefs.value = prefsStore.loadPrefs()
    }

    fun setStorageMode(mode: AndroidStorageMode) {
        val next = _prefs.value.copy(androidStorageMode = mode)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setThemeMode(mode: ThemeMode) {
        val next = _prefs.value.copy(themeMode = mode)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setDynamicColor(enabled: Boolean) {
        val next = _prefs.value.copy(dynamicColor = enabled)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setThemePalette(palette: ThemePalette) {
        val next = _prefs.value.copy(themePalette = palette)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setAppFontFamily(font: AppFontFamily) {
        val next = _prefs.value.copy(appFontFamily = font)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setCodeFontFamily(font: CodeFontFamily) {
        val next = _prefs.value.copy(codeFontFamily = font)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setProgressBarStyle(style: ProgressBarStyle) {
        val next = _prefs.value.copy(progressBarStyle = style)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setChatDensity(density: ChatDensity) {
        val next = _prefs.value.copy(chatDensity = density)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setChatFontSize(sp: Float) {
        val next = _prefs.value.copy(chatFontSizeSp = sp.coerceIn(13f, 19f))
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setCodeFontSize(sp: Float) {
        val next = _prefs.value.copy(codeFontSizeSp = sp.coerceIn(10f, 16f))
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setHideScreenPreview(hide: Boolean) {
        val next = _prefs.value.copy(hideScreenPreview = hide)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setTtsAutoSpeak(enabled: Boolean) {
        val next = _prefs.value.copy(ttsAutoSpeak = enabled)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun setTtsSpeechRate(rate: Float) {
        val next = _prefs.value.copy(ttsSpeechRate = rate.coerceIn(0.6f, 1.8f))
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun saveAnswerBookmark(content: String) {
        if (content.isBlank()) return
        val sid = engineState.value.sessionId.orEmpty()
        val title = engineState.value.title.ifBlank { "Chat" }
        val item = SavedAnswerItem(
            id = "saved-${System.currentTimeMillis()}",
            sessionId = sid,
            sessionTitle = title,
            content = content.trim()
        )
        val next = listOf(item) + _savedAnswers.value.filterNot { it.content == item.content }
        prefsStore.saveSavedAnswers(next)
        _savedAnswers.value = next
        showToast("Answer saved")
    }

    fun deleteSavedAnswer(id: String) {
        val next = _savedAnswers.value.filterNot { it.id == id }
        prefsStore.saveSavedAnswers(next)
        _savedAnswers.value = next
    }

    fun exportBackupJson(): String = prefsStore.exportBackupJson()

    fun importBackupJson(raw: String) {
        val res = prefsStore.importBackupJson(raw)
        if (res.isSuccess) {
            _prefs.value = prefsStore.loadPrefs()
            _savedAnswers.value = prefsStore.loadSavedAnswers()
            showToast("Settings backup imported")
        } else {
            showToast(res.exceptionOrNull()?.message ?: "Invalid backup JSON")
        }
    }

    fun uploadAttachmentFromUri(uri: Uri) {
        viewModelScope.launch {
            _attachmentUploading.value = true
            try {
                val app = getApplication<Application>()
                val loaded = withContext(Dispatchers.IO) {
                    val cr = app.contentResolver
                    val mime = cr.getType(uri) ?: "application/octet-stream"
                    var name = "attachment"
                    var declaredSize = -1L
                    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIdx >= 0) name = c.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: name
                            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIdx >= 0 && !c.isNull(sizeIdx)) declaredSize = c.getLong(sizeIdx)
                        }
                    }
                    val maxBytes = 60L * 1024L * 1024L
                    if (declaredSize > maxBytes) {
                        return@withContext Result.failure<Triple<String, String, ByteArray>>(
                            IllegalArgumentException("File too large (max 60 MB)")
                        )
                    }
                    if (!name.contains('.')) {
                        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                            ?: when {
                                mime.equals("video/mp4", ignoreCase = true) -> "mp4"
                                mime.equals("video/webm", ignoreCase = true) -> "webm"
                                mime.equals("video/quicktime", ignoreCase = true) -> "mov"
                                mime.equals("image/png", ignoreCase = true) -> "png"
                                mime.equals("image/webp", ignoreCase = true) -> "webp"
                                mime.equals("image/jpeg", ignoreCase = true) -> "jpg"
                                else -> null
                            }
                        if (!ext.isNullOrBlank()) name = "$name.$ext"
                    }
                    val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext Result.failure(IllegalStateException("Could not read selected file"))
                    if (bytes.size.toLong() > maxBytes) {
                        return@withContext Result.failure(IllegalArgumentException("File too large (max 60 MB)"))
                    }
                    Result.success(Triple(name, mime, bytes))
                }
                val (name, mime, bytes) = loaded.getOrElse {
                    showToast(it.message ?: "Failed to read attachment")
                    return@launch
                }
                uploadAttachmentInternal(name, mime, bytes)
            } finally {
                _attachmentUploading.value = false
            }
        }
    }

    fun uploadAttachment(filename: String, mimeType: String, bytes: ByteArray) {
        viewModelScope.launch {
            _attachmentUploading.value = true
            try {
                uploadAttachmentInternal(filename, mimeType, bytes)
            } finally {
                _attachmentUploading.value = false
            }
        }
    }

    private suspend fun uploadAttachmentInternal(filename: String, mimeType: String, bytes: ByteArray) {
        val modelCopy = withContext(Dispatchers.Default) {
            shrinkImageForModel(filename, mimeType, bytes)
        }
        daemonClient.uploadAttachment(filename, mimeType, bytes, modelCopy)
            .onSuccess { att ->
                val app = getApplication<Application>()
                withContext(Dispatchers.IO) {
                    AttachmentMediaCache.seedLocalBytes(app, att, bytes)
                }
                val withPreview = if (att.isImage && bytes.size <= 6 * 1024 * 1024) {
                    att.copy(localPreviewBytes = bytes)
                } else {
                    att
                }
                _pendingAttachments.value = _pendingAttachments.value + withPreview
                showToast("Attached ${att.name}")
            }
            .onFailure { showToast(it.message ?: "Attachment upload failed") }
    }

    fun replacePendingAttachment(oldId: String, editedBytes: ByteArray) {
        val existing = _pendingAttachments.value.firstOrNull { it.id == oldId } ?: return
        viewModelScope.launch {
            _attachmentUploading.value = true
            try {
                val usePng = existing.mimeType.equals("image/png", ignoreCase = true)
                val targetMime = if (usePng) "image/png" else "image/jpeg"
                val baseName = existing.name.substringBeforeLast('.').ifBlank { "marked" }
                val fileName = if (usePng) "$baseName.png" else "$baseName.jpg"
                val modelCopy = withContext(Dispatchers.Default) {
                    shrinkImageForModel(fileName, targetMime, editedBytes)
                }
                daemonClient.uploadAttachment(fileName, targetMime, editedBytes, modelCopy)
                    .onSuccess { uploaded ->
                        val app = getApplication<Application>()
                        withContext(Dispatchers.IO) {
                            AttachmentMediaCache.seedLocalBytes(app, uploaded, editedBytes)
                        }
                        val updated = uploaded.copy(
                            localPreviewBytes = if (editedBytes.size <= 6 * 1024 * 1024) editedBytes else null
                        )
                        _pendingAttachments.value = _pendingAttachments.value.map {
                            if (it.id == oldId) updated else it
                        }
                        showToast("Updated ${updated.name}")
                    }
                    .onFailure { showToast(it.message ?: "Failed saving marked image") }
            } finally {
                _attachmentUploading.value = false
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == id }
    }

    fun refreshUsageStats() {
        viewModelScope.launch {
            daemonClient.getUsageStats(engineState.value.sessionId)
                .onSuccess { _usageStats.value = it }
            daemonClient.getRequestLog()
                .onSuccess { _requestLog.value = it }
        }
    }

    fun refreshCodeIntelligence() {
        viewModelScope.launch {
            val cwd = engineState.value.cwd.ifBlank { null }
            daemonClient.getRepoMap(cwd).onSuccess { _repoMap.value = it }
            daemonClient.getHooks(cwd).onSuccess { _hooks.value = it }
            daemonClient.getEnvDoctor().onSuccess { _envDoctor.value = it }
        }
    }

    fun runBuildTestCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            _buildTestRunning.value = true
            val cwd = engineState.value.cwd.ifBlank { null }
            daemonClient.execWorkspaceCommand(cwd, trimmed)
                .onSuccess { _buildTestResult.value = it }
                .onFailure { showToast(it.message ?: "Command failed") }
            _buildTestRunning.value = false
        }
    }

    fun cloneGitRepo(url: String, targetDirName: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return
        viewModelScope.launch {
            val dirArg = targetDirName.trim().takeIf { it.isNotEmpty() && !it.contains(" ") } ?: ""
            val cmd = if (dirArg.isNotEmpty()) "git clone '$cleanUrl' '$dirArg'" else "git clone '$cleanUrl'"
            showToast("Cloning repository into /root/workspace…")
            daemonClient.execWorkspaceCommand("/root/workspace", cmd, 240L)
                .onSuccess { res ->
                    if (res.ok) {
                        val dest = if (dirArg.isNotEmpty()) "/root/workspace/$dirArg"
                        else "/root/workspace/${cleanUrl.substringAfterLast('/').removeSuffix(".git")}"
                        createNewSession(dest)
                        showToast("Cloned & opened $dest")
                    } else {
                        showToast("Clone failed: ${(res.stderr.ifBlank { res.stdout }).take(140)}")
                    }
                }
                .onFailure { showToast(it.message ?: "Clone failed") }
        }
    }

    fun togglePinSession(sessionId: String) {
        val cur = _prefs.value.pinnedSessionIds
        val updated = if (sessionId in cur) cur - sessionId else cur + sessionId
        val next = _prefs.value.copy(pinnedSessionIds = updated)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun toggleArchiveSession(sessionId: String) {
        val cur = _prefs.value.archivedSessionIds
        val updated = if (sessionId in cur) cur - sessionId else cur + sessionId
        val next = _prefs.value.copy(archivedSessionIds = updated)
        prefsStore.savePrefs(next)
        _prefs.value = next
    }

    fun connectSelectedContainer(name: String = droidspacesStatus.value.selectedContainer) {
        if (name.isBlank()) {
            showToast("Select a Linux container first")
            return
        }
        viewModelScope.launch {
            val res = connectionManager.connectContainer(name, _prefs.value.androidStorageMode)
            if (res.isSuccess) {
                _activeScreen.value = AppScreen.CHAT
                refreshProviders()
            } else {
                showToast(res.exceptionOrNull()?.message ?: "Could not connect to $name")
            }
        }
    }

    fun connectManual(url: String, token: String) {
        viewModelScope.launch {
            val res = connectionManager.connectManual(url, token)
            if (res.isSuccess) {
                _activeScreen.value = AppScreen.CHAT
                refreshProviders()
            } else {
                showToast(res.exceptionOrNull()?.message ?: "Manual connection failed")
            }
        }
    }

    fun startContainer(name: String) {
        viewModelScope.launch {
            val r = connectionManager.startContainer(name)
            showToast(if (r.isSuccess) "Started $name" else r.exceptionOrNull()?.message ?: "Start failed")
        }
    }

    fun stopContainer(name: String) {
        viewModelScope.launch {
            val r = connectionManager.stopContainer(name)
            showToast(if (r.isSuccess) "Stopped $name" else r.exceptionOrNull()?.message ?: "Stop failed")
        }
    }

    // ─── Chat, Steering & Sessions ──────────────────────────────────────────

    fun sendPrompt(text: String) {
        val trimmed = text.trim()
        val atts = _pendingAttachments.value
        if (trimmed.isEmpty() && atts.isEmpty()) return
        viewModelScope.launch {
            if (!engineState.value.connected) {
                daemonClient.ensureConnected()
            }
            val isBusy = engineState.value.busy
            val res = if (isBusy && !trimmed.startsWith("/")) {
                daemonClient.enqueuePrompt(trimmed, "steer", atts)
            } else {
                daemonClient.sendPrompt(trimmed, atts)
            }
            if (res.isFailure) {
                failedDraft.value = trimmed
                showToast(res.exceptionOrNull()?.message ?: "Failed to send prompt")
            } else {
                _pendingAttachments.value = emptyList()
                if (isBusy && !trimmed.startsWith("/")) {
                    showToast("Queued as mid-run steering note")
                } else {
                    // Sync immediately over HTTP so the user message & live spinner never stall if WS lagged
                    daemonClient.refreshState()
                }
            }
        }
    }

    fun runSlashCommand(command: String) {
        sendPrompt(command)
    }

    fun cancelTurn() {
        viewModelScope.launch {
            daemonClient.cancelTurn()
        }
    }

    fun resolvePermission(rpcId: String, optionId: String, autoApprove: Boolean = false) {
        viewModelScope.launch {
            val r = daemonClient.resolvePermission(rpcId, optionId, autoApprove)
            if (r.isFailure) showToast(r.exceptionOrNull()?.message ?: "Permission response failed")
        }
    }

    fun setAutoApprove(enabled: Boolean) {
        viewModelScope.launch {
            daemonClient.setAutoApprove(enabled)
        }
    }

    fun setConfigOption(configId: String, value: String) {
        viewModelScope.launch {
            if (!engineState.value.connected) {
                daemonClient.ensureConnected()
            }
            val r = daemonClient.setConfigOption(configId, value)
            if (r.isFailure) {
                showToast(r.exceptionOrNull()?.message ?: "Config update failed")
            }
        }
    }

    fun createNewSession(cwd: String? = null) {
        viewModelScope.launch {
            val r = daemonClient.createSession(cwd)
            if (r.isFailure) showToast(r.exceptionOrNull()?.message ?: "Could not create session")
        }
    }

    fun loadSession(sessionId: String, cwd: String? = null) {
        viewModelScope.launch {
            val r = daemonClient.loadSession(sessionId, cwd)
            if (r.isFailure) showToast(r.exceptionOrNull()?.message ?: "Could not load session")
        }
    }

    fun forkSession() {
        viewModelScope.launch {
            val r = daemonClient.forkSession()
            showToast(if (r.isSuccess) "Forked session" else r.exceptionOrNull()?.message ?: "Fork failed")
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        viewModelScope.launch {
            val r = daemonClient.renameSession(sessionId, newTitle)
            if (r.isFailure) showToast(r.exceptionOrNull()?.message ?: "Rename failed")
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            val r = daemonClient.deleteSession(sessionId)
            if (r.isFailure) showToast(r.exceptionOrNull()?.message ?: "Delete failed")
        }
    }

    // ─── Inspector: Goals, Context, Checkpoints, Git, Ecosystem ────────────

    fun refreshInspector() {
        viewModelScope.launch {
            val sid = engineState.value.sessionId
            val cwd = engineState.value.cwd.ifBlank { null }
            daemonClient.getSessionContext(sid).onSuccess { _sessionContext.value = it }
            daemonClient.listCheckpoints(sid).onSuccess { _checkpoints.value = it }
            daemonClient.getGitStatus(cwd).onSuccess { _gitStatus.value = it }
            daemonClient.getEcosystemOverview().onSuccess { _ecosystem.value = it }
            daemonClient.getContextBreakdown(sid).onSuccess { _contextBreakdown.value = it }
        }
    }

    fun refreshSessions() {
        viewModelScope.launch {
            daemonClient.refreshState()
            refreshInspector()
        }
    }

    fun startGoal(
        objective: String,
        verifyCommand: String,
        maxTurns: Int,
        maxMinutes: Int,
        keepImproving: Boolean
    ) {
        viewModelScope.launch {
            val r = daemonClient.startGoal(objective, verifyCommand, maxTurns, maxMinutes, keepImproving)
            showToast(if (r.isSuccess) "Autonomous goal started" else r.exceptionOrNull()?.message ?: "Goal start failed")
        }
    }

    fun stopGoal() {
        viewModelScope.launch {
            val r = daemonClient.stopGoal()
            showToast(if (r.isSuccess) "Goal stopped" else r.exceptionOrNull()?.message ?: "Stop goal failed")
        }
    }

    fun resumeGoal() {
        viewModelScope.launch {
            val r = daemonClient.resumeGoal()
            showToast(if (r.isSuccess) "Goal resumed" else r.exceptionOrNull()?.message ?: "Resume goal failed")
        }
    }

    fun saveSessionContext(summary: String, pinnedInstructions: String) {
        viewModelScope.launch {
            val r = daemonClient.updateSessionContext(summary, pinnedInstructions)
            if (r.isSuccess) {
                showToast("Session context saved")
                refreshInspector()
            } else {
                showToast(r.exceptionOrNull()?.message ?: "Failed saving context")
            }
        }
    }

    fun rewindCheckpoint(id: String) {
        viewModelScope.launch {
            val r = daemonClient.rewindCheckpoint(id)
            showToast(r.getOrElse { it.message ?: "Rewind failed" })
            refreshInspector()
        }
    }

    fun loadGitDiff(path: String) {
        viewModelScope.launch {
            val root = _gitStatus.value.root.ifBlank { engineState.value.cwd.ifBlank { null } }
            daemonClient.getGitDiff(root, path)
                .onSuccess { _selectedGitDiff.value = it }
                .onFailure { showToast(it.message ?: "Diff failed") }
        }
    }

    fun clearGitDiff() {
        _selectedGitDiff.value = null
    }

    fun upsertMcpServer(name: String, transport: String, command: String, argsText: String, url: String) {
        viewModelScope.launch {
            val args = argsText.split(" ").map { it.trim() }.filter { it.isNotEmpty() }
            daemonClient.upsertMcpServer(name, transport, command, args, url)
                .onSuccess {
                    _ecosystem.value = it
                    showToast("MCP server '$name' saved")
                }
                .onFailure { showToast(it.message ?: "MCP save failed") }
        }
    }

    fun deleteMcpServer(name: String) {
        viewModelScope.launch {
            daemonClient.deleteMcpServer(name)
                .onSuccess {
                    _ecosystem.value = it
                    showToast("Removed MCP '$name'")
                }
                .onFailure { showToast(it.message ?: "Delete MCP failed") }
        }
    }

    fun reloadMcpTools() {
        viewModelScope.launch {
            daemonClient.reloadMcpTools()
                .onSuccess {
                    showToast("MCP servers reloaded")
                    refreshInspector()
                }
                .onFailure { showToast(it.message ?: "MCP reload failed") }
        }
    }

    // ─── Files & Code Editor ────────────────────────────────────────────────

    fun loadDir(path: String? = null, showHidden: Boolean = false) {
        viewModelScope.launch {
            daemonClient.listDir(path, showHidden)
                .onSuccess { _dirListing.value = it }
                .onFailure { showToast(it.message ?: "Failed to read directory") }
        }
    }

    fun openFile(path: String) {
        viewModelScope.launch {
            daemonClient.previewFile(path)
                .onSuccess { _openedFile.value = it }
                .onFailure { showToast(it.message ?: "Failed opening file") }
        }
    }

    fun closeOpenedFile() {
        _openedFile.value = null
    }

    fun saveOpenedFile(path: String, content: String) {
        viewModelScope.launch {
            daemonClient.saveFile(path, content)
                .onSuccess {
                    _openedFile.value = _openedFile.value?.copy(content = content, size = content.length.toLong())
                    showToast("Saved ${path.substringAfterLast('/')}")
                }
                .onFailure { showToast(it.message ?: "Save failed") }
        }
    }

    fun createNewFile(parent: String, name: String) {
        viewModelScope.launch {
            daemonClient.createFile(parent, name, "")
                .onSuccess { createdPath ->
                    loadDir(parent)
                    if (createdPath.isNotEmpty()) openFile(createdPath)
                }
                .onFailure { showToast(it.message ?: "Create file failed") }
        }
    }

    fun createNewDir(parent: String, name: String) {
        viewModelScope.launch {
            daemonClient.createDir(parent, name)
                .onSuccess { loadDir(parent) }
                .onFailure { showToast(it.message ?: "Create folder failed") }
        }
    }

    fun renameFsEntry(path: String, newName: String) {
        viewModelScope.launch {
            daemonClient.renameFs(path, newName)
                .onSuccess { loadDir(_dirListing.value.current) }
                .onFailure { showToast(it.message ?: "Rename failed") }
        }
    }

    fun deleteFsEntry(path: String) {
        viewModelScope.launch {
            daemonClient.deleteFs(path)
                .onSuccess {
                    if (_openedFile.value?.path == path) _openedFile.value = null
                    loadDir(_dirListing.value.current)
                }
                .onFailure { showToast(it.message ?: "Delete failed") }
        }
    }

    // ─── Linux PTY Terminal ─────────────────────────────────────────────────

    private fun stopTerminalPolling() {
        terminalPollJob?.cancel()
        terminalPollJob = null
        daemonClient.disconnectTerminalWs()
    }

    fun sendTerminalInput(data: String) {
        if (daemonClient.sendTerminalWsInput(data)) return
        viewModelScope.launch {
            daemonClient.sendTerminalInput(data)
                .onSuccess { _terminalState.value = it }
                .onFailure { showToast(it.message ?: "Terminal write failed") }
        }
    }

    fun stopTerminal() {
        if (daemonClient.sendTerminalWsStop()) return
        viewModelScope.launch {
            daemonClient.stopTerminal()
            daemonClient.getTerminalState().onSuccess { _terminalState.value = it }
        }
    }

    fun resizeTerminal(cols: Int, rows: Int) {
        val c = cols.coerceIn(40, 220)
        val r = rows.coerceIn(12, 80)
        if (daemonClient.sendTerminalWsResize(c, r)) return
        viewModelScope.launch {
            daemonClient.resizeTerminal(c, r)
        }
    }

    fun loadConfigFile(target: String) {
        viewModelScope.launch {
            daemonClient.getConfigFile(target)
                .onSuccess { _configFile.value = it }
                .onFailure { showToast(it.message ?: "Failed loading config") }
        }
    }

    fun saveConfigFile(target: String, content: String) {
        viewModelScope.launch {
            daemonClient.saveConfigFile(target, content)
                .onSuccess { path ->
                    _configFile.value = _configFile.value.copy(target = target, path = path, exists = true, content = content)
                    showToast("Saved ${path.substringAfterLast('/')}")
                }
                .onFailure { showToast(it.message ?: "Save failed") }
        }
    }

    fun deleteConfigFile(target: String) {
        viewModelScope.launch {
            daemonClient.deleteConfigFile(target)
                .onSuccess { path ->
                    showToast("Deleted ${path.substringAfterLast('/')}")
                    daemonClient.getConfigFile(target).onSuccess { _configFile.value = it }
                }
                .onFailure { showToast(it.message ?: "Delete failed") }
        }
    }

    fun refreshWorkspaceProjects() {
        viewModelScope.launch {
            daemonClient.listDir("/root/workspace", false).onSuccess { _workspaceProjects.value = it }
            daemonClient.listSshHosts().onSuccess { _sshHosts.value = it }
        }
    }

    fun switchToWorkspace(path: String) {
        viewModelScope.launch {
            daemonClient.createSession(path)
                .onSuccess { showToast("Opened workspace ${path.substringAfterLast('/')}") }
                .onFailure { showToast(it.message ?: "Could not open workspace") }
        }
    }

    /** Points the current chat at [path] without starting a new session. */
    fun useFolderAsWorkspace(path: String) {
        if (engineState.value.busy) {
            showToast("Wait for the current task to finish")
            return
        }
        viewModelScope.launch {
            val sid = engineState.value.sessionId
            val result = if (sid.isNullOrBlank()) {
                daemonClient.createSession(path).map { }
            } else {
                daemonClient.loadSession(sid, path)
            }
            result
                .onSuccess {
                    navigateTo(AppScreen.CHAT)
                    showToast("Workspace: ${path.substringAfterLast('/')}")
                }
                .onFailure { showToast(it.message ?: "Could not change workspace") }
        }
    }

    fun createAndOpenWorkspace(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            daemonClient.createDir("/root/workspace", clean)
                .onSuccess { createdPath ->
                    val target = createdPath.ifBlank { "/root/workspace/$clean" }
                    daemonClient.createSession(target)
                    refreshWorkspaceProjects()
                    showToast("Created workspace $clean")
                }
                .onFailure { showToast(it.message ?: "Could not create workspace") }
        }
    }

    fun upsertSshHost(name: String, host: String, port: Int, user: String, remotePath: String, identityFile: String) {
        viewModelScope.launch {
            daemonClient.upsertSshHost(null, name, host, port, user, remotePath, identityFile)
                .onSuccess {
                    _sshHosts.value = it
                    showToast("Saved SSH host $name")
                }
                .onFailure { showToast(it.message ?: "SSH host save failed") }
        }
    }

    fun deleteSshHost(id: String) {
        viewModelScope.launch {
            daemonClient.deleteSshHost(id)
                .onSuccess { _sshHosts.value = it }
                .onFailure { showToast(it.message ?: "Delete failed") }
        }
    }

    fun testSshHost(id: String) {
        viewModelScope.launch {
            daemonClient.testSshHost(id)
                .onSuccess { (ok, msg) -> showToast(if (ok) "SSH OK: ${msg.take(80)}" else "SSH failed: ${msg.take(100)}") }
                .onFailure { showToast(it.message ?: "SSH test failed") }
        }
    }

    fun consumeTerminalInitialCommand() {
        _terminalInitialCommand.value = null
    }

    fun refreshEnvTools(checkUpdates: Boolean = false) {
        viewModelScope.launch {
            if (checkUpdates) _checkingToolUpdates.value = true
            daemonClient.getEnvDoctor(checkUpdates)
                .onSuccess {
                    _envDoctor.value = it
                    if (checkUpdates) {
                        val updCount = it.tools.count { t -> t.hasUpdate }
                        showToast(if (updCount > 0) "$updCount update(s) available" else "All installed tools are up to date")
                    }
                }
                .onFailure {
                    if (checkUpdates) showToast(it.message ?: "Update check failed")
                }
            if (checkUpdates) _checkingToolUpdates.value = false
        }
    }

    fun runEnvToolAction(toolId: String, action: String) {
        viewModelScope.launch {
            daemonClient.runEnvToolAction(toolId, action)
                .onSuccess { job ->
                    _envToolJobs.value = _envToolJobs.value + (toolId to job)
                    startEnvToolJobPolling()
                }
                .onFailure { showToast(it.message ?: "Package action failed") }
        }
    }

    private fun startEnvToolJobPolling() {
        if (toolJobsPollJob?.isActive == true) return
        toolJobsPollJob = viewModelScope.launch {
            while (true) {
                delay(450)
                val jobs = daemonClient.getEnvToolJobs().getOrNull() ?: continue
                val nextMap = jobs.associateBy { it.toolId }
                val prevMap = _envToolJobs.value
                _envToolJobs.value = nextMap

                val justFinished = nextMap.values.any { j ->
                    j.status != "running" && prevMap[j.toolId]?.status == "running"
                }
                if (justFinished) {
                    daemonClient.getEnvDoctor(false).onSuccess { _envDoctor.value = it }
                    daemonClient.getInfiniteOverview(false).onSuccess { _infiniteOverview.value = it }
                    daemonClient.getAgyOverview(false).onSuccess { _agyOverview.value = it }
                    daemonClient.refreshState()
                }
                if (nextMap.values.none { it.status == "running" }) {
                    break
                }
            }
        }
    }

    fun openSshInTerminal(host: SshHostData) {
        val idArg = if (host.identityFile.isNotBlank()) " -i '${host.identityFile}'" else ""
        val remoteCmd = if (host.remotePath.isNotBlank()) " -t 'cd \"${host.remotePath}\" && exec \$SHELL -l'" else ""
        _terminalInitialCommand.value = "ssh -p ${host.port}$idArg ${host.user}@${host.host}$remoteCmd\n"
        _activeScreen.value = AppScreen.TERMINAL
    }

    fun refreshGitPanel() {
        viewModelScope.launch {
            val cwd = engineState.value.cwd.ifBlank { null }
            daemonClient.getGitStatus(cwd).onSuccess { _gitStatus.value = it }
            daemonClient.getGitLog(cwd).onSuccess { _gitCommits.value = it }
        }
    }

    fun gitCommitAll(message: String) {
        if (message.isBlank()) return
        viewModelScope.launch {
            val root = _gitStatus.value.root.ifBlank { engineState.value.cwd.ifBlank { null } }
            daemonClient.gitCommit(root, message.trim(), true)
                .onSuccess {
                    showToast("Committed changes")
                    refreshGitPanel()
                }
                .onFailure { showToast(it.message ?: "Commit failed") }
        }
    }

    fun gitPush() {
        viewModelScope.launch {
            val root = _gitStatus.value.root.ifBlank { engineState.value.cwd.ifBlank { null } }
            daemonClient.gitPush(root)
                .onSuccess { showToast("Pushed to remote"); refreshGitPanel() }
                .onFailure { showToast(it.message ?: "Push failed") }
        }
    }

    fun gitPull() {
        viewModelScope.launch {
            val root = _gitStatus.value.root.ifBlank { engineState.value.cwd.ifBlank { null } }
            daemonClient.gitPull(root)
                .onSuccess { showToast("Pulled latest"); refreshGitPanel() }
                .onFailure { showToast(it.message ?: "Pull failed") }
        }
    }

    fun improvePrompt(draft: String, mode: String, onImproved: (String) -> Unit) {
        val clean = draft.trim()
        if (clean.length < 4 || _improvingPrompt.value) return
        viewModelScope.launch {
            _improvingPrompt.value = true
            daemonClient.improvePrompt(clean, mode)
                .onSuccess { improved ->
                    if (improved.isNotBlank()) onImproved(improved)
                }
                .onFailure { showToast(it.message ?: "Could not improve prompt") }
            _improvingPrompt.value = false
        }
    }

    // ─── Settings: Providers, Bot, Cron, Search, Memory, Debug ─────────────

    fun refreshAllSettings() {
        refreshProviders()
        refreshInfiniteOverview(checkUpdates = false)
        refreshAgyOverview()
        refreshProfiles()
        viewModelScope.launch {
            daemonClient.getTelegramConfig().onSuccess { _telegramConfig.value = it }
            daemonClient.getSearchConfig().onSuccess { _searchConfig.value = it }
            daemonClient.listAutomations().onSuccess { _automations.value = it }
            daemonClient.listStructuredMemories(engineState.value.cwd.ifBlank { null })
                .onSuccess { _memories.value = it }
            daemonClient.getRequestLog().onSuccess { _requestLog.value = it }
            daemonClient.getDeviceBridgeStatus().onSuccess { _deviceBridgeStatus.value = it }
            daemonClient.getEcosystemOverview().onSuccess { _ecosystem.value = it }
            daemonClient.getUsageStats(engineState.value.sessionId).onSuccess { _usageStats.value = it }
            val cwd = engineState.value.cwd.ifBlank { null }
            daemonClient.getRepoMap(cwd).onSuccess { _repoMap.value = it }
            daemonClient.getHooks(cwd).onSuccess { _hooks.value = it }
            daemonClient.getEnvDoctor().onSuccess { _envDoctor.value = it }
        }
    }

    fun refreshProviders() {
        viewModelScope.launch {
            daemonClient.getProviders().onSuccess { (list, fb) ->
                _providers.value = list
                _fallbackModels.value = fb
            }
        }
    }

    fun upsertProvider(
        id: String?,
        name: String,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        extraKeysCsv: String,
        headers: List<ProviderCustomHeader>,
        models: List<String>,
        defaultModel: String
    ) {
        viewModelScope.launch {
            val extra = extraKeysCsv.lines().flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }
            daemonClient.upsertProvider(
                id = id,
                name = name,
                apiMode = apiMode,
                baseUrl = baseUrl,
                apiKey = apiKey,
                extraApiKeys = if (extraKeysCsv.isBlank()) null else extra,
                models = models,
                defaultModel = defaultModel.ifBlank { models.firstOrNull().orEmpty() },
                headers = headers,
                enabled = true,
                setActive = false
            ).onSuccess {
                _providers.value = it
                showToast("Saved provider $name")
            }.onFailure {
                showToast(it.message ?: "Provider save failed")
            }
        }
    }

    suspend fun testProviderDirect(id: String): ProviderTestResult {
        val res = daemonClient.testProvider(id)
        return res.getOrElse {
            ProviderTestResult(ok = false, message = it.message ?: "Test failed")
        }
    }

    suspend fun discoverProviderModelsDirect(
        id: String?,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        headers: List<ProviderCustomHeader>
    ): ProviderTestResult {
        val res = daemonClient.discoverModels(id, apiMode, baseUrl, apiKey, headers)
        return res.getOrElse {
            ProviderTestResult(ok = false, message = it.message ?: "Discover failed")
        }
    }

    // ─── OpenCode Infinite Plugin ───────────────────────────────────────────

    fun refreshInfiniteOverview(checkUpdates: Boolean = false) {
        viewModelScope.launch {
            if (checkUpdates) _checkingInfiniteUpdates.value = true
            daemonClient.getInfiniteOverview(checkUpdates)
                .onSuccess { _infiniteOverview.value = it }
                .onFailure {
                    if (checkUpdates) showToast(it.message ?: "Could not check OpenCode Infinite")
                }
            if (checkUpdates) _checkingInfiniteUpdates.value = false
        }
    }

    fun runInfiniteAction(action: String) {
        viewModelScope.launch {
            daemonClient.runInfiniteAction(action)
                .onSuccess {
                    val initJob = EnvToolJobData(
                        toolId = "opencode-infinite",
                        action = action,
                        status = "running",
                        phase = "Starting…",
                        progress = 0.05f
                    )
                    _envToolJobs.value = _envToolJobs.value + ("opencode-infinite" to initJob)
                    startEnvToolJobPolling()
                }
                .onFailure { showToast(it.message ?: "OpenCode Infinite action failed") }
        }
    }

    private fun runInfiniteControlAction(
        actionLabel: String,
        fallbackError: String,
        fallbackSuccess: String? = null,
        pollWhileRunning: Boolean = true,
        block: suspend () -> Result<org.json.JSONObject>
    ) {
        viewModelScope.launch {
            _infiniteOverview.value = _infiniteOverview.value.copy(busy = true, busyAction = actionLabel)
            val poller = if (pollWhileRunning) {
                launch {
                    while (true) {
                        delay(2000L)
                        daemonClient.getInfiniteOverview(false).onSuccess { fresh ->
                            _infiniteOverview.value = fresh.copy(busy = true, busyAction = actionLabel)
                        }
                    }
                }
            } else {
                null
            }
            val result = try {
                block()
            } finally {
                poller?.cancel()
            }
            result
                .onSuccess { obj ->
                    val ok = obj.optBoolean("ok", true)
                    val msg = obj.optString("message").trim()
                    val ip = obj.optString("ip").trim()
                    val feedback = when {
                        msg.isNotBlank() -> msg
                        !ok -> fallbackError
                        ip.isNotBlank() -> "Exit IP: $ip"
                        !fallbackSuccess.isNullOrBlank() -> fallbackSuccess
                        else -> null
                    }
                    if (!feedback.isNullOrBlank()) showToast(feedback)
                }
                .onFailure {
                    showToast(it.message ?: fallbackError)
                }
            daemonClient.getInfiniteOverview(false)
                .onSuccess { _infiniteOverview.value = it.copy(busy = false, busyAction = null) }
                .onFailure { _infiniteOverview.value = _infiniteOverview.value.copy(busy = false, busyAction = null) }
        }
    }

    fun startInfiniteSidecar() {
        viewModelScope.launch {
            _infiniteOverview.value = _infiniteOverview.value.copy(busy = true, busyAction = "Starting engine…")
            daemonClient.startInfiniteSidecar()
                .onSuccess {
                    _infiniteOverview.value = it.copy(busy = false, busyAction = null)
                    showToast("OpenCode Infinite started")
                }
                .onFailure {
                    _infiniteOverview.value = _infiniteOverview.value.copy(busy = false, busyAction = null)
                    showToast(it.message ?: "Start failed")
                }
        }
    }

    fun stopInfiniteSidecar() {
        viewModelScope.launch {
            _infiniteOverview.value = _infiniteOverview.value.copy(busy = true, busyAction = "Stopping engine…")
            daemonClient.stopInfiniteSidecar()
                .onSuccess {
                    _infiniteOverview.value = it.copy(busy = false, busyAction = null)
                    showToast("OpenCode Infinite stopped")
                }
                .onFailure {
                    _infiniteOverview.value = _infiniteOverview.value.copy(busy = false, busyAction = null)
                    showToast(it.message ?: "Stop failed")
                }
        }
    }

    fun setInfiniteMode(mode: String) {
        val label = if (mode.equals("NONE", ignoreCase = true)) "DIRECT" else mode.uppercase()
        runInfiniteControlAction(
            actionLabel = "Switching to $label…",
            fallbackError = "Mode switch failed",
            fallbackSuccess = "Switched to $label"
        ) { daemonClient.setInfiniteMode(mode) }
    }

    fun infiniteNewIp() {
        runInfiniteControlAction(
            actionLabel = "Finding clean exit IP…",
            fallbackError = "New IP failed",
            fallbackSuccess = "Exit IP updated"
        ) { daemonClient.infiniteNewIp() }
    }

    fun infiniteCheckIp() {
        runInfiniteControlAction(
            actionLabel = "Checking current exit IP…",
            fallbackError = "Check IP failed"
        ) { daemonClient.infiniteCheckIp() }
    }

    fun infiniteClearBurned() {
        runInfiniteControlAction(
            actionLabel = "Clearing spent IPs…",
            fallbackError = "Clear failed",
            fallbackSuccess = "Cleared spent IPs",
            pollWhileRunning = false
        ) { daemonClient.infiniteClearBurned() }
    }

    fun infiniteCancelRotation() {
        viewModelScope.launch {
            daemonClient.infiniteCancel()
                .onSuccess { obj ->
                    val msg = obj.optString("message").trim().ifBlank { "Rotation cancelled" }
                    showToast(msg)
                    refreshInfiniteOverview(false)
                }
                .onFailure { showToast(it.message ?: "Cancel failed") }
        }
    }

    fun infiniteAutoConnect() {
        runInfiniteControlAction(
            actionLabel = "Auto-connecting best route…",
            fallbackError = "Auto-connect failed",
            fallbackSuccess = "Connected"
        ) { daemonClient.infiniteAutoConnect() }
    }

    fun refreshInfiniteModels() {
        viewModelScope.launch {
            _infiniteOverview.value = _infiniteOverview.value.copy(busy = true, busyAction = "Syncing models…")
            daemonClient.refreshInfiniteModels()
                .onSuccess { list ->
                    showToast("Synced ${list.size} OpenCode Infinite model(s)")
                    refreshInfiniteOverview(false)
                }
                .onFailure {
                    _infiniteOverview.value = _infiniteOverview.value.copy(busy = false, busyAction = null)
                    showToast(it.message ?: "Model sync failed")
                }
        }
    }

    fun saveInfiniteOptions(opts: InfiniteOptionsData) {
        runInfiniteControlAction(
            actionLabel = "Saving options…",
            fallbackError = "Save options failed",
            fallbackSuccess = "Infinite options saved",
            pollWhileRunning = false
        ) { daemonClient.saveInfiniteOptions(opts) }
    }

    fun resetInfiniteDefaults() {
        runInfiniteControlAction(
            actionLabel = "Resetting defaults…",
            fallbackError = "Reset failed",
            fallbackSuccess = "Reset to defaults",
            pollWhileRunning = false
        ) { daemonClient.resetInfiniteDefaults() }
    }

    suspend fun fetchInfiniteProxyList(url: String): Result<String> = daemonClient.infiniteFetchProxyList(url)

    suspend fun loadInfiniteDiagnostics(): Result<String> = daemonClient.getInfiniteDiagnostics()

    // ─── Agy Account (Antigravity CLI OAuth, Vault & Usage) ─────────────────

    fun refreshAgyOverview(checkUpdates: Boolean = false) {
        viewModelScope.launch {
            if (checkUpdates) _checkingAgyUpdates.value = true
            daemonClient.getAgyOverview(checkUpdates)
                .onSuccess { _agyOverview.value = it }
                .onFailure {
                    if (checkUpdates) showToast(it.message ?: "Could not check Agy updates")
                }
            if (checkUpdates) _checkingAgyUpdates.value = false
        }
    }

    fun runAgyBinaryAction(action: String) {
        viewModelScope.launch {
            daemonClient.runAgyBinaryAction(action)
                .onSuccess {
                    val initJob = EnvToolJobData(
                        toolId = "agy",
                        action = action,
                        status = "running",
                        phase = "Starting…",
                        progress = 0.04f
                    )
                    _envToolJobs.value = _envToolJobs.value + ("agy" to initJob)
                    startEnvToolJobPolling()
                }
                .onFailure { showToast(it.message ?: "Agy binary action failed") }
        }
    }

    fun switchAgyAccount(profileId: String) {
        viewModelScope.launch {
            daemonClient.switchAgyAccount(profileId)
                .onSuccess {
                    _agyOverview.value = it
                    daemonClient.refreshState()
                    showToast("Switched Agy account")
                }
                .onFailure { showToast(it.message ?: "Account switch failed") }
        }
    }

    fun logoutAgyAccount(profileId: String) {
        viewModelScope.launch {
            daemonClient.logoutAgyAccount(profileId)
                .onSuccess {
                    _agyOverview.value = it
                    daemonClient.refreshState()
                    showToast("Signed out Agy account")
                }
                .onFailure { showToast(it.message ?: "Logout failed") }
        }
    }

    fun fetchAgyUsage(profileId: String? = null) {
        viewModelScope.launch {
            _agyQuota.value = _agyQuota.value.copy(loading = true, profileId = profileId, error = null)
            daemonClient.getAgyUsage(profileId)
                .onSuccess { _agyQuota.value = it }
                .onFailure {
                    _agyQuota.value = AgyQuotaData(loading = false, profileId = profileId, error = it.message ?: "Usage check failed")
                }
        }
    }

    fun startAgyOAuth() {
        viewModelScope.launch {
            daemonClient.startAgyOAuth()
                .onSuccess { st ->
                    _agyOAuth.value = st
                    startAgyOAuthPolling()
                }
                .onFailure {
                    _agyOAuth.value = AgyOAuthStateData(active = true, error = it.message ?: "Failed starting login")
                }
        }
    }

    private fun startAgyOAuthPolling() {
        agyOAuthPollJob?.cancel()
        agyOAuthPollJob = viewModelScope.launch {
            while (true) {
                delay(900)
                val st = daemonClient.getAgyOAuthState().getOrNull() ?: continue
                val wasActive = _agyOAuth.value.active
                _agyOAuth.value = st
                if (!st.active) {
                    if (wasActive) {
                        refreshAgyOverview()
                        daemonClient.refreshState()
                        showToast("Agy account added")
                    }
                    break
                }
            }
        }
    }

    fun submitAgyOAuthCode(code: String) {
        val clean = code.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            _agyOAuth.value = _agyOAuth.value.copy(verifying = true, error = null)
            daemonClient.submitAgyOAuthCode(clean)
                .onFailure {
                    _agyOAuth.value = _agyOAuth.value.copy(verifying = false, error = it.message ?: "Code submit failed")
                }
        }
    }

    fun cancelAgyOAuth() {
        agyOAuthPollJob?.cancel()
        agyOAuthPollJob = null
        viewModelScope.launch {
            daemonClient.cancelAgyOAuth()
            _agyOAuth.value = AgyOAuthStateData()
        }
    }

    fun exportAgyVault(writeBytes: (ByteArray) -> Result<Unit>) {
        viewModelScope.launch {
            daemonClient.exportAgyVaultZip()
                .onSuccess { bytes ->
                    val written = withContext(Dispatchers.IO) { writeBytes(bytes) }
                    written
                        .onSuccess { showToast("Saved Agy accounts backup") }
                        .onFailure { showToast(it.message ?: "Could not save backup file") }
                }
                .onFailure { showToast(it.message ?: "Backup export failed") }
        }
    }

    fun importAgyVaultBytes(bytes: ByteArray) {
        viewModelScope.launch {
            daemonClient.importAgyVaultZip(bytes)
                .onSuccess { (count, overview) ->
                    _agyOverview.value = overview
                    daemonClient.refreshState()
                    showToast("Restored $count Agy account(s)")
                }
                .onFailure { showToast(it.message ?: "Restore backup failed") }
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch {
            daemonClient.deleteProvider(id)
                .onSuccess { _providers.value = it; showToast("Deleted provider") }
                .onFailure { showToast(it.message ?: "Delete failed") }
        }
    }

    fun saveFallbackModels(csv: String) {
        viewModelScope.launch {
            val list = csv.lines().flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }
            daemonClient.setFallbackModels(list)
                .onSuccess { _fallbackModels.value = it; showToast("Fallback chain saved") }
                .onFailure { showToast(it.message ?: "Save failed") }
        }
    }

    fun saveTelegramConfig(enabled: Boolean, botToken: String, chatIdsCsv: String, defaultCwd: String) {
        viewModelScope.launch {
            val ids = chatIdsCsv.split(",", " ", "\n").mapNotNull { it.trim().toLongOrNull() }
            daemonClient.updateTelegramConfig(enabled, botToken, ids, defaultCwd)
                .onSuccess { _telegramConfig.value = it; showToast("Telegram settings saved") }
                .onFailure { showToast(it.message ?: "Telegram save failed") }
        }
    }

    fun saveSearchKeys(exa: String, tavily: String, brave: String, serper: String, jina: String) {
        viewModelScope.launch {
            daemonClient.updateSearchConfig(
                exa = exa.takeIf { it.isNotBlank() },
                tavily = tavily.takeIf { it.isNotBlank() },
                brave = brave.takeIf { it.isNotBlank() },
                serper = serper.takeIf { it.isNotBlank() },
                jina = jina.takeIf { it.isNotBlank() }
            ).onSuccess { _searchConfig.value = it; showToast("Search keys updated") }
                .onFailure { showToast(it.message ?: "Search config failed") }
        }
    }

    fun createAutomation(name: String, prompt: String, cwd: String, kind: String, value: String) {
        viewModelScope.launch {
            daemonClient.createAutomation(name, prompt, cwd, kind, value)
                .onSuccess {
                    daemonClient.listAutomations().onSuccess { _automations.value = it }
                    showToast("Automation created")
                }
                .onFailure { showToast(it.message ?: "Create automation failed") }
        }
    }

    fun toggleAutomation(id: String, enabled: Boolean) {
        viewModelScope.launch {
            daemonClient.toggleAutomation(id, enabled).onSuccess {
                daemonClient.listAutomations().onSuccess { _automations.value = it }
            }
        }
    }

    fun deleteAutomation(id: String) {
        viewModelScope.launch {
            daemonClient.deleteAutomation(id).onSuccess {
                daemonClient.listAutomations().onSuccess { _automations.value = it }
                showToast("Automation removed")
            }
        }
    }

    fun refreshMemories() {
        viewModelScope.launch {
            daemonClient.listStructuredMemories(engineState.value.cwd.ifBlank { null })
                .onSuccess { _memories.value = it }
                .onFailure { showToast(it.message ?: "Could not load memory") }
        }
    }

    fun upsertMemory(folder: String, scope: String, content: String, triggersCsv: String, pinned: Boolean) {
        viewModelScope.launch {
            val triggers = triggersCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val cwd = if (scope == "project") engineState.value.cwd else ""
            daemonClient.upsertStructuredMemory(null, folder, scope, cwd, content, triggers, pinned)
                .onSuccess {
                    daemonClient.listStructuredMemories(engineState.value.cwd.ifBlank { null })
                        .onSuccess { _memories.value = it }
                    showToast("Memory saved")
                }
                .onFailure { showToast(it.message ?: "Memory save failed") }
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            daemonClient.deleteStructuredMemory(id).onSuccess {
                daemonClient.listStructuredMemories(engineState.value.cwd.ifBlank { null })
                    .onSuccess { _memories.value = it }
            }
        }
    }

    // ─── Agent Profiles & Approval-Gated Learned Skills ─────────────────────

    fun refreshProfiles() {
        viewModelScope.launch {
            daemonClient.getProfilesOverview().onSuccess { ov ->
                _profilesOverview.value = ov
                val cur = _selectedProfileDetail.value
                if (cur != null && cur.id == ov.active.id) {
                    _selectedProfileDetail.value = ov.active
                }
            }
        }
    }

    fun openProfileDetail(id: String) {
        viewModelScope.launch {
            daemonClient.getProfileDetail(id)
                .onSuccess { _selectedProfileDetail.value = it }
                .onFailure { showToast(it.message ?: "Failed loading profile") }
        }
    }

    fun closeProfileDetail() {
        _selectedProfileDetail.value = null
    }

    fun createAgentProfile(name: String, description: String, autoLearnSkills: Boolean) {
        viewModelScope.launch {
            daemonClient.createProfile(name, description, autoLearnSkills)
                .onSuccess { ov ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = ov.active
                    showToast("Created profile ${ov.active.name}")
                }
                .onFailure { showToast(it.message ?: "Create profile failed") }
        }
    }

    fun updateAgentProfileMeta(id: String, name: String, description: String, autoLearnSkills: Boolean) {
        viewModelScope.launch {
            daemonClient.updateProfileMeta(id, name, description, autoLearnSkills)
                .onSuccess { ov ->
                    _profilesOverview.value = ov
                    if (_selectedProfileDetail.value?.id == id) {
                        daemonClient.getProfileDetail(id).onSuccess { _selectedProfileDetail.value = it }
                    }
                    showToast("Profile updated")
                }
                .onFailure { showToast(it.message ?: "Update failed") }
        }
    }

    fun activateAgentProfile(id: String) {
        viewModelScope.launch {
            daemonClient.activateProfile(id)
                .onSuccess { ov ->
                    _profilesOverview.value = ov
                    showToast("Active profile: ${ov.active.name}")
                }
                .onFailure { showToast(it.message ?: "Switch profile failed") }
        }
    }

    fun deleteAgentProfile(id: String) {
        viewModelScope.launch {
            daemonClient.deleteProfile(id)
                .onSuccess { ov ->
                    _profilesOverview.value = ov
                    if (_selectedProfileDetail.value?.id == id) {
                        _selectedProfileDetail.value = null
                    }
                    showToast("Deleted profile")
                }
                .onFailure { showToast(it.message ?: "Delete profile failed") }
        }
    }

    fun saveAgentProfileFile(id: String, target: String, content: String) {
        viewModelScope.launch {
            daemonClient.saveProfileFile(id, target, content)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                    showToast("Saved ${if (target == "soul") "SOUL.md" else "AGENTS.md"}")
                }
                .onFailure { showToast(it.message ?: "Save failed") }
        }
    }

    fun addAgentProfileMemory(id: String, content: String) {
        viewModelScope.launch {
            daemonClient.addProfileMemory(id, content)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                    showToast("Memory added")
                }
                .onFailure { showToast(it.message ?: "Add memory failed") }
        }
    }

    fun updateAgentProfileMemory(id: String, memId: String, content: String? = null, enabled: Boolean? = null) {
        viewModelScope.launch {
            daemonClient.updateProfileMemory(id, memId, content, enabled)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                    if (content != null) showToast("Memory updated")
                }
                .onFailure { showToast(it.message ?: "Update memory failed") }
        }
    }

    fun deleteAgentProfileMemory(id: String, memId: String) {
        viewModelScope.launch {
            daemonClient.deleteProfileMemory(id, memId)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                }
                .onFailure { showToast(it.message ?: "Delete memory failed") }
        }
    }

    fun upsertAgentProfileSkill(id: String, slug: String?, name: String, description: String, content: String) {
        viewModelScope.launch {
            daemonClient.upsertProfileSkill(id, slug, name, description, content)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                    showToast("Saved skill $name")
                }
                .onFailure { showToast(it.message ?: "Save skill failed") }
        }
    }

    fun toggleAgentProfileSkill(id: String, slug: String, enabled: Boolean) {
        viewModelScope.launch {
            daemonClient.toggleProfileSkill(id, slug, enabled)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                }
                .onFailure { showToast(it.message ?: "Toggle skill failed") }
        }
    }

    fun notifyMessage(msg: String) {
        showToast(msg)
    }

    fun deleteAgentProfileSkill(id: String, slug: String) {
        viewModelScope.launch {
            daemonClient.deleteProfileSkill(id, slug)
                .onSuccess { (detail, ov) ->
                    _profilesOverview.value = ov
                    _selectedProfileDetail.value = detail
                    showToast("Removed skill")
                }
                .onFailure { showToast(it.message ?: "Remove skill failed") }
        }
    }

    fun approvePendingSkill(proposalId: String) {
        viewModelScope.launch {
            daemonClient.approvePendingSkill(proposalId)
                .onSuccess { ov ->
                    _profilesOverview.value = ov
                    val cur = _selectedProfileDetail.value
                    if (cur != null) {
                        daemonClient.getProfileDetail(cur.id).onSuccess { _selectedProfileDetail.value = it }
                    }
                    showToast("Skill added to profile")
                }
                .onFailure { showToast(it.message ?: "Could not add skill") }
        }
    }

    fun dismissPendingSkill(proposalId: String) {
        viewModelScope.launch {
            daemonClient.dismissPendingSkill(proposalId)
                .onSuccess { ov ->
                    _profilesOverview.value = ov
                    showToast("Skill dismissed")
                }
                .onFailure { showToast(it.message ?: "Dismiss failed") }
        }
    }

    override fun onCleared() {
        stopTerminalPolling()
        daemonClient.disconnect()
        super.onCleared()
    }
}
