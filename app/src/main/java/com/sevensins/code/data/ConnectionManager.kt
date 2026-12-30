package com.sevensins.code.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class ConnectionManager(
    private val prefsStore: PrefsStore,
    private val controller: DroidspacesController,
    private val daemonClient: DaemonClient
) {
    private val _status = MutableStateFlow(DroidspacesStatus())
    val status: StateFlow<DroidspacesStatus> = _status.asStateFlow()

    suspend fun tryFastAutoConnect(): Boolean {
        val prefs = prefsStore.loadPrefs()
        val cache = prefsStore.loadDaemonCache()
        val bundledSha = controller.bundledDaemonSha()

        val targetUrl = prefs.daemonUrlOverride.trim().ifEmpty { cache.baseUrl.trim() }
        val targetToken = cache.token.trim()
        if (targetUrl.isEmpty() || targetToken.isEmpty()) return false

        if (bundledSha.isNotEmpty() && cache.deployedSha.isNotEmpty() && cache.deployedSha != bundledSha) {
            return false
        }

        val health = controller.probeHttpHealth(targetUrl)
        if (!health.ok) return false

        val activeContainer = health.containerName.ifEmpty { cache.containerName.ifEmpty { prefs.selectedContainer } }
        _status.update {
            it.copy(
                selectedContainer = activeContainer,
                daemonReady = true,
                daemonUrl = targetUrl,
                statusMessage = "Connected to $activeContainer ($targetUrl)",
                error = null
            )
        }
        daemonClient.connect(targetUrl, targetToken)
        return true
    }

    suspend fun scanContainers(): DroidspacesScanResult {
        _status.update { it.copy(busy = true, statusMessage = "Scanning Droidspaces containers…", error = null) }
        val prefs = prefsStore.loadPrefs()
        val res = controller.scan()
        val preferred = when {
            prefs.selectedContainer.isNotEmpty() && res.containers.any { it.name == prefs.selectedContainer } ->
                prefs.selectedContainer
            res.containers.any { it.running } -> res.containers.first { it.running }.name
            res.containers.isNotEmpty() -> res.containers.first().name
            else -> ""
        }
        _status.update {
            it.copy(
                scanned = true,
                rootAvailable = res.rootAvailable,
                binaryInstalled = res.binaryInstalled,
                containers = res.containers,
                selectedContainer = preferred,
                busy = false,
                statusMessage = if (res.containers.isEmpty()) "No containers found" else "${res.containers.size} container(s) detected",
                error = res.error
            )
        }
        return res
    }

    fun selectContainer(name: String) {
        _status.update { it.copy(selectedContainer = name, error = null) }
        val prefs = prefsStore.loadPrefs()
        prefsStore.savePrefs(prefs.copy(selectedContainer = name))
    }

    suspend fun connectContainer(containerName: String, storageMode: AndroidStorageMode): Result<Unit> {
        _status.update {
            it.copy(
                selectedContainer = containerName,
                busy = true,
                statusMessage = "Preparing $containerName…",
                error = null
            )
        }
        val prefs = prefsStore.loadPrefs()
        prefsStore.savePrefs(prefs.copy(selectedContainer = containerName, androidStorageMode = storageMode))

        val res = controller.provisionAndStartDaemon(containerName, storageMode) { step ->
            _status.update { it.copy(statusMessage = step) }
        }
        if (!res.ok) {
            _status.update { it.copy(busy = false, daemonReady = false, error = res.error ?: "Provisioning failed") }
            return Result.failure(IllegalStateException(res.error ?: "Provisioning failed"))
        }

        prefsStore.saveDaemonCache(
            CachedDaemonSession(
                containerName = res.containerName,
                baseUrl = res.baseUrl,
                token = res.token,
                deployedSha = res.deployedSha
            )
        )
        _status.update {
            it.copy(
                selectedContainer = res.containerName,
                daemonReady = true,
                daemonUrl = res.baseUrl,
                busy = false,
                statusMessage = "Connected to ${res.containerName}",
                error = null
            )
        }
        daemonClient.connect(res.baseUrl, res.token)
        return Result.success(Unit)
    }

    suspend fun connectManual(url: String, token: String): Result<Unit> {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanTok = token.trim()
        if (cleanUrl.isEmpty() || cleanTok.isEmpty()) {
            return Result.failure(IllegalArgumentException("Daemon URL and token are required"))
        }
        _status.update { it.copy(busy = true, statusMessage = "Checking $cleanUrl…", error = null) }
        val health = controller.probeHttpHealth(cleanUrl)
        if (!health.ok) {
            _status.update { it.copy(busy = false, error = "No healthy sevensinscoded found at $cleanUrl") }
            return Result.failure(IllegalStateException("Unhealthy daemon"))
        }
        val prefs = prefsStore.loadPrefs()
        prefsStore.savePrefs(prefs.copy(daemonUrlOverride = cleanUrl))
        prefsStore.saveDaemonCache(
            CachedDaemonSession(
                containerName = health.containerName.ifEmpty { "manual" },
                baseUrl = cleanUrl,
                token = cleanTok,
                deployedSha = ""
            )
        )
        _status.update {
            it.copy(
                selectedContainer = health.containerName.ifEmpty { "manual" },
                daemonReady = true,
                daemonUrl = cleanUrl,
                busy = false,
                statusMessage = "Connected manually",
                error = null
            )
        }
        daemonClient.connect(cleanUrl, cleanTok)
        return Result.success(Unit)
    }

    suspend fun resyncTokenAndReconnect(): Boolean {
        val cache = prefsStore.loadDaemonCache()
        val containerName = cache.containerName.ifEmpty { _status.value.selectedContainer }
        val baseUrl = cache.baseUrl.ifEmpty { _status.value.daemonUrl }
        if (containerName.isEmpty() || baseUrl.isEmpty()) return false
        val tok = controller.readContainerToken(containerName).getOrNull() ?: return false
        prefsStore.saveDaemonCache(cache.copy(token = tok))
        daemonClient.connect(baseUrl, tok)
        return true
    }

    suspend fun startContainer(name: String): Result<Unit> {
        _status.update { it.copy(busy = true, statusMessage = "Starting $name…", error = null) }
        val r = controller.startContainer(name)
        scanContainers()
        return r
    }

    suspend fun stopContainer(name: String): Result<Unit> {
        _status.update { it.copy(busy = true, statusMessage = "Stopping $name…", error = null) }
        val r = controller.stopContainer(name)
        if (name == _status.value.selectedContainer) {
            daemonClient.disconnect()
            _status.update { it.copy(daemonReady = false) }
        }
        scanContainers()
        return r
    }
}
