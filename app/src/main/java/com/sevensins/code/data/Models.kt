package com.sevensins.code.data

enum class AndroidStorageMode(val wireName: String) {
    OFF("off"),
    READ_ONLY("ro"),
    READ_WRITE("rw");

    companion object {
        fun fromWire(v: String?): AndroidStorageMode = when (v?.lowercase()) {
            "rw", "read_write" -> READ_WRITE
            "ro", "read_only" -> READ_ONLY
            else -> OFF
        }
    }
}

data class DroidspacesContainer(
    val name: String,
    val running: Boolean,
    val daemonPort: Int? = null,
    val storageMode: AndroidStorageMode = AndroidStorageMode.OFF,
    val portForwards: String = "",
    val hostname: String = "",
    val os: String = "",
    val pid: Int? = null,
    val netMode: String = "",
    val natIp: String = "",
    val ramUsedKb: Long? = null,
    val uptime: String = ""
)

data class DroidspacesStatus(
    val scanned: Boolean = false,
    val rootAvailable: Boolean = false,
    val binaryInstalled: Boolean = false,
    val containers: List<DroidspacesContainer> = emptyList(),
    val selectedContainer: String = "",
    val daemonReady: Boolean = false,
    val daemonUrl: String = "",
    val busy: Boolean = false,
    val statusMessage: String = "",
    val error: String? = null
)

data class CachedDaemonSession(
    val containerName: String = "",
    val baseUrl: String = "",
    val token: String = "",
    val deployedSha: String = ""
)

enum class ThemeMode(val wireName: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    AMOLED("amoled", "AMOLED");

    companion object {
        fun fromWire(v: String?): ThemeMode =
            entries.firstOrNull { it.wireName.equals(v, ignoreCase = true) } ?: SYSTEM
    }
}

enum class ThemePalette(val wireName: String, val label: String) {
    BLUE("blue", "Google Blue"),
    EMERALD("emerald", "Emerald"),
    ROSE("rose", "Rose"),
    AMBER("amber", "Amber"),
    VIOLET("violet", "Violet"),
    SLATE("slate", "Slate");

    companion object {
        fun fromWire(v: String?): ThemePalette =
            entries.firstOrNull { it.wireName.equals(v, ignoreCase = true) } ?: BLUE
    }
}

enum class ChatDensity(val wireName: String, val label: String) {
    COMPACT("compact", "Compact"),
    COMFORTABLE("comfortable", "Comfortable"),
    SPACIOUS("spacious", "Spacious");

    companion object {
        fun fromWire(v: String?): ChatDensity =
            entries.firstOrNull { it.wireName.equals(v, ignoreCase = true) } ?: COMFORTABLE
    }
}

enum class AppFontFamily(val wireName: String, val label: String) {
    SYSTEM("system", "System"),
    APP("app", "App Default"),
    SANS("sans", "Sans-Serif"),
    SERIF("serif", "Serif"),
    MONO("mono", "Monospace");

    companion object {
        fun fromWire(v: String?): AppFontFamily =
            entries.firstOrNull { it.wireName.equals(v, ignoreCase = true) } ?: APP
    }
}

enum class CodeFontFamily(val wireName: String, val label: String) {
    JETBRAINS("jetbrains", "JetBrains Mono"),
    SYSTEM_MONO("system_mono", "System Mono");

    companion object {
        fun fromWire(v: String?): CodeFontFamily =
            entries.firstOrNull { it.wireName.equals(v, ignoreCase = true) } ?: JETBRAINS
    }
}

enum class ProgressBarStyle(val wireName: String, val label: String) {
    SQUIGGLY("squiggly", "Squiggly"),
    FLAT("flat", "Flat");

    companion object {
        fun fromWire(v: String?): ProgressBarStyle =
            entries.firstOrNull { it.wireName.equals(v, ignoreCase = true) } ?: SQUIGGLY
    }
}

data class SavedAnswerItem(
    val id: String,
    val sessionId: String,
    val sessionTitle: String,
    val content: String,
    val savedAt: Long = System.currentTimeMillis()
)

data class AttachmentItem(
    val id: String,
    val name: String,
    val savedName: String = "",
    val path: String,
    val mimeType: String,
    val size: Long = 0L,
    val kind: String = "file",
    val previewUrl: String? = null,
    val modelPath: String? = null,
    val modelMimeType: String? = null,
    val localPreviewBytes: ByteArray? = null
) {
    val isImage: Boolean
        get() = kind.equals("IMAGE", ignoreCase = true) ||
            mimeType.startsWith("image/", ignoreCase = true) ||
            name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")

    val isVideo: Boolean
        get() = kind.equals("VIDEO", ignoreCase = true) ||
            mimeType.startsWith("video/", ignoreCase = true) ||
            name.substringAfterLast('.', "").lowercase() in setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")

    val isVisualMedia: Boolean
        get() = isImage || isVideo

    val resolvedPreviewUrl: String?
        get() = previewUrl?.takeIf { it.isNotBlank() }
            ?: savedName.takeIf { it.isNotBlank() }?.let { "/api/uploads/$it" }
            ?: path.substringAfterLast('/').takeIf { it.isNotBlank() && path.contains("/uploads/") }?.let { "/api/uploads/$it" }

    val cacheKey: String
        get() {
            val raw = savedName.ifBlank {
                path.substringAfterLast('/').ifBlank {
                    id.ifBlank { name }
                }
            }
            return raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        }
}

data class UsageSummaryData(
    val turns: Long = 0L,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val totalDurationMs: Long = 0L,
    val avgFirstTokenMs: Long = 0L,
    val avgTokensPerSec: Double = 0.0
)

data class UsageStatsBundle(
    val session: UsageSummaryData = UsageSummaryData(),
    val lifetime: UsageSummaryData = UsageSummaryData()
)

data class RepoMapData(
    val cwd: String = "",
    val repoMap: String = ""
)

data class WorkspaceExecResult(
    val ok: Boolean,
    val exitCode: Int = 0,
    val cwd: String = "",
    val stdout: String = "",
    val stderr: String = "",
    val durationMs: Long = 0L
)

data class HookItemData(
    val event: String = "",
    val matcher: String = "",
    val command: String = "",
    val source: String = ""
)

data class ContextSliceData(
    val label: String,
    val tokens: Long
)

data class ContextBreakdownData(
    val used: Long = 0L,
    val limit: Long = 200_000L,
    val slices: List<ContextSliceData> = emptyList(),
    val hints: List<String> = emptyList()
)

data class EnvToolCheck(
    val id: String = "",
    val name: String,
    val description: String,
    val pkgManager: String = "apt",
    val packageName: String = "",
    val recommended: Boolean = false,
    val installed: Boolean,
    val path: String = "",
    val installedVersion: String = "",
    val candidateVersion: String = "",
    val hasUpdate: Boolean = false
)

data class EnvToolJobData(
    val toolId: String,
    val action: String,
    val status: String, // "running" | "done" | "error"
    val phase: String = "",
    val progress: Float = 0f,
    val log: String = "",
    val error: String? = null
)

data class EnvDoctorData(
    val container: String = "",
    val os: String = "",
    val arch: String = "",
    val checkedUpdates: Boolean = false,
    val tools: List<EnvToolCheck> = emptyList()
)

data class GitCommitItem(
    val hash: String,
    val author: String = "",
    val relativeTime: String = "",
    val subject: String = ""
)

data class SshHostData(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 22,
    val user: String,
    val remotePath: String = "",
    val identityFile: String = ""
)

data class ConfigFileData(
    val target: String = "sevensinscode",
    val path: String = "",
    val exists: Boolean = false,
    val content: String = ""
)

data class UserPrefs(
    val selectedContainer: String = "",
    val androidStorageMode: AndroidStorageMode = AndroidStorageMode.READ_ONLY,
    val daemonUrlOverride: String = "",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val themePalette: ThemePalette = ThemePalette.BLUE,
    val appFontFamily: AppFontFamily = AppFontFamily.APP,
    val codeFontFamily: CodeFontFamily = CodeFontFamily.JETBRAINS,
    val progressBarStyle: ProgressBarStyle = ProgressBarStyle.SQUIGGLY,
    val chatDensity: ChatDensity = ChatDensity.COMFORTABLE,
    val chatFontSizeSp: Float = 15f,
    val codeFontSizeSp: Float = 12f,
    val hideScreenPreview: Boolean = false,
    val ttsAutoSpeak: Boolean = false,
    val ttsSpeechRate: Float = 1.0f,
    val pinnedSessionIds: Set<String> = emptySet(),
    val archivedSessionIds: Set<String> = emptySet()
)

enum class MessageRole { USER, ASSISTANT, SYSTEM }

data class ToolCallState(
    val toolCallId: String,
    val name: String,
    val title: String,
    val status: String = "in_progress",
    val kind: String = "",
    val rawInput: String = "",
    val rawOutput: String = ""
)

data class PlanEntry(
    val content: String,
    val status: String = "pending",
    val priority: String = ""
)

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val text: String = "",
    val thought: String = "",
    val attachments: List<AttachmentItem> = emptyList(),
    val tools: List<ToolCallState> = emptyList(),
    val plan: List<PlanEntry> = emptyList(),
    val streaming: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val error: String? = null
)

data class PermissionOption(
    val optionId: String,
    val name: String,
    val kind: String = ""
)

data class PermissionRequest(
    val rpcId: String,
    val sessionId: String,
    val toolTitle: String,
    val toolName: String,
    val toolDetail: String,
    val options: List<PermissionOption>,
    val createdAt: Long = System.currentTimeMillis()
)

data class ConfigOptionItem(
    val value: String,
    val name: String,
    val description: String = "",
    val providerId: String = "",
    val providerName: String = ""
)

data class ConfigOptionGroup(
    val id: String,
    val name: String,
    val category: String = "",
    val currentValue: String = "",
    val options: List<ConfigOptionItem> = emptyList()
)

data class SlashCommandItem(
    val name: String,
    val description: String = ""
)

data class SessionSummary(
    val sessionId: String,
    val title: String,
    val cwd: String = "",
    val updatedAt: Long = 0L
)

data class ContextUsage(
    val used: Long = 0L,
    val size: Long = 0L
)

data class GoalSummaryData(
    val id: String = "",
    val objective: String = "",
    val verifyCommand: String = "",
    val status: String = "",
    val turnsUsed: Int = 0,
    val maxTurns: Int = 10,
    val tokensUsed: Long = 0L,
    val maxTokens: Long = 0L,
    val maxMinutes: Int = 0,
    val keepImproving: Boolean = false,
    val waitUntilMs: Long? = null,
    val lastCheckOutput: String = ""
)

data class LiveStatusState(
    val phase: String,
    val detail: String = "",
    val tone: String = "working",
    val step: Int = 0,
    val total: Int = 0
)

data class EngineUiState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val daemonUrl: String = "",
    val daemonVersion: String = "",
    val ready: Boolean = false,
    val busy: Boolean = false,
    val liveStatus: LiveStatusState? = null,
    val sessionId: String? = null,
    val cwd: String = "",
    val title: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val sessions: List<SessionSummary> = emptyList(),
    val configOptions: List<ConfigOptionGroup> = emptyList(),
    val availableCommands: List<SlashCommandItem> = emptyList(),
    val contextUsage: ContextUsage? = null,
    val autoApprove: Boolean = false,
    val pendingPermissions: List<PermissionRequest> = emptyList(),
    val lastError: String? = null,
    val activeGoal: GoalSummaryData? = null,
    val queueCount: Int = 0,
    val deviceBridgeConnected: Boolean = false,
    val activeProfileName: String = "",
    val pendingSkills: List<PendingSkillProposal> = emptyList()
)

enum class ProviderApiMode(val wireName: String, val label: String) {
    OPENAI_COMPATIBLE("openai_compatible", "OpenAI Chat"),
    OPENAI_RESPONSES("openai_responses", "OpenAI Responses"),
    ANTHROPIC_COMPATIBLE("anthropic_compatible", "Anthropic Messages"),
    GEMINI_COMPATIBLE("gemini_compatible", "Google Gemini");

    companion object {
        fun fromWire(v: String?): ProviderApiMode = when (v?.lowercase()) {
            "openai_responses" -> OPENAI_RESPONSES
            "anthropic_compatible" -> ANTHROPIC_COMPATIBLE
            "gemini_compatible" -> GEMINI_COMPATIBLE
            else -> OPENAI_COMPATIBLE
        }
    }
}

data class ProviderCustomHeader(
    val name: String,
    val value: String,
    val enabled: Boolean = true
)

data class CustomProvider(
    val id: String,
    val name: String,
    val apiMode: ProviderApiMode = ProviderApiMode.OPENAI_COMPATIBLE,
    val baseUrl: String = "",
    val headers: List<ProviderCustomHeader> = emptyList(),
    val hasApiKey: Boolean = false,
    val apiKeyPreview: String = "",
    val extraKeyCount: Int = 0,
    val models: List<String> = emptyList(),
    val defaultModel: String = "",
    val enabled: Boolean = true,
    val active: Boolean = false
)

data class InfiniteOptionsData(
    val auto: Boolean = true,
    val rotateForever: Boolean = false,
    val autoResumeGoal: Boolean = true,
    val warpStable: Boolean = false,
    val failClosed: Boolean = false,
    val chainProxiesViaWarp: Boolean = false,
    val attempts: Int = 15,
    val country: String = "",
    val custom: String = "",
    val rotateUrl: String = "",
    val socks: String = ""
)

data class InfiniteStatusData(
    val mode: String = "AUTO",
    val active: String = "",
    val ip: String = "",
    val proxy: String? = null,
    val gate: String = "http://127.0.0.1:18120",
    val burned: Int = 0,
    val rotating: Boolean = false,
    val recovering: Boolean = false,
    val message: String = "",
    val options: InfiniteOptionsData = InfiniteOptionsData()
)

data class InfiniteDependencyItem(
    val id: String,
    val name: String,
    val required: Boolean = true,
    val status: String = "missing", // "ready" | "outdated" | "missing"
    val version: String? = null,
    val detail: String = ""
)

data class InfiniteOverviewData(
    val installed: Boolean = false,
    val installedVersion: String? = null,
    val latestVersion: String? = null,
    val updateAvailable: Boolean = false,
    val sidecarRunning: Boolean = false,
    val wireproxyInstalled: Boolean = false,
    val psiphonInstalled: Boolean = false,
    val torInstalled: Boolean = false,
    val gateUrl: String = "http://127.0.0.1:18120",
    val models: List<String> = emptyList(),
    val dependencies: List<InfiniteDependencyItem> = emptyList(),
    val status: InfiniteStatusData? = null,
    val job: EnvToolJobData? = null,
    val busy: Boolean = false,
    val busyAction: String? = null,
    val error: String? = null
)

data class AgyAccountItem(
    val id: String,
    val email: String,
    val active: Boolean = false
)

data class AgyOverviewData(
    val installed: Boolean = false,
    val installedVersion: String? = null,
    val latestVersion: String? = null,
    val updateAvailable: Boolean = false,
    val activeProfileId: String? = null,
    val accounts: List<AgyAccountItem> = emptyList(),
    val modelsCount: Int = 0,
    val job: EnvToolJobData? = null
)

data class AgyOAuthStateData(
    val active: Boolean = false,
    val profileId: String = "",
    val authUrl: String? = null,
    val statusMessage: String = "",
    val verifying: Boolean = false,
    val error: String? = null
)

data class AgyQuotaRow(
    val group: String,
    val label: String,
    val remaining: String,
    val percent: Int? = null,
    val resetAt: String? = null,
    val description: String? = null,
    val disabled: Boolean = false
)

data class AgyQuotaData(
    val loading: Boolean = false,
    val profileId: String? = null,
    val email: String? = null,
    val tier: String? = null,
    val rows: List<AgyQuotaRow> = emptyList(),
    val error: String? = null
)

data class ProviderTestResult(
    val ok: Boolean,
    val statusCode: Int = 0,
    val latencyMs: Long = 0L,
    val discoveredModels: List<String> = emptyList(),
    val message: String = ""
)

data class FileCheckpointData(
    val id: String,
    val filePath: String,
    val existedBefore: Boolean = true,
    val addedLines: Int = 0,
    val deletedLines: Int = 0,
    val createdAt: Long = 0L
)

data class EngineContextData(
    val sessionId: String = "",
    val summary: String = "",
    val pinnedInstructions: String = "",
    val autoCompactTokens: Long? = null,
    val checkpointsCount: Int = 0,
    val queueCount: Int = 0
)

data class DirEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long = 0L,
    val modifiedAt: Long = 0L
)

data class DirListingData(
    val current: String = "",
    val parent: String? = null,
    val entries: List<DirEntry> = emptyList(),
    val quickPaths: List<DirEntry> = emptyList()
)

data class FilePreviewData(
    val path: String,
    val name: String,
    val kind: String = "text",
    val mimeType: String = "text/plain",
    val size: Long = 0L,
    val truncated: Boolean = false,
    val content: String = "",
    val error: String? = null
) {
    val isBinary: Boolean get() = kind != "text"
}

data class GitFileChange(
    val path: String,
    val status: String,
    val added: Int = 0,
    val deleted: Int = 0
)

data class GitStatusData(
    val isGit: Boolean = false,
    val root: String = "",
    val branch: String = "",
    val files: List<GitFileChange> = emptyList()
)

data class GitDiffData(
    val path: String = "",
    val diff: String = "",
    val truncated: Boolean = false
)

data class McpServerItem(
    val name: String,
    val transport: String = "stdio",
    val target: String = "",
    val enabled: Boolean = true
)

data class SkillItem(
    val name: String,
    val description: String = "",
    val source: String = "user",
    val path: String = ""
)

data class EcosystemOverviewData(
    val mcpConfigPath: String = "",
    val mcpWritable: Boolean = true,
    val mcpServers: List<McpServerItem> = emptyList(),
    val skills: List<SkillItem> = emptyList()
)

data class TelegramConfigData(
    val enabled: Boolean = false,
    val hasToken: Boolean = false,
    val tokenPreview: String = "",
    val allowedChatIds: List<Long> = emptyList(),
    val defaultCwd: String = ""
)

data class SearchProviderKeyStatus(
    val configured: Boolean = false,
    val preview: String = ""
)

data class SearchConfigData(
    val exa: SearchProviderKeyStatus = SearchProviderKeyStatus(),
    val tavily: SearchProviderKeyStatus = SearchProviderKeyStatus(),
    val brave: SearchProviderKeyStatus = SearchProviderKeyStatus(),
    val serper: SearchProviderKeyStatus = SearchProviderKeyStatus(),
    val jina: SearchProviderKeyStatus = SearchProviderKeyStatus()
)

data class AutomationItemData(
    val id: String,
    val name: String,
    val prompt: String,
    val cwd: String = "",
    val scheduleKind: String = "daily",
    val scheduleValue: String = "",
    val quietStartHour: Int? = null,
    val quietEndHour: Int? = null,
    val enabled: Boolean = true,
    val runCount: Int = 0,
    val lastStatus: String = "scheduled",
    val lastOutput: String = ""
)

data class RequestLogItemData(
    val sessionId: String = "",
    val providerId: String = "",
    val modelId: String = "",
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val durationMs: Long = 0L,
    val firstTokenMs: Long = 0L,
    val status: String = "",
    val createdAt: Long = 0L
)

data class DeviceBridgeStatusData(
    val connected: Boolean = false,
    val connectedClients: Int = 0
)

data class TerminalSnapshotData(
    val sessionId: String = "",
    val running: Boolean = false,
    val exitCode: Int? = null,
    val cwd: String = "",
    val cols: Int = 80,
    val rows: Int = 28,
    val output: String = ""
)

data class StructuredMemoryData(
    val id: String,
    val folder: String = "Fact",
    val scope: String = "global",
    val projectCwd: String = "",
    val content: String = "",
    val triggers: List<String> = emptyList(),
    val pinned: Boolean = false
)

data class ProfileMemoryItem(
    val id: String,
    val content: String,
    val enabled: Boolean = true,
    val createdAt: Long = 0L
)

data class ProfileSkillItem(
    val slug: String,
    val name: String,
    val description: String = "",
    val content: String = "",
    val enabled: Boolean = true,
    val learnedFrom: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class PendingSkillProposal(
    val id: String,
    val profileId: String,
    val profileName: String = "",
    val sessionId: String = "",
    val slug: String = "",
    val name: String,
    val description: String = "",
    val content: String = "",
    val createdAt: Long = 0L
)

data class AgentProfileSummary(
    val id: String,
    val name: String,
    val description: String = "",
    val autoLearnSkills: Boolean = true,
    val active: Boolean = false,
    val memoriesCount: Int = 0,
    val skillsCount: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class AgentProfileDetail(
    val id: String = "default",
    val name: String = "Default Agent",
    val description: String = "",
    val autoLearnSkills: Boolean = true,
    val soul: String = "",
    val agents: String = "",
    val memories: List<ProfileMemoryItem> = emptyList(),
    val skills: List<ProfileSkillItem> = emptyList()
)

data class ProfilesOverviewData(
    val activeProfileId: String = "default",
    val profiles: List<AgentProfileSummary> = emptyList(),
    val active: AgentProfileDetail = AgentProfileDetail(),
    val pendingSkills: List<PendingSkillProposal> = emptyList()
)
