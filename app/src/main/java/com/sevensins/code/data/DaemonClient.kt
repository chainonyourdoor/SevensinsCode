package com.sevensins.code.data

import android.content.Context
import com.sevensins.code.runtime.CoreForegroundService
import com.sevensins.code.runtime.DeviceRpcHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class DaemonClient(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val onAuthRejected: () -> Unit = {}
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(125, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(EngineUiState())
    val state: StateFlow<EngineUiState> = _state.asStateFlow()

    @Volatile private var baseUrl: String = ""
    @Volatile private var authToken: String = ""
    @Volatile private var ws: WebSocket? = null
    @Volatile private var termWs: WebSocket? = null
    @Volatile private var desiredConnected: Boolean = false
    private val wsGeneration = AtomicLong(0L)
    private var reconnectAttempts = 0
    private var reconnectJob: Job? = null
    private val alertedPermIds = mutableSetOf<String>()

    fun connectTerminalWs(onSnapshot: (TerminalSnapshotData) -> Unit) {
        disconnectTerminalWs()
        if (baseUrl.isEmpty() || authToken.isEmpty()) return
        val wsUrl = baseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws/terminal"
        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $authToken")
            .build()
        termWs = client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    if (obj.optString("type") == "terminal") {
                        val s = obj.optJSONObject("snapshot") ?: return
                        onSnapshot(parseTerminal(s))
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (termWs === webSocket) termWs = null
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (termWs === webSocket) termWs = null
            }
        })
    }

    fun disconnectTerminalWs() {
        termWs?.close(1000, "Terminal closed")
        termWs = null
    }

    fun sendTerminalWsInput(data: String): Boolean {
        val sock = termWs ?: return false
        return sock.send(JSONObject().put("type", "input").put("data", data).toString())
    }

    fun sendTerminalWsResize(cols: Int, rows: Int): Boolean {
        val sock = termWs ?: return false
        return sock.send(JSONObject().put("type", "resize").put("cols", cols).put("rows", rows).toString())
    }

    fun sendTerminalWsRestart(cwd: String?): Boolean {
        val sock = termWs ?: return false
        val obj = JSONObject().put("type", "restart")
        if (!cwd.isNullOrBlank()) obj.put("cwd", cwd)
        return sock.send(obj.toString())
    }

    fun sendTerminalWsStop(): Boolean {
        val sock = termWs ?: return false
        return sock.send(JSONObject().put("type", "stop").toString())
    }

    fun connect(url: String, token: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanToken = token.trim()
        if (cleanUrl.isEmpty() || cleanToken.isEmpty()) return
        val unchanged = cleanUrl == baseUrl && cleanToken == authToken && desiredConnected
        baseUrl = cleanUrl
        authToken = cleanToken
        desiredConnected = true
        DaemonAuthStore.update(cleanUrl, cleanToken)
        if (unchanged && (_state.value.connected || _state.value.connecting)) return
        reconnectAttempts = 0
        reconnectJob?.cancel()
        openWebSocket()
    }

    fun disconnect() {
        desiredConnected = false
        wsGeneration.incrementAndGet()
        reconnectJob?.cancel()
        ws?.close(1000, "Client disconnected")
        ws = null
        CoreForegroundService.release(appContext, "ws")
        CoreForegroundService.release(appContext, "turn")
        _state.update { it.copy(connected = false, connecting = false) }
    }

    fun ensureConnected() {
        if (!desiredConnected || baseUrl.isEmpty() || authToken.isEmpty()) return
        if (!_state.value.connected) {
            reconnectAttempts = 0
            reconnectJob?.cancel()
            openWebSocket()
        }
    }

    private fun openWebSocket() {
        val gen = wsGeneration.incrementAndGet()
        ws?.cancel()
        _state.update { it.copy(connecting = true, daemonUrl = baseUrl, lastError = null) }
        val wsUrl = baseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws"
        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $authToken")
            .build()

        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != wsGeneration.get()) {
                    webSocket.close(1000, "Stale socket")
                    return
                }
                reconnectAttempts = 0
                _state.update { it.copy(connected = true, connecting = false, lastError = null) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != wsGeneration.get()) return
                handleWsMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != wsGeneration.get()) return
                CoreForegroundService.release(appContext, "turn")
                if (response?.code == 401) {
                    _state.update { it.copy(connected = false, connecting = false, lastError = "Authentication expired — resyncing…") }
                    onAuthRejected()
                    return
                }
                onDisconnected(t.message ?: "Connection lost")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != wsGeneration.get()) return
                CoreForegroundService.release(appContext, "turn")
                if (desiredConnected && code != 1000) {
                    onDisconnected(reason.ifBlank { "Connection closed" })
                } else {
                    _state.update { it.copy(connected = false, connecting = false) }
                }
            }
        })
    }

    private fun onDisconnected(reason: String) {
        if (!desiredConnected) {
            _state.update { it.copy(connected = false, connecting = false) }
            return
        }
        val attempt = ++reconnectAttempts
        // Seamless silent quick reconnect on first 2 transient drops (e.g. app resume / brief Doze)
        if (attempt <= 2) {
            _state.update { it.copy(connected = false, connecting = true, lastError = null) }
            scheduleReconnect(if (attempt == 1) 450L else 1400L)
        } else {
            _state.update { it.copy(connected = false, connecting = false, lastError = reason) }
            val backoff = (2500L * (attempt - 1).coerceAtMost(4)).coerceAtMost(10_000L)
            scheduleReconnect(backoff)
        }
    }

    private fun scheduleReconnect(delayMs: Long) {
        if (!desiredConnected) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (desiredConnected && !_state.value.connected) {
                openWebSocket()
            }
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = optString(key, "").trim()
        return if (v.isEmpty() || v == "null") null else v
    }

    private fun handleWsMessage(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (obj.optString("type", "")) {
                "state" -> {
                    val s = obj.optJSONObject("state") ?: return
                    applySnapshot(s)
                }
                "turn_start" -> {
                    _state.update { it.copy(busy = true, liveStatus = null, lastError = null) }
                    CoreForegroundService.acquire(appContext, "turn", "SevensinsCode", "Agent working…", true)
                }
                "turn_end" -> {
                    val err = obj.optNullableString("error")
                    _state.update { cur ->
                        val msgs = cur.messages.toMutableList()
                        if (msgs.isNotEmpty() && msgs.last().role == MessageRole.ASSISTANT) {
                            val last = msgs.last()
                            msgs[msgs.lastIndex] = last.copy(streaming = false, error = err ?: last.error)
                        }
                        cur.copy(busy = false, liveStatus = null, messages = msgs, lastError = err ?: cur.lastError)
                    }
                    CoreForegroundService.release(appContext, "turn")
                }
                "update" -> {
                    val upd = obj.optJSONObject("update") ?: return
                    applyLiveUpdate(upd)
                }
                "permission_request" -> {
                    val pObj = obj.optJSONObject("request") ?: obj.optJSONObject("permission") ?: return
                    val perm = parsePermission(pObj) ?: return
                    _state.update { cur ->
                        val next = cur.pendingPermissions.filterNot { it.rpcId == perm.rpcId } + perm
                        cur.copy(pendingPermissions = next)
                    }
                    if (alertedPermIds.add(perm.rpcId)) {
                        CoreForegroundService.showPermissionNotification(appContext, perm)
                    }
                }
                "permission_resolved" -> {
                    val id = obj.optString("rpc_id", "")
                    if (id.isNotEmpty()) {
                        alertedPermIds.remove(id)
                        CoreForegroundService.cancelPermissionNotification(appContext, id)
                        _state.update { cur ->
                            cur.copy(pendingPermissions = cur.pendingPermissions.filterNot { it.rpcId == id })
                        }
                    }
                }
                "pending_skills_update" -> {
                    val list = parsePendingSkills(obj.optJSONArray("pending_skills"))
                    _state.update { it.copy(pendingSkills = list) }
                }
                "device_rpc_request" -> {
                    val callId = obj.optString("call_id", "")
                    val method = obj.optString("method", "").ifBlank { obj.optString("tool", "") }
                    val params = obj.optJSONObject("params") ?: obj.optJSONObject("args") ?: JSONObject()
                    if (callId.isNotEmpty() && method.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            val (ok, output) = DeviceRpcHandler.handle(appContext, method, params)
                            val reply = JSONObject()
                                .put("type", "device_rpc_response")
                                .put("call_id", callId)
                                .put("ok", ok)
                                .put("output", output)
                            ws?.send(reply.toString())
                        }
                    }
                }
                "error" -> {
                    val msg = obj.optNullableString("message") ?: "Unknown daemon error"
                    _state.update { it.copy(lastError = msg) }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applyLiveUpdate(upd: JSONObject) {
        val kind = upd.optString("sessionUpdate", "")
        when (kind) {
            "status" -> {
                val phase = upd.optString("phase", "").trim()
                val detail = upd.optString("detail", "").trim()
                val tone = upd.optString("tone", "working").trim().ifEmpty { "working" }
                val step = upd.optInt("step", 0)
                val total = upd.optInt("total", 0)
                _state.update { cur ->
                    cur.copy(
                        busy = true,
                        liveStatus = if (phase.isEmpty()) null else LiveStatusState(
                            phase = phase,
                            detail = detail,
                            tone = tone,
                            step = step,
                            total = total
                        )
                    )
                }
            }
            "agent_message_chunk" -> {
                val chunk = upd.optJSONObject("content")?.optString("text", "")
                    ?: upd.optString("text", "")
                if (chunk.isEmpty()) return
                _state.update { cur ->
                    val msgs = cur.messages.toMutableList()
                    val lastIdx = msgs.indexOfLast { it.role == MessageRole.ASSISTANT && it.streaming }
                    if (lastIdx >= 0) {
                        val m = msgs[lastIdx]
                        msgs[lastIdx] = m.copy(text = m.text + chunk)
                    } else {
                        msgs.add(ChatMessage(id = "live-${System.currentTimeMillis()}", role = MessageRole.ASSISTANT, text = chunk, streaming = true))
                    }
                    cur.copy(busy = true, liveStatus = null, messages = msgs)
                }
            }
            "agent_thought_chunk" -> {
                val chunk = upd.optJSONObject("content")?.optString("text", "")
                    ?: upd.optString("text", "")
                if (chunk.isEmpty()) return
                _state.update { cur ->
                    val msgs = cur.messages.toMutableList()
                    val lastIdx = msgs.indexOfLast { it.role == MessageRole.ASSISTANT && it.streaming }
                    if (lastIdx >= 0) {
                        val m = msgs[lastIdx]
                        msgs[lastIdx] = m.copy(thought = m.thought + chunk)
                    } else {
                        msgs.add(ChatMessage(id = "live-${System.currentTimeMillis()}", role = MessageRole.ASSISTANT, thought = chunk, streaming = true))
                    }
                    cur.copy(busy = true, liveStatus = null, messages = msgs)
                }
            }
            "tool_call", "tool_call_update" -> {
                val callId = upd.optString("toolCallId", "").ifEmpty { upd.optString("tool_call_id", "") }
                if (callId.isEmpty()) return
                val toolTitle = upd.optString("title", "").ifEmpty { upd.optString("name", "tool") }
                val toolName = upd.optString("name", "").ifEmpty { toolTitle }
                val status = upd.optString("status", "in_progress")
                val toolKind = upd.optString("kind", "")
                val rawIn = upd.optString("rawInput", "").ifEmpty { upd.optString("raw_input", "") }
                val rawOut = upd.optString("rawOutput", "").ifEmpty { upd.optString("raw_output", "") }
                _state.update { cur ->
                    val msgs = cur.messages.toMutableList()
                    val lastIdx = msgs.indexOfLast { it.role == MessageRole.ASSISTANT && it.streaming }
                    val target = if (lastIdx >= 0) msgs[lastIdx] else ChatMessage(
                        id = "live-${System.currentTimeMillis()}",
                        role = MessageRole.ASSISTANT,
                        streaming = true
                    ).also { msgs.add(it) }
                    val idx = if (lastIdx >= 0) lastIdx else msgs.lastIndex
                    val tools = target.tools.toMutableList()
                    val existingIdx = tools.indexOfFirst { it.toolCallId == callId }
                    if (existingIdx >= 0) {
                        val prev = tools[existingIdx]
                        tools[existingIdx] = prev.copy(
                            name = toolName.ifEmpty { prev.name },
                            title = toolTitle.ifEmpty { prev.title },
                            status = status.ifEmpty { prev.status },
                            kind = toolKind.ifEmpty { prev.kind },
                            rawInput = rawIn.ifEmpty { prev.rawInput },
                            rawOutput = rawOut.ifEmpty { prev.rawOutput }
                        )
                    } else {
                        tools.add(
                            ToolCallState(
                                toolCallId = callId,
                                name = toolName,
                                title = toolTitle,
                                status = status,
                                kind = toolKind,
                                rawInput = rawIn,
                                rawOutput = rawOut
                            )
                        )
                    }
                    msgs[idx] = target.copy(tools = tools)
                    cur.copy(busy = true, messages = msgs)
                }
            }
            "plan" -> {
                val arr = upd.optJSONArray("entries") ?: return
                val entries = buildList {
                    for (i in 0 until arr.length()) {
                        val e = arr.optJSONObject(i) ?: continue
                        add(
                            PlanEntry(
                                content = e.optString("content", ""),
                                status = e.optString("status", "pending"),
                                priority = e.optString("priority", "")
                            )
                        )
                    }
                }
                _state.update { cur ->
                    val msgs = cur.messages.toMutableList()
                    val lastIdx = msgs.indexOfLast { it.role == MessageRole.ASSISTANT && it.streaming }
                    if (lastIdx >= 0) {
                        msgs[lastIdx] = msgs[lastIdx].copy(plan = entries)
                    }
                    cur.copy(messages = msgs)
                }
            }
            "usage_update" -> {
                val used = upd.optLong("used", 0L)
                val size = upd.optLong("size", 0L)
                if (size > 0L) {
                    _state.update { it.copy(contextUsage = ContextUsage(used = used, size = size)) }
                }
            }
        }
    }

    private fun applySnapshot(s: JSONObject) {
        val messages = parseMessages(s.optJSONArray("messages"))
        val sessions = parseSessions(s.optJSONArray("sessions"))
        val configOptions = parseConfigOptions(s.optJSONArray("config_options"))
        val commands = parseCommands(s.optJSONArray("available_commands"))
        val perms = parsePermissions(s.optJSONArray("pending_permissions"))
        val ctx = s.optJSONObject("context_usage")?.let {
            ContextUsage(used = it.optLong("used", 0L), size = it.optLong("size", 0L))
        }
        val goal = s.optJSONObject("active_goal")?.let { parseGoal(it) }

        val activeIds = perms.map { it.rpcId }.toSet()
        alertedPermIds.retainAll(activeIds)
        for (p in perms) {
            if (alertedPermIds.add(p.rpcId)) {
                CoreForegroundService.showPermissionNotification(appContext, p)
            }
        }

        val busyNow = s.optBoolean("busy", false)
        val goalRunning = goal?.status == "running" || goal?.status == "waiting_quota"
        if (busyNow || goalRunning) {
            val label = if (goalRunning) "Autonomous goal running…" else "Agent working…"
            CoreForegroundService.acquire(appContext, "turn", "SevensinsCode", label, true)
        } else {
            CoreForegroundService.release(appContext, "turn")
        }

        _state.update { cur ->
            cur.copy(
                connected = true,
                connecting = false,
                daemonUrl = baseUrl,
                daemonVersion = s.optString("daemon_version", ""),
                ready = s.optBoolean("ready", false),
                busy = busyNow,
                liveStatus = if (busyNow) cur.liveStatus else null,
                sessionId = s.optNullableString("session_id"),
                cwd = s.optString("cwd", ""),
                title = s.optString("title", ""),
                messages = messages,
                sessions = sessions,
                configOptions = configOptions,
                availableCommands = commands,
                contextUsage = ctx,
                autoApprove = s.optBoolean("auto_approve", false),
                pendingPermissions = perms,
                lastError = s.optNullableString("last_error"),
                activeGoal = goal,
                queueCount = s.optInt("queue_count", 0),
                deviceBridgeConnected = s.optBoolean("device_bridge_connected", false),
                activeProfileName = s.optString("active_profile_name", ""),
                pendingSkills = parsePendingSkills(s.optJSONArray("pending_skills"))
            )
        }
    }

    private suspend fun apiRequest(
        method: String,
        path: String,
        body: JSONObject? = null
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        if (baseUrl.isEmpty() || authToken.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Not connected to SevensinsCode daemon"))
        }
        try {
            val reqBuilder = Request.Builder()
                .url("$baseUrl$path")
                .header("Authorization", "Bearer $authToken")
            val reqBody = body?.toString()?.toRequestBody(jsonMedia)
            when (method.uppercase()) {
                "GET" -> reqBuilder.get()
                "POST" -> reqBuilder.post(reqBody ?: "{}".toRequestBody(jsonMedia))
                "PUT" -> reqBuilder.put(reqBody ?: "{}".toRequestBody(jsonMedia))
                "DELETE" -> if (reqBody != null) reqBuilder.delete(reqBody) else reqBuilder.delete()
                else -> reqBuilder.method(method.uppercase(), reqBody)
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 401) {
                    onAuthRejected()
                    return@withContext Result.failure(IllegalStateException("Unauthorized (401)"))
                }
                val text = resp.body.string()
                val obj = try {
                    if (text.trim().startsWith("{")) JSONObject(text)
                    else JSONObject().put("raw", text)
                } catch (_: Exception) {
                    JSONObject().put("raw", text)
                }
                if (!resp.isSuccessful) {
                    val err = obj.optString("error", "HTTP ${resp.code}")
                    return@withContext Result.failure(IllegalStateException(err))
                }
                Result.success(obj)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    // ─── Chat & Sessions ────────────────────────────────────────────────────

    suspend fun refreshState(): Result<Unit> = apiRequest("GET", "/api/state").map { applySnapshot(it) }

    private fun attachmentsJson(attachments: List<AttachmentItem>): JSONArray {
        val arr = JSONArray()
        attachments.forEach { a ->
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("name", a.name)
                    .put("saved_name", a.savedName)
                    .put("path", a.path)
                    .put("mime_type", a.mimeType)
                    .put("size", a.size)
                    .put("kind", a.kind)
                    .apply {
                        if (!a.previewUrl.isNullOrBlank()) put("preview_url", a.previewUrl)
                        if (!a.modelPath.isNullOrBlank()) put("model_path", a.modelPath)
                        if (!a.modelMimeType.isNullOrBlank()) put("model_mime_type", a.modelMimeType)
                    }
            )
        }
        return arr
    }

    suspend fun sendPrompt(text: String, attachments: List<AttachmentItem> = emptyList()): Result<Unit> =
        apiRequest(
            "POST",
            "/api/prompt",
            JSONObject()
                .put("text", text)
                .put("attachments", attachmentsJson(attachments))
        ).map { Unit }

    suspend fun enqueuePrompt(
        text: String,
        steerMode: String = "steer",
        attachments: List<AttachmentItem> = emptyList()
    ): Result<Unit> =
        apiRequest(
            "POST",
            "/api/engine/queue",
            JSONObject()
                .put("text", text)
                .put("steer_mode", steerMode)
                .put("attachments", attachmentsJson(attachments))
        ).map { Unit }

    suspend fun uploadAttachment(
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        modelCopy: UploadPayload? = null
    ): Result<AttachmentItem> =
        withContext(Dispatchers.IO) {
            if (baseUrl.isEmpty() || authToken.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Not connected to SevensinsCode daemon"))
            }
            try {
                val media = (mimeType.ifBlank { "application/octet-stream" }).toMediaType()
                val bodyBuilder = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", filename, bytes.toRequestBody(media))
                if (modelCopy != null && modelCopy.bytes.isNotEmpty()) {
                    val modelMedia = modelCopy.mimeType.ifBlank { "image/jpeg" }.toMediaType()
                    bodyBuilder.addFormDataPart("model_file", modelCopy.name, modelCopy.bytes.toRequestBody(modelMedia))
                }
                val body = bodyBuilder.build()
                val req = Request.Builder()
                    .url("$baseUrl/api/uploads")
                    .header("Authorization", "Bearer $authToken")
                    .post(body)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body.string()
                    val o = JSONObject(text)
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException(o.optString("error", "Upload HTTP ${resp.code}")))
                    }
                    Result.success(parseAttachmentObject(o, fallbackName = filename, fallbackMime = mimeType, fallbackSize = bytes.size.toLong()))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun cancelTurn(): Result<Unit> = apiRequest("POST", "/api/cancel").map { Unit }

    suspend fun resolvePermission(rpcId: String, optionId: String, autoApprove: Boolean = false): Result<Unit> =
        apiRequest(
            "POST",
            "/api/permission",
            JSONObject()
                .put("rpc_id", rpcId)
                .put("option_id", optionId)
                .put("auto_approve", autoApprove)
        ).map { Unit }

    suspend fun setAutoApprove(enabled: Boolean): Result<Unit> =
        apiRequest("POST", "/api/auto-approve", JSONObject().put("enabled", enabled)).map { Unit }

    /** Shows the choice immediately and rolls it back visibly if the daemon rejects it. */
    suspend fun setConfigOption(configId: String, value: String): Result<Unit> {
        val previous = _state.value.configOptions.firstOrNull { it.id == configId }?.currentValue
        fun select(choice: String) = _state.update { state ->
            state.copy(
                configOptions = state.configOptions.map {
                    if (it.id == configId) it.copy(currentValue = choice) else it
                }
            )
        }
        select(value)
        return apiRequest(
            "POST",
            "/api/config",
            JSONObject().put("config_id", configId).put("value", value)
        ).map { obj ->
            obj.optJSONObject("state")?.let(::applySnapshot)
            Unit
        }.onFailure { error ->
            previous?.let { select(it) }
            // A system toast stays visible above the model picker sheet.
            withContext(Dispatchers.Main) {
                android.widget.Toast
                    .makeText(appContext, "Change failed: ${error.message}", android.widget.Toast.LENGTH_LONG)
                    .show()
            }
        }
    }

    suspend fun createSession(cwd: String? = null): Result<String> {
        val body = JSONObject().apply { if (!cwd.isNullOrBlank()) put("cwd", cwd) }
        return apiRequest("POST", "/api/sessions/new", body).map { it.optString("session_id", "") }
    }

    suspend fun loadSession(sessionId: String, cwd: String? = null): Result<Unit> {
        val body = JSONObject().put("session_id", sessionId).apply {
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        }
        return apiRequest("POST", "/api/sessions/load", body).map { Unit }
    }

    suspend fun forkSession(): Result<String> =
        apiRequest("POST", "/api/sessions/fork").map { it.optString("session_id", "") }

    suspend fun renameSession(sessionId: String, newTitle: String): Result<Unit> =
        apiRequest(
            "POST",
            "/api/sessions/rename",
            JSONObject().put("session_id", sessionId).put("new_title", newTitle)
        ).map { Unit }

    suspend fun deleteSession(sessionId: String): Result<Unit> =
        apiRequest("POST", "/api/sessions/delete", JSONObject().put("session_id", sessionId)).map { Unit }

    // ─── Providers ──────────────────────────────────────────────────────────

    suspend fun getProviders(): Result<Pair<List<CustomProvider>, List<String>>> =
        apiRequest("GET", "/api/providers").map { obj ->
            val list = parseProviders(obj.optJSONArray("providers"))
            val fb = parseStringArray(obj.optJSONArray("fallback_models"))
            list to fb
        }

    suspend fun upsertProvider(
        id: String?,
        name: String,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        extraApiKeys: List<String>?,
        models: List<String>,
        defaultModel: String,
        headers: List<ProviderCustomHeader> = emptyList(),
        enabled: Boolean = true,
        setActive: Boolean = false
    ): Result<List<CustomProvider>> {
        val headersObj = JSONObject()
        val disabledHeaders = JSONArray()
        headers.forEach { h ->
            val n = h.name.trim()
            val v = h.value.trim()
            if (n.isNotEmpty() && v.isNotEmpty()) {
                headersObj.put(n, v)
                if (!h.enabled) disabledHeaders.put(n)
            }
        }
        val body = JSONObject()
            .put("name", name)
            .put("api_mode", apiMode.wireName)
            .put("base_url", baseUrl)
            .put("api_key", apiKey)
            .put("headers", headersObj)
            .put("disabled_headers", disabledHeaders)
            .put("models", JSONArray(models))
            .put("default_model", defaultModel)
            .put("enabled", enabled)
            .put("set_active", setActive)
        if (!id.isNullOrBlank()) body.put("id", id)
        if (extraApiKeys != null) body.put("extra_api_keys", JSONArray(extraApiKeys))
        return apiRequest("POST", "/api/providers", body).map { parseProviders(it.optJSONArray("providers")) }
    }

    suspend fun deleteProvider(id: String): Result<List<CustomProvider>> =
        apiRequest("DELETE", "/api/providers/${enc(id)}").map { parseProviders(it.optJSONArray("providers")) }

    suspend fun testProvider(id: String): Result<ProviderTestResult> =
        apiRequest("POST", "/api/providers/${enc(id)}/test").map { parseProviderTest(it) }

    suspend fun discoverModels(
        id: String?,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        headers: List<ProviderCustomHeader> = emptyList()
    ): Result<ProviderTestResult> {
        val headersObj = JSONObject()
        headers.filter { it.enabled && it.name.isNotBlank() && it.value.isNotBlank() }
            .forEach { headersObj.put(it.name.trim(), it.value.trim()) }
        val body = JSONObject()
            .put("api_mode", apiMode.wireName)
            .put("base_url", baseUrl)
            .put("api_key", apiKey)
            .put("headers", headersObj)
        if (!id.isNullOrBlank()) body.put("id", id)
        return apiRequest("POST", "/api/providers/discover", body).map { parseProviderTest(it) }
    }

    // ─── OpenCode Infinite Plugin ───────────────────────────────────────────

    suspend fun getInfiniteOverview(checkUpdates: Boolean = false): Result<InfiniteOverviewData> {
        val q = if (checkUpdates) "?check_updates=1" else ""
        return apiRequest("GET", "/api/infinite/overview$q").map(::parseInfiniteOverview)
    }

    suspend fun runInfiniteAction(action: String): Result<Unit> =
        apiRequest("POST", "/api/infinite/action", JSONObject().put("action", action)).map { Unit }

    suspend fun startInfiniteSidecar(): Result<InfiniteOverviewData> =
        apiRequest("POST", "/api/infinite/start").map { parseInfiniteOverview(it.optJSONObject("overview") ?: it) }

    suspend fun stopInfiniteSidecar(): Result<InfiniteOverviewData> =
        apiRequest("POST", "/api/infinite/stop").map { parseInfiniteOverview(it.optJSONObject("overview") ?: it) }

    suspend fun setInfiniteMode(mode: String): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/mode", JSONObject().put("mode", mode))

    suspend fun infiniteNewIp(): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/new-ip")

    suspend fun infiniteCheckIp(): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/check-ip")

    suspend fun infiniteClearBurned(): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/clear-burned")

    suspend fun infiniteCancel(): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/cancel")

    suspend fun infiniteAutoConnect(): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/auto-connect")

    suspend fun saveInfiniteOptions(opts: InfiniteOptionsData): Result<JSONObject> {
        val body = JSONObject()
            .put("auto", opts.auto)
            .put("rotateForever", opts.rotateForever)
            .put("autoResumeGoal", opts.autoResumeGoal)
            .put("warpStable", opts.warpStable)
            .put("failClosed", opts.failClosed)
            .put("chainProxiesViaWarp", opts.chainProxiesViaWarp)
            .put("attempts", opts.attempts)
            .put("country", opts.country)
            .put("custom", opts.custom)
            .put("rotateUrl", opts.rotateUrl)
            .put("socks", opts.socks)
        return apiRequest("POST", "/api/infinite/options", body)
    }

    suspend fun resetInfiniteDefaults(): Result<JSONObject> =
        apiRequest("POST", "/api/infinite/defaults")

    suspend fun infiniteFetchProxyList(url: String): Result<String> =
        apiRequest("POST", "/api/infinite/proxy/fetch-list", JSONObject().put("url", url)).map {
            it.optString("text").ifBlank { it.optString("proxies", it.optString("raw", "")) }
        }

    suspend fun getInfiniteDiagnostics(): Result<String> =
        apiRequest("GET", "/api/infinite/diagnostics").map {
            it.optString("result").ifBlank {
                it.optString("text", it.optString("diagnostics", it.toString(2)))
            }
        }

    suspend fun refreshInfiniteModels(): Result<List<String>> =
        apiRequest("POST", "/api/infinite/refresh-models").map { parseStringArray(it.optJSONArray("models")) }

    // ─── Agy Account (Standalone agy binary + OAuth, Vault & Usage Quota) ──

    suspend fun getAgyOverview(checkUpdates: Boolean = false): Result<AgyOverviewData> =
        apiRequest("GET", "/api/agy/overview?check_updates=${if (checkUpdates) "1" else "0"}").map(::parseAgyOverview)

    suspend fun runAgyBinaryAction(action: String): Result<Unit> =
        apiRequest("POST", "/api/agy/binary/action", JSONObject().put("action", action)).map { Unit }

    suspend fun switchAgyAccount(profileId: String): Result<AgyOverviewData> =
        apiRequest("POST", "/api/agy/switch", JSONObject().put("profile_id", profileId)).map {
            parseAgyOverview(it.optJSONObject("overview") ?: it)
        }

    suspend fun logoutAgyAccount(profileId: String): Result<AgyOverviewData> =
        apiRequest("POST", "/api/agy/logout/${enc(profileId)}").map {
            parseAgyOverview(it.optJSONObject("overview") ?: it)
        }

    suspend fun getAgyUsage(profileId: String? = null): Result<AgyQuotaData> {
        val q = if (!profileId.isNullOrBlank()) "?profile_id=${enc(profileId)}" else ""
        return apiRequest("GET", "/api/agy/usage$q").map(::parseAgyQuota)
    }

    suspend fun getAgyOAuthState(): Result<AgyOAuthStateData> =
        apiRequest("GET", "/api/agy/oauth").map(::parseAgyOAuth)

    suspend fun startAgyOAuth(): Result<AgyOAuthStateData> =
        apiRequest("POST", "/api/agy/oauth/start").map(::parseAgyOAuth)

    suspend fun submitAgyOAuthCode(code: String): Result<Unit> =
        apiRequest("POST", "/api/agy/oauth/code", JSONObject().put("code", code)).map { Unit }

    suspend fun cancelAgyOAuth(): Result<Unit> =
        apiRequest("POST", "/api/agy/oauth/cancel").map { Unit }

    suspend fun exportAgyVaultZip(): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (baseUrl.isEmpty() || authToken.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Not connected"))
        }
        try {
            val req = Request.Builder()
                .url("$baseUrl/api/agy/vault/export")
                .header("Authorization", "Bearer $authToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val txt = resp.body.string()
                    val msg = runCatching { JSONObject(txt).optString("error", "Export HTTP ${resp.code}") }
                        .getOrDefault("Export HTTP ${resp.code}")
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                Result.success(resp.body.bytes())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importAgyVaultZip(bytes: ByteArray): Result<Pair<Int, AgyOverviewData>> = withContext(Dispatchers.IO) {
        if (baseUrl.isEmpty() || authToken.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Not connected"))
        }
        try {
            val req = Request.Builder()
                .url("$baseUrl/api/agy/vault/import")
                .header("Authorization", "Bearer $authToken")
                .post(bytes.toRequestBody("application/zip".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val txt = resp.body.string()
                val obj = runCatching { JSONObject(txt) }.getOrElse { JSONObject() }
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException(obj.optString("error", "Restore HTTP ${resp.code}")))
                }
                val count = obj.optInt("imported_count", 0)
                val overview = parseAgyOverview(obj.optJSONObject("overview") ?: JSONObject())
                Result.success(count to overview)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setFallbackModels(models: List<String>): Result<List<String>> =
        apiRequest(
            "PUT",
            "/api/providers/fallback",
            JSONObject().put("fallback_models", JSONArray(models))
        ).map { parseStringArray(it.optJSONArray("fallback_models")) }

    // ─── Native Engine: Goals, Context, Checkpoints, Memories ──────────────

    suspend fun startGoal(
        objective: String,
        verifyCommand: String,
        maxTurns: Int,
        maxMinutes: Int,
        keepImproving: Boolean
    ): Result<GoalSummaryData?> = apiRequest(
        "POST",
        "/api/engine/goal/start",
        JSONObject()
            .put("objective", objective)
            .put("verify_command", verifyCommand)
            .put("max_turns", maxTurns)
            .put("max_minutes", maxMinutes)
            .put("keep_improving", keepImproving)
    ).map { it.optJSONObject("goal")?.let(::parseGoal) }

    suspend fun stopGoal(): Result<Unit> = apiRequest("POST", "/api/engine/goal/stop").map { Unit }

    suspend fun resumeGoal(): Result<GoalSummaryData?> =
        apiRequest("POST", "/api/engine/goal/resume").map { it.optJSONObject("goal")?.let(::parseGoal) }

    suspend fun getSessionContext(sessionId: String? = null): Result<EngineContextData> {
        val q = if (!sessionId.isNullOrBlank()) "?session_id=${enc(sessionId)}" else ""
        return apiRequest("GET", "/api/engine/session/context$q").map { o ->
            EngineContextData(
                sessionId = o.optString("session_id", ""),
                summary = o.optString("summary", ""),
                pinnedInstructions = o.optString("pinned_instructions", ""),
                autoCompactTokens = if (o.isNull("auto_compact_tokens")) null else o.optLong("auto_compact_tokens"),
                checkpointsCount = o.optInt("checkpoints_count", 0),
                queueCount = o.optInt("queue_count", 0)
            )
        }
    }

    suspend fun updateSessionContext(
        summary: String,
        pinnedInstructions: String,
        autoCompactTokens: Long? = null
    ): Result<Unit> {
        val body = JSONObject()
            .put("summary", summary)
            .put("pinned_instructions", pinnedInstructions)
        if (autoCompactTokens != null) body.put("auto_compact_tokens", autoCompactTokens)
        return apiRequest("PUT", "/api/engine/session/context", body).map { Unit }
    }

    suspend fun listCheckpoints(sessionId: String? = null): Result<List<FileCheckpointData>> {
        val q = if (!sessionId.isNullOrBlank()) "?session_id=${enc(sessionId)}" else ""
        return apiRequest("GET", "/api/engine/checkpoints$q").map { obj ->
            val arr = obj.optJSONArray("checkpoints") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        FileCheckpointData(
                            id = o.optString("id", ""),
                            filePath = o.optString("file_path", ""),
                            existedBefore = o.optBoolean("existed_before", true),
                            addedLines = o.optInt("added_lines", 0),
                            deletedLines = o.optInt("deleted_lines", 0),
                            createdAt = o.optLong("created_at", 0L)
                        )
                    )
                }
            }
        }
    }

    suspend fun rewindCheckpoint(id: String): Result<String> =
        apiRequest("POST", "/api/engine/checkpoints/${enc(id)}/rewind").map { it.optString("message", "Rewound") }

    suspend fun listStructuredMemories(cwd: String? = null): Result<List<StructuredMemoryData>> {
        val q = if (!cwd.isNullOrBlank()) "?cwd=${enc(cwd)}" else ""
        return apiRequest("GET", "/api/engine/memories$q").map { obj ->
            val arr = obj.optJSONArray("memories") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        StructuredMemoryData(
                            id = o.optString("id", ""),
                            folder = o.optString("folder", "Fact"),
                            scope = o.optString("scope", "global"),
                            projectCwd = o.optString("project_cwd", ""),
                            content = o.optString("content", ""),
                            triggers = parseStringArray(o.optJSONArray("triggers")),
                            pinned = o.optBoolean("pinned", false)
                        )
                    )
                }
            }
        }
    }

    suspend fun upsertStructuredMemory(
        id: String?,
        folder: String,
        scope: String,
        projectCwd: String,
        content: String,
        triggers: List<String>,
        pinned: Boolean
    ): Result<Unit> {
        val body = JSONObject()
            .put("folder", folder)
            .put("scope", scope)
            .put("project_cwd", projectCwd)
            .put("content", content)
            .put("triggers", JSONArray(triggers))
            .put("pinned", pinned)
        if (!id.isNullOrBlank()) body.put("id", id)
        return apiRequest("POST", "/api/engine/memories", body).map { Unit }
    }

    suspend fun deleteStructuredMemory(id: String): Result<Unit> =
        apiRequest("DELETE", "/api/engine/memories/${enc(id)}").map { Unit }

    // ─── Bot, Automations, Search, Debug ────────────────────────────────────

    suspend fun getTelegramConfig(): Result<TelegramConfigData> =
        apiRequest("GET", "/api/engine/telegram").map { parseTelegram(it.optJSONObject("telegram")) }

    suspend fun updateTelegramConfig(
        enabled: Boolean,
        botToken: String,
        allowedChatIds: List<Long>,
        defaultCwd: String
    ): Result<TelegramConfigData> = apiRequest(
        "PUT",
        "/api/engine/telegram",
        JSONObject()
            .put("enabled", enabled)
            .put("bot_token", botToken)
            .put("allowed_chat_ids", JSONArray(allowedChatIds))
            .put("default_cwd", defaultCwd)
    ).map { parseTelegram(it.optJSONObject("telegram")) }

    suspend fun getSearchConfig(): Result<SearchConfigData> =
        apiRequest("GET", "/api/engine/search-config").map { parseSearchConfig(it.optJSONObject("providers")) }

    suspend fun updateSearchConfig(
        exa: String?,
        tavily: String?,
        brave: String?,
        serper: String?,
        jina: String?
    ): Result<SearchConfigData> {
        val body = JSONObject()
        if (exa != null) body.put("exa_key", exa)
        if (tavily != null) body.put("tavily_key", tavily)
        if (brave != null) body.put("brave_key", brave)
        if (serper != null) body.put("serper_key", serper)
        if (jina != null) body.put("jina_key", jina)
        return apiRequest("PUT", "/api/engine/search-config", body).map {
            parseSearchConfig(it.optJSONObject("providers"))
        }
    }

    suspend fun listAutomations(): Result<List<AutomationItemData>> =
        apiRequest("GET", "/api/engine/automations").map { obj ->
            val arr = obj.optJSONArray("automations") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        AutomationItemData(
                            id = o.optString("id", ""),
                            name = o.optString("name", ""),
                            prompt = o.optString("prompt", ""),
                            cwd = o.optString("cwd", ""),
                            scheduleKind = o.optString("schedule_kind", "daily"),
                            scheduleValue = o.optString("schedule_value", ""),
                            quietStartHour = if (o.isNull("quiet_start_hour")) null else o.optInt("quiet_start_hour"),
                            quietEndHour = if (o.isNull("quiet_end_hour")) null else o.optInt("quiet_end_hour"),
                            enabled = o.optBoolean("enabled", true),
                            runCount = o.optInt("run_count", 0),
                            lastStatus = o.optString("last_status", "scheduled"),
                            lastOutput = o.optString("last_output", "")
                        )
                    )
                }
            }
        }

    suspend fun createAutomation(
        name: String,
        prompt: String,
        cwd: String,
        scheduleKind: String,
        scheduleValue: String,
        quietStartHour: Int? = null,
        quietEndHour: Int? = null
    ): Result<Unit> {
        val body = JSONObject()
            .put("name", name)
            .put("prompt", prompt)
            .put("cwd", cwd)
            .put("schedule_kind", scheduleKind)
            .put("schedule_value", scheduleValue)
        if (quietStartHour != null) body.put("quiet_start_hour", quietStartHour)
        if (quietEndHour != null) body.put("quiet_end_hour", quietEndHour)
        return apiRequest("POST", "/api/engine/automations", body).map { Unit }
    }

    suspend fun toggleAutomation(id: String, enabled: Boolean): Result<Unit> =
        apiRequest("POST", "/api/engine/automations/${enc(id)}/toggle", JSONObject().put("enabled", enabled)).map { Unit }

    suspend fun deleteAutomation(id: String): Result<Unit> =
        apiRequest("DELETE", "/api/engine/automations/${enc(id)}").map { Unit }

    suspend fun getRequestLog(): Result<List<RequestLogItemData>> =
        apiRequest("GET", "/api/engine/request-log").map { obj ->
            val arr = obj.optJSONArray("requests") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        RequestLogItemData(
                            sessionId = o.optString("session_id", ""),
                            providerId = o.optString("provider_id", ""),
                            modelId = o.optString("model_id", ""),
                            inputTokens = o.optLong("input_tokens", 0L),
                            outputTokens = o.optLong("output_tokens", 0L),
                            cacheReadTokens = o.optLong("cache_read_tokens", 0L),
                            durationMs = o.optLong("duration_ms", 0L),
                            firstTokenMs = o.optLong("first_token_ms", 0L),
                            status = o.optString("status", ""),
                            createdAt = o.optLong("created_at", 0L)
                        )
                    )
                }
            }
        }

    suspend fun getDeviceBridgeStatus(): Result<DeviceBridgeStatusData> =
        apiRequest("GET", "/api/engine/device/status").map { o ->
            DeviceBridgeStatusData(
                connected = o.optBoolean("connected", false),
                connectedClients = o.optInt("connected_clients", 0)
            )
        }

    suspend fun getUsageStats(sessionId: String? = null): Result<UsageStatsBundle> {
        val q = if (!sessionId.isNullOrBlank()) "?session_id=${enc(sessionId)}" else ""
        return apiRequest("GET", "/api/engine/usage$q").map { o ->
            fun parseOne(j: JSONObject?): UsageSummaryData {
                if (j == null) return UsageSummaryData()
                return UsageSummaryData(
                    turns = j.optLong("turns", 0L),
                    inputTokens = j.optLong("input_tokens", 0L),
                    outputTokens = j.optLong("output_tokens", 0L),
                    cacheReadTokens = j.optLong("cache_read_tokens", 0L),
                    totalDurationMs = j.optLong("total_duration_ms", 0L),
                    avgFirstTokenMs = j.optLong("avg_first_token_ms", 0L),
                    avgTokensPerSec = j.optDouble("avg_tokens_per_sec", 0.0)
                )
            }
            UsageStatsBundle(
                session = parseOne(o.optJSONObject("session")),
                lifetime = parseOne(o.optJSONObject("lifetime"))
            )
        }
    }

    suspend fun getRepoMap(cwd: String? = null): Result<RepoMapData> {
        val q = if (!cwd.isNullOrBlank()) "?cwd=${enc(cwd)}" else ""
        return apiRequest("GET", "/api/engine/repo-map$q").map { o ->
            RepoMapData(
                cwd = o.optString("cwd", ""),
                repoMap = o.optString("repo_map", "")
            )
        }
    }

    suspend fun getHooks(cwd: String? = null): Result<List<HookItemData>> {
        val q = if (!cwd.isNullOrBlank()) "?cwd=${enc(cwd)}" else ""
        return apiRequest("GET", "/api/engine/hooks$q").map { o ->
            val arr = o.optJSONArray("hooks") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    add(
                        HookItemData(
                            event = h.optString("event", ""),
                            matcher = h.optString("matcher", ""),
                            command = h.optString("command", ""),
                            source = h.optString("source", "")
                        )
                    )
                }
            }
        }
    }

    suspend fun getContextBreakdown(sessionId: String? = null): Result<ContextBreakdownData> {
        val q = if (!sessionId.isNullOrBlank()) "?session_id=${enc(sessionId)}" else ""
        return apiRequest("GET", "/api/engine/context-breakdown$q").map { o ->
            val slicesArr = o.optJSONArray("slices")
            val slices = buildList {
                if (slicesArr != null) {
                    for (i in 0 until slicesArr.length()) {
                        val s = slicesArr.optJSONObject(i) ?: continue
                        add(ContextSliceData(label = s.optString("label", ""), tokens = s.optLong("tokens", 0L)))
                    }
                }
            }
            ContextBreakdownData(
                used = o.optLong("used", 0L),
                limit = o.optLong("limit", 200_000L),
                slices = slices,
                hints = parseStringArray(o.optJSONArray("hints"))
            )
        }
    }

    suspend fun getEnvDoctor(checkUpdates: Boolean = false): Result<EnvDoctorData> {
        val q = if (checkUpdates) "?check_updates=true" else ""
        return apiRequest("GET", "/api/engine/env-doctor$q").map { o ->
            val arr = o.optJSONArray("tools")
            val tools = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        val name = t.optString("name", "")
                        add(
                            EnvToolCheck(
                                id = t.optString("id", name),
                                name = name,
                                description = t.optString("description", ""),
                                pkgManager = t.optString("pkg_manager", "apt"),
                                packageName = t.optString("package_name", name),
                                recommended = t.optBoolean("recommended", false),
                                installed = t.optBoolean("installed", false),
                                path = t.optString("path", ""),
                                installedVersion = t.optString("installed_version", ""),
                                candidateVersion = t.optString("candidate_version", ""),
                                hasUpdate = t.optBoolean("has_update", false)
                            )
                        )
                    }
                }
            }
            EnvDoctorData(
                container = o.optString("container", ""),
                os = o.optString("os", ""),
                arch = o.optString("arch", ""),
                checkedUpdates = o.optBoolean("checked_updates", checkUpdates),
                tools = tools
            )
        }
    }

    suspend fun runEnvToolAction(toolId: String, action: String): Result<EnvToolJobData> =
        apiRequest(
            "POST",
            "/api/engine/env-tools/action",
            JSONObject().put("tool_id", toolId).put("action", action)
        ).map { o -> parseToolJob(o.optJSONObject("job") ?: JSONObject()) }

    suspend fun getEnvToolJobs(): Result<List<EnvToolJobData>> =
        apiRequest("GET", "/api/engine/env-tools/jobs").map { o ->
            val arr = o.optJSONArray("jobs") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val j = arr.optJSONObject(i) ?: continue
                    add(parseToolJob(j))
                }
            }
        }

    private fun parseToolJob(o: JSONObject): EnvToolJobData = EnvToolJobData(
        toolId = o.optString("tool_id", ""),
        action = o.optString("action", ""),
        status = o.optString("status", ""),
        phase = o.optString("phase", ""),
        progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
        log = o.optString("log", ""),
        error = o.optNullableString("error")
    )

    suspend fun improvePrompt(prompt: String, mode: String): Result<String> =
        apiRequest(
            "POST",
            "/api/engine/improve-prompt",
            JSONObject().put("prompt", prompt).put("mode", mode)
        ).map { o -> o.optString("improved", prompt) }

    suspend fun getConfigFile(target: String): Result<ConfigFileData> =
        apiRequest("GET", "/api/engine/config-file?target=${enc(target)}").map { o ->
            ConfigFileData(
                target = o.optString("target", target),
                path = o.optString("path", ""),
                exists = o.optBoolean("exists", false),
                content = o.optString("content", "")
            )
        }

    suspend fun saveConfigFile(target: String, content: String): Result<String> =
        apiRequest(
            "PUT",
            "/api/engine/config-file",
            JSONObject().put("target", target).put("content", content)
        ).map { o -> o.optString("path", target) }

    suspend fun deleteConfigFile(target: String): Result<String> =
        apiRequest("DELETE", "/api/engine/config-file?target=${enc(target)}").map { o -> o.optString("path", target) }

    suspend fun execWorkspaceCommand(cwd: String?, command: String, timeoutSecs: Long = 180L): Result<WorkspaceExecResult> {
        val body = JSONObject().put("command", command).put("timeout_secs", timeoutSecs)
        if (!cwd.isNullOrBlank()) body.put("cwd", cwd)
        return apiRequest("POST", "/api/workspace/exec", body).map { o ->
            WorkspaceExecResult(
                ok = o.optBoolean("ok", false),
                exitCode = o.optInt("exit_code", -1),
                cwd = o.optString("cwd", cwd.orEmpty()),
                stdout = o.optString("stdout", ""),
                stderr = o.optString("stderr", ""),
                durationMs = o.optLong("duration_ms", 0L)
            )
        }
    }

    // ─── Workspace FS, Git & Ecosystem ──────────────────────────────────────

    suspend fun listDir(path: String? = null, showHidden: Boolean = false): Result<DirListingData> {
        val params = buildList {
            if (!path.isNullOrBlank()) add("path=${enc(path)}")
            if (showHidden) add("show_hidden=true")
        }.joinToString("&")
        val suffix = if (params.isNotEmpty()) "?$params" else ""
        return apiRequest("GET", "/api/dirs$suffix").map { o ->
            DirListingData(
                current = o.optString("current", ""),
                parent = o.optNullableString("parent"),
                entries = parseDirEntries(o.optJSONArray("entries")),
                quickPaths = parseDirEntries(o.optJSONArray("quick_paths"))
            )
        }
    }

    suspend fun previewFile(path: String): Result<FilePreviewData> =
        apiRequest("GET", "/api/fs/preview?path=${enc(path)}").map { o ->
            FilePreviewData(
                path = o.optString("path", path),
                name = o.optString("name", path.substringAfterLast('/')),
                kind = o.optString("kind", "text"),
                mimeType = o.optString("mime_type", "text/plain"),
                size = o.optLong("size", 0L),
                truncated = o.optBoolean("truncated", false),
                content = o.optString("content", ""),
                error = o.optNullableString("error")
            )
        }

    suspend fun saveFile(path: String, content: String): Result<Unit> =
        apiRequest("PUT", "/api/fs/file", JSONObject().put("path", path).put("content", content)).map { Unit }

    suspend fun createFile(parent: String, name: String, content: String = ""): Result<String> =
        apiRequest(
            "POST",
            "/api/fs/file",
            JSONObject().put("parent", parent).put("name", name).put("content", content)
        ).map { it.optString("path", "") }

    suspend fun createDir(parent: String, name: String): Result<String> =
        apiRequest("POST", "/api/fs/mkdir", JSONObject().put("parent", parent).put("name", name))
            .map { it.optString("path", "") }

    suspend fun renameFs(path: String, newName: String): Result<String> =
        apiRequest("POST", "/api/fs/rename", JSONObject().put("path", path).put("new_name", newName))
            .map { it.optString("path", "") }

    suspend fun deleteFs(path: String): Result<Unit> =
        apiRequest("POST", "/api/fs/delete", JSONObject().put("path", path)).map { Unit }

    suspend fun getGitStatus(root: String? = null): Result<GitStatusData> {
        val q = if (!root.isNullOrBlank()) "?root=${enc(root)}" else ""
        return apiRequest("GET", "/api/git/status$q").map { o ->
            val arr = o.optJSONArray("files")
            val files = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val f = arr.optJSONObject(i) ?: continue
                        add(
                            GitFileChange(
                                path = f.optString("path", ""),
                                status = f.optString("status", ""),
                                added = f.optInt("added", 0),
                                deleted = f.optInt("deleted", 0)
                            )
                        )
                    }
                }
            }
            GitStatusData(
                isGit = o.optBoolean("is_git", false),
                root = o.optString("root", ""),
                branch = o.optString("branch", ""),
                files = files
            )
        }
    }

    suspend fun getGitDiff(root: String?, path: String): Result<GitDiffData> {
        val params = buildList {
            if (!root.isNullOrBlank()) add("root=${enc(root)}")
            add("path=${enc(path)}")
        }.joinToString("&")
        return apiRequest("GET", "/api/git/diff?$params").map { o ->
            GitDiffData(
                path = o.optString("path", path),
                diff = o.optString("diff", ""),
                truncated = o.optBoolean("truncated", false)
            )
        }
    }

    suspend fun getGitLog(root: String? = null): Result<List<GitCommitItem>> {
        val q = if (!root.isNullOrBlank()) "?root=${enc(root)}" else ""
        return apiRequest("GET", "/api/git/log$q").map { o ->
            val arr = o.optJSONArray("commits") ?: return@map emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    add(
                        GitCommitItem(
                            hash = c.optString("hash", ""),
                            author = c.optString("author", ""),
                            relativeTime = c.optString("relative_time", ""),
                            subject = c.optString("subject", "")
                        )
                    )
                }
            }
        }
    }

    suspend fun gitCommit(root: String?, message: String, stageAll: Boolean = true): Result<String> {
        val body = JSONObject().put("message", message).put("stage_all", stageAll)
        if (!root.isNullOrBlank()) body.put("root", root)
        return apiRequest("POST", "/api/git/commit", body).map { it.optString("output", "Committed") }
    }

    suspend fun gitPush(root: String?, remote: String = "", branch: String = ""): Result<String> {
        val body = JSONObject()
        if (!root.isNullOrBlank()) body.put("root", root)
        if (remote.isNotBlank()) body.put("remote", remote)
        if (branch.isNotBlank()) body.put("branch", branch)
        return apiRequest("POST", "/api/git/push", body).map { it.optString("output", "Pushed") }
    }

    suspend fun gitPull(root: String?): Result<String> {
        val body = JSONObject()
        if (!root.isNullOrBlank()) body.put("root", root)
        return apiRequest("POST", "/api/git/pull", body).map { it.optString("output", "Pulled") }
    }

    suspend fun listSshHosts(): Result<List<SshHostData>> =
        apiRequest("GET", "/api/workspace/ssh").map { parseSshHosts(it.optJSONArray("hosts")) }

    suspend fun upsertSshHost(
        id: String?,
        name: String,
        host: String,
        port: Int,
        user: String,
        remotePath: String,
        identityFile: String
    ): Result<List<SshHostData>> {
        val body = JSONObject()
            .put("name", name)
            .put("host", host)
            .put("port", port)
            .put("user", user)
            .put("remote_path", remotePath)
            .put("identity_file", identityFile)
        if (!id.isNullOrBlank()) body.put("id", id)
        return apiRequest("POST", "/api/workspace/ssh", body).map { parseSshHosts(it.optJSONArray("hosts")) }
    }

    suspend fun deleteSshHost(id: String): Result<List<SshHostData>> =
        apiRequest("DELETE", "/api/workspace/ssh/${enc(id)}").map { parseSshHosts(it.optJSONArray("hosts")) }

    suspend fun testSshHost(id: String): Result<Pair<Boolean, String>> =
        apiRequest("POST", "/api/workspace/ssh/${enc(id)}/test").map { o ->
            o.optBoolean("ok", false) to o.optString("message", "")
        }

    private fun parseSshHosts(arr: JSONArray?): List<SshHostData> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    SshHostData(
                        id = o.optString("id", ""),
                        name = o.optString("name", ""),
                        host = o.optString("host", ""),
                        port = o.optInt("port", 22),
                        user = o.optString("user", ""),
                        remotePath = o.optString("remote_path", ""),
                        identityFile = o.optString("identity_file", "")
                    )
                )
            }
        }
    }

    suspend fun getEcosystemOverview(): Result<EcosystemOverviewData> =
        apiRequest("GET", "/api/ecosystem/overview").map(::parseEcosystem)

    suspend fun upsertMcpServer(
        name: String,
        transport: String,
        command: String,
        args: List<String>,
        url: String
    ): Result<EcosystemOverviewData> = apiRequest(
        "POST",
        "/api/ecosystem/mcp",
        JSONObject()
            .put("name", name)
            .put("transport", transport)
            .put("command", command)
            .put("args", JSONArray(args))
            .put("url", url)
            .put("enabled", true)
    ).map(::parseEcosystem)

    suspend fun deleteMcpServer(name: String): Result<EcosystemOverviewData> =
        apiRequest("DELETE", "/api/ecosystem/mcp?name=${enc(name)}").map(::parseEcosystem)

    suspend fun reloadMcpTools(): Result<Unit> = apiRequest("POST", "/api/engine/mcp/reload").map { Unit }

    // ─── Agent Profiles (SOUL.md, AGENTS.md, Memory & Self-Learned Skills) ──

    suspend fun getProfilesOverview(): Result<ProfilesOverviewData> =
        apiRequest("GET", "/api/profiles").map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }

    suspend fun getProfileDetail(id: String): Result<AgentProfileDetail> =
        apiRequest("GET", "/api/profiles/${enc(id)}").map { parseProfileDetail(it.optJSONObject("profile") ?: it) }

    suspend fun createProfile(name: String, description: String, autoLearnSkills: Boolean): Result<ProfilesOverviewData> =
        apiRequest(
            "POST",
            "/api/profiles",
            JSONObject()
                .put("name", name)
                .put("description", description)
                .put("auto_learn_skills", autoLearnSkills)
        ).map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }

    suspend fun updateProfileMeta(
        id: String,
        name: String?,
        description: String?,
        autoLearnSkills: Boolean?
    ): Result<ProfilesOverviewData> {
        val body = JSONObject()
        if (name != null) body.put("name", name)
        if (description != null) body.put("description", description)
        if (autoLearnSkills != null) body.put("auto_learn_skills", autoLearnSkills)
        return apiRequest("PUT", "/api/profiles/${enc(id)}", body)
            .map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }
    }

    suspend fun activateProfile(id: String): Result<ProfilesOverviewData> =
        apiRequest("POST", "/api/profiles/${enc(id)}/activate")
            .map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }

    suspend fun deleteProfile(id: String): Result<ProfilesOverviewData> =
        apiRequest("DELETE", "/api/profiles/${enc(id)}")
            .map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }

    suspend fun saveProfileFile(id: String, target: String, content: String): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> =
        apiRequest(
            "PUT",
            "/api/profiles/${enc(id)}/file",
            JSONObject().put("target", target).put("content", content)
        ).map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }

    suspend fun addProfileMemory(id: String, content: String): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> =
        apiRequest(
            "POST",
            "/api/profiles/${enc(id)}/memories",
            JSONObject().put("content", content)
        ).map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }

    suspend fun updateProfileMemory(
        id: String,
        memId: String,
        content: String? = null,
        enabled: Boolean? = null
    ): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> {
        val body = JSONObject()
        if (content != null) body.put("content", content)
        if (enabled != null) body.put("enabled", enabled)
        return apiRequest("PUT", "/api/profiles/${enc(id)}/memories/${enc(memId)}", body).map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }
    }

    suspend fun deleteProfileMemory(id: String, memId: String): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> =
        apiRequest("DELETE", "/api/profiles/${enc(id)}/memories/${enc(memId)}").map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }

    suspend fun upsertProfileSkill(
        id: String,
        slug: String?,
        name: String,
        description: String,
        content: String,
        enabled: Boolean? = null
    ): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> {
        val body = JSONObject()
            .put("name", name)
            .put("description", description)
            .put("content", content)
        if (!slug.isNullOrBlank()) body.put("slug", slug)
        if (enabled != null) body.put("enabled", enabled)
        return apiRequest("POST", "/api/profiles/${enc(id)}/skills", body).map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }
    }

    suspend fun toggleProfileSkill(
        id: String,
        slug: String,
        enabled: Boolean
    ): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> =
        apiRequest(
            "PUT",
            "/api/profiles/${enc(id)}/skills/${enc(slug)}",
            JSONObject().put("enabled", enabled)
        ).map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }

    suspend fun deleteProfileSkill(id: String, slug: String): Result<Pair<AgentProfileDetail, ProfilesOverviewData>> =
        apiRequest("DELETE", "/api/profiles/${enc(id)}/skills/${enc(slug)}").map { o ->
            parseProfileDetail(o.optJSONObject("profile") ?: JSONObject()) to
                parseProfilesOverview(o.optJSONObject("overview") ?: JSONObject())
        }

    suspend fun approvePendingSkill(proposalId: String): Result<ProfilesOverviewData> =
        apiRequest("POST", "/api/profiles/skills/pending/${enc(proposalId)}/approve")
            .map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }

    suspend fun dismissPendingSkill(proposalId: String): Result<ProfilesOverviewData> =
        apiRequest("POST", "/api/profiles/skills/pending/${enc(proposalId)}/dismiss")
            .map { parseProfilesOverview(it.optJSONObject("overview") ?: it) }

    // ─── Linux PTY Terminal ─────────────────────────────────────────────────

    suspend fun startTerminal(cwd: String? = null, cols: Int = 80, rows: Int = 28): Result<TerminalSnapshotData> {
        val body = JSONObject().put("cols", cols).put("rows", rows)
        if (!cwd.isNullOrBlank()) body.put("cwd", cwd)
        return apiRequest("POST", "/api/terminal/start", body).map(::parseTerminal)
    }

    suspend fun getTerminalState(): Result<TerminalSnapshotData> =
        apiRequest("GET", "/api/terminal/state").map(::parseTerminal)

    suspend fun sendTerminalInput(data: String): Result<TerminalSnapshotData> =
        apiRequest("POST", "/api/terminal/input", JSONObject().put("data", data)).map(::parseTerminal)

    suspend fun resizeTerminal(cols: Int, rows: Int): Result<Unit> =
        apiRequest("POST", "/api/terminal/resize", JSONObject().put("cols", cols).put("rows", rows)).map { Unit }

    suspend fun stopTerminal(): Result<Unit> = apiRequest("POST", "/api/terminal/stop").map { Unit }

    // ─── JSON Parsers ───────────────────────────────────────────────────────

    private fun parseAttachmentObject(
        o: JSONObject,
        fallbackName: String = "attachment",
        fallbackMime: String = "application/octet-stream",
        fallbackSize: Long = 0L
    ): AttachmentItem = AttachmentItem(
        id = o.optString("id", ""),
        name = o.optString("name", fallbackName),
        savedName = o.optString("saved_name", ""),
        path = o.optString("path", ""),
        mimeType = o.optString("mime_type", fallbackMime),
        size = o.optLong("size", fallbackSize),
        kind = o.optString("kind", "file"),
        previewUrl = o.optNullableString("preview_url"),
        modelPath = o.optNullableString("model_path"),
        modelMimeType = o.optNullableString("model_mime_type")
    )

    private fun parseMessages(arr: JSONArray?): List<ChatMessage> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = when (o.optString("role", "assistant").lowercase()) {
                    "user" -> MessageRole.USER
                    "system" -> MessageRole.SYSTEM
                    else -> MessageRole.ASSISTANT
                }
                val attArr = o.optJSONArray("attachments")
                val attachments = buildList {
                    if (attArr != null) {
                        for (j in 0 until attArr.length()) {
                            val a = attArr.optJSONObject(j) ?: continue
                            add(parseAttachmentObject(a))
                        }
                    }
                }
                val toolsArr = o.optJSONArray("tools")
                val tools = buildList {
                    if (toolsArr != null) {
                        for (j in 0 until toolsArr.length()) {
                            val t = toolsArr.optJSONObject(j) ?: continue
                            add(
                                ToolCallState(
                                    toolCallId = t.optString("tool_call_id", ""),
                                    name = t.optString("name", ""),
                                    title = t.optString("title", t.optString("name", "")),
                                    status = t.optString("status", "completed"),
                                    kind = t.optString("kind", ""),
                                    rawInput = t.optString("raw_input", ""),
                                    rawOutput = t.optString("raw_output", "")
                                )
                            )
                        }
                    }
                }
                val planArr = o.optJSONArray("plan")
                val plan = buildList {
                    if (planArr != null) {
                        for (j in 0 until planArr.length()) {
                            val p = planArr.optJSONObject(j) ?: continue
                            add(
                                PlanEntry(
                                    content = p.optString("content", ""),
                                    status = p.optString("status", "pending"),
                                    priority = p.optString("priority", "")
                                )
                            )
                        }
                    }
                }
                add(
                    ChatMessage(
                        id = o.optString("id", "msg-$i"),
                        role = role,
                        text = o.optString("text", ""),
                        thought = o.optString("thought", ""),
                        attachments = attachments,
                        tools = tools,
                        plan = plan,
                        streaming = o.optBoolean("streaming", false),
                        timestamp = o.optLong("timestamp", 0L),
                        error = o.optNullableString("error")
                    )
                )
            }
        }
    }

    private fun parseSessions(arr: JSONArray?): List<SessionSummary> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    SessionSummary(
                        sessionId = o.optString("session_id", ""),
                        title = o.optString("title", "New chat"),
                        cwd = o.optString("cwd", ""),
                        updatedAt = o.optLong("updated_at", 0L)
                    )
                )
            }
        }
    }

    private fun parseConfigOptions(arr: JSONArray?): List<ConfigOptionGroup> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val optsArr = o.optJSONArray("options")
                val opts = buildList {
                    if (optsArr != null) {
                        for (j in 0 until optsArr.length()) {
                            val item = optsArr.optJSONObject(j) ?: continue
                            add(
                                ConfigOptionItem(
                                    value = item.optString("value", ""),
                                    name = item.optString("name", item.optString("value", "")),
                                    description = item.optString("description", ""),
                                    providerId = item.optString("providerId", item.optString("provider_id", "")),
                                    providerName = item.optString("providerName", item.optString("provider_name", ""))
                                )
                            )
                        }
                    }
                }
                add(
                    ConfigOptionGroup(
                        id = o.optString("id", ""),
                        name = o.optString("name", ""),
                        category = o.optString("category", ""),
                        currentValue = o.optString("currentValue", o.optString("current_value", "")),
                        options = opts
                    )
                )
            }
        }
    }

    private fun parseCommands(arr: JSONArray?): List<SlashCommandItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "").trim()
                if (name.isNotEmpty()) {
                    add(SlashCommandItem(name = name, description = o.optString("description", "")))
                }
            }
        }
    }

    private fun parsePermissions(arr: JSONArray?): List<PermissionRequest> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parsePermission(o)?.let(::add)
            }
        }
    }

    private fun parsePermission(o: JSONObject): PermissionRequest? {
        val rpcId = o.optString("rpc_id_str", "").ifEmpty { o.optString("rpc_id", "") }
        if (rpcId.isEmpty()) return null
        val optsArr = o.optJSONArray("options")
        val opts = buildList {
            if (optsArr != null) {
                for (i in 0 until optsArr.length()) {
                    val item = optsArr.optJSONObject(i) ?: continue
                    add(
                        PermissionOption(
                            optionId = item.optString("option_id", ""),
                            name = item.optString("name", ""),
                            kind = item.optString("kind", "")
                        )
                    )
                }
            }
        }
        return PermissionRequest(
            rpcId = rpcId,
            sessionId = o.optString("session_id", ""),
            toolTitle = o.optString("tool_title", "Permission required"),
            toolName = o.optString("tool_name", ""),
            toolDetail = o.optString("tool_detail", ""),
            options = opts,
            createdAt = o.optLong("created_at", System.currentTimeMillis())
        )
    }

    private fun parseGoal(o: JSONObject): GoalSummaryData = GoalSummaryData(
        id = o.optString("id", ""),
        objective = o.optString("objective", ""),
        verifyCommand = o.optString("verify_command", ""),
        status = o.optString("status", ""),
        turnsUsed = o.optInt("turns_used", 0),
        maxTurns = o.optInt("max_turns", 10),
        tokensUsed = o.optLong("tokens_used", 0L),
        maxTokens = o.optLong("max_tokens", 0L),
        maxMinutes = o.optInt("max_minutes", 0),
        keepImproving = o.optBoolean("keep_improving", false),
        waitUntilMs = if (o.isNull("wait_until_ms")) null else o.optLong("wait_until_ms"),
        lastCheckOutput = o.optString("last_check_output", "")
    )

    private fun parseProviders(arr: JSONArray?): List<CustomProvider> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val disabled = parseStringArray(o.optJSONArray("disabled_headers")).map { it.lowercase() }.toSet()
                val headersObj = o.optJSONObject("headers")
                val headersList = buildList {
                    if (headersObj != null) {
                        val keys = headersObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = headersObj.optString(k, "")
                            add(ProviderCustomHeader(name = k, value = v, enabled = k.lowercase() !in disabled))
                        }
                    }
                }
                add(
                    CustomProvider(
                        id = o.optString("id", ""),
                        name = o.optString("name", ""),
                        apiMode = ProviderApiMode.fromWire(o.optString("api_mode", "openai_compatible")),
                        baseUrl = o.optString("base_url", ""),
                        headers = headersList,
                        hasApiKey = o.optBoolean("has_api_key", false),
                        apiKeyPreview = o.optString("api_key_preview", ""),
                        extraKeyCount = o.optInt("extra_key_count", 0),
                        models = parseStringArray(o.optJSONArray("models")),
                        defaultModel = o.optString("default_model", ""),
                        enabled = o.optBoolean("enabled", true),
                        active = o.optBoolean("active", false)
                    )
                )
            }
        }
    }

    private fun parseInfiniteOverview(o: JSONObject): InfiniteOverviewData {
        val statusObj = o.optJSONObject("status")
        val status = statusObj?.let { s ->
            val optsObj = s.optJSONObject("options")
            val opts = if (optsObj != null) {
                InfiniteOptionsData(
                    auto = optsObj.optBoolean("auto", true),
                    rotateForever = optsObj.optBoolean("rotateForever", false),
                    autoResumeGoal = optsObj.optBoolean("autoResumeGoal", true),
                    warpStable = optsObj.optBoolean("warpStable", false),
                    failClosed = optsObj.optBoolean("failClosed", false),
                    chainProxiesViaWarp = optsObj.optBoolean("chainProxiesViaWarp", false),
                    attempts = optsObj.optInt("attempts", 15),
                    country = optsObj.optString("country", ""),
                    custom = optsObj.optString("custom", ""),
                    rotateUrl = optsObj.optString("rotateUrl", ""),
                    socks = optsObj.optString("socks", "")
                )
            } else InfiniteOptionsData()
            InfiniteStatusData(
                mode = s.optString("mode", "AUTO"),
                active = s.optString("active", ""),
                ip = s.optString("ip", ""),
                proxy = s.optNullableString("proxy"),
                gate = s.optString("gate", "http://127.0.0.1:18120"),
                burned = s.optInt("burned", 0),
                rotating = s.optBoolean("rotating", false),
                recovering = s.optBoolean("recovering", false),
                message = s.optString("message", ""),
                options = opts
            )
        }
        val jobObj = o.optJSONObject("job")
        val job = jobObj?.let { j ->
            EnvToolJobData(
                toolId = j.optString("tool_id", "opencode-infinite"),
                action = j.optString("action", ""),
                status = j.optString("status", ""),
                phase = j.optString("phase", ""),
                progress = j.optDouble("progress", 0.0).toFloat(),
                log = j.optString("log", ""),
                error = j.optNullableString("error")
            )
        }
        val depsArr = o.optJSONArray("dependencies")
        val dependencies = buildList {
            if (depsArr != null) {
                for (i in 0 until depsArr.length()) {
                    val d = depsArr.optJSONObject(i) ?: continue
                    val id = d.optString("id", "").trim()
                    if (id.isNotEmpty()) {
                        add(
                            InfiniteDependencyItem(
                                id = id,
                                name = d.optString("name", id),
                                required = d.optBoolean("required", true),
                                status = d.optString("status", "missing"),
                                version = d.optNullableString("version"),
                                detail = d.optString("detail", "")
                            )
                        )
                    }
                }
            }
        }
        return InfiniteOverviewData(
            installed = o.optBoolean("installed", false),
            installedVersion = o.optNullableString("installed_version"),
            latestVersion = o.optNullableString("latest_version"),
            updateAvailable = o.optBoolean("update_available", false),
            sidecarRunning = o.optBoolean("sidecar_running", false),
            wireproxyInstalled = o.optBoolean("wireproxy_installed", false),
            psiphonInstalled = o.optBoolean("psiphon_installed", false),
            torInstalled = o.optBoolean("tor_installed", false),
            gateUrl = o.optString("gate_url", "http://127.0.0.1:18120"),
            models = parseStringArray(o.optJSONArray("models")),
            dependencies = dependencies,
            status = status,
            job = job
        )
    }

    private fun parseAgyOverview(o: JSONObject): AgyOverviewData {
        val arr = o.optJSONArray("accounts")
        val accounts = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("id", "").trim()
                    if (id.isNotEmpty()) {
                        add(
                            AgyAccountItem(
                                id = id,
                                email = item.optString("email", "Account #$id"),
                                active = item.optBoolean("active", false)
                            )
                        )
                    }
                }
            }
        }
        val jobObj = o.optJSONObject("job")
        val job = jobObj?.let { j ->
            EnvToolJobData(
                toolId = j.optString("tool_id", "agy"),
                action = j.optString("action", ""),
                status = j.optString("status", ""),
                phase = j.optString("phase", ""),
                progress = j.optDouble("progress", 0.0).toFloat(),
                log = j.optString("log", ""),
                error = j.optNullableString("error")
            )
        }
        return AgyOverviewData(
            installed = o.optBoolean("installed", false),
            installedVersion = o.optNullableString("installed_version"),
            latestVersion = o.optNullableString("latest_version"),
            updateAvailable = o.optBoolean("update_available", false),
            activeProfileId = o.optNullableString("active_profile_id"),
            accounts = accounts,
            modelsCount = o.optJSONArray("models")?.length() ?: 0,
            job = job
        )
    }

    private fun parseAgyOAuth(o: JSONObject): AgyOAuthStateData = AgyOAuthStateData(
        active = o.optBoolean("active", false),
        profileId = o.optString("profile_id", ""),
        authUrl = o.optNullableString("auth_url"),
        statusMessage = o.optString("status_message", ""),
        verifying = o.optBoolean("verifying", false),
        error = o.optNullableString("error")
    )

    private fun parseAgyQuota(j: JSONObject): AgyQuotaData {
        val err = j.optNullableString("error")
        if (!err.isNullOrBlank()) {
            return AgyQuotaData(loading = false, error = err)
        }
        val data = j.optJSONObject("command")?.optJSONObject("data") ?: j
        val profileId = j.optNullableString("profile_id")
        val email = j.optNullableString("email") ?: data.optNullableString("email")
        val tier = data.optNullableString("plan") ?: data.optNullableString("tier")
        val rows = mutableListOf<AgyQuotaRow>()
        val groups = data.optJSONArray("groups")
        if (groups != null) {
            for (g in 0 until groups.length()) {
                val grp = groups.optJSONObject(g) ?: continue
                val gName = grp.optString("name", "Models")
                val buckets = grp.optJSONArray("buckets") ?: continue
                for (b in 0 until buckets.length()) {
                    val bk = buckets.optJSONObject(b) ?: continue
                    val disabled = bk.optBoolean("disabled", false)
                    val pct: Int? = when {
                        disabled -> null
                        bk.has("remaining_fraction") && !bk.isNull("remaining_fraction") ->
                            kotlin.math.round(bk.optDouble("remaining_fraction") * 100.0).toInt().coerceIn(0, 100)
                        bk.has("remainingPercent") && !bk.isNull("remainingPercent") ->
                            bk.optInt("remainingPercent").coerceIn(0, 100)
                        else -> null
                    }
                    val remainingText = when {
                        disabled -> "Disabled"
                        !bk.optNullableString("remaining").isNullOrBlank() -> bk.optString("remaining")
                        pct != null -> "$pct%"
                        else -> "?"
                    }
                    val resetIso = bk.optNullableString("reset_time") ?: bk.optNullableString("resetTime")
                    val desc = bk.optNullableString("description")
                    rows.add(
                        AgyQuotaRow(
                            group = gName,
                            label = bk.optString("name", bk.optString("id", "Limit")),
                            remaining = remainingText,
                            percent = pct,
                            resetAt = formatQuotaReset(resetIso),
                            description = desc,
                            disabled = disabled
                        )
                    )
                }
            }
        }
        return AgyQuotaData(
            loading = false,
            profileId = profileId,
            email = email,
            tier = tier,
            rows = rows,
            error = null
        )
    }

    private fun formatQuotaReset(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            val instant = java.time.Instant.parse(iso.trim())
            val zdt = instant.atZone(java.time.ZoneId.systemDefault())
            val fmt = java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", java.util.Locale.getDefault())
            val diffSec = java.time.Duration.between(java.time.Instant.now(), instant).seconds
            val rel = when {
                diffSec <= 0 -> "soon"
                diffSec < 3600 -> "${(diffSec / 60).coerceAtLeast(1)}m"
                diffSec < 86400 -> "${diffSec / 3600}h ${(diffSec % 3600) / 60}m"
                else -> "${diffSec / 86400}d ${(diffSec % 86400) / 3600}h"
            }
            "Resets in $rel · ${fmt.format(zdt)}"
        }.getOrElse { "Resets at $iso" }
    }

    private fun parseProviderTest(o: JSONObject): ProviderTestResult = ProviderTestResult(
        ok = o.optBoolean("ok", false),
        statusCode = o.optInt("status_code", 0),
        latencyMs = o.optLong("latency_ms", 0L),
        discoveredModels = parseStringArray(o.optJSONArray("discovered_models")),
        message = o.optString("message", o.optString("error", ""))
    )

    private fun parseTelegram(o: JSONObject?): TelegramConfigData {
        if (o == null) return TelegramConfigData()
        val idsArr = o.optJSONArray("allowed_chat_ids")
        val ids = buildList {
            if (idsArr != null) {
                for (i in 0 until idsArr.length()) {
                    add(idsArr.optLong(i))
                }
            }
        }
        return TelegramConfigData(
            enabled = o.optBoolean("enabled", false),
            hasToken = o.optBoolean("has_token", false),
            tokenPreview = o.optString("token_preview", ""),
            allowedChatIds = ids,
            defaultCwd = o.optString("default_cwd", "")
        )
    }

    private fun parseSearchConfig(o: JSONObject?): SearchConfigData {
        if (o == null) return SearchConfigData()
        fun parseOne(key: String): SearchProviderKeyStatus {
            val s = o.optJSONObject(key) ?: return SearchProviderKeyStatus()
            return SearchProviderKeyStatus(
                configured = s.optBoolean("configured", false),
                preview = s.optString("preview", "")
            )
        }
        return SearchConfigData(
            exa = parseOne("exa"),
            tavily = parseOne("tavily"),
            brave = parseOne("brave"),
            serper = parseOne("serper"),
            jina = parseOne("jina")
        )
    }

    private fun parseDirEntries(arr: JSONArray?): List<DirEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    DirEntry(
                        name = o.optString("name", ""),
                        path = o.optString("path", ""),
                        isDir = o.optBoolean("is_dir", false),
                        size = o.optLong("size", 0L),
                        modifiedAt = o.optLong("modified_at", 0L)
                    )
                )
            }
        }
    }

    private fun parseEcosystem(o: JSONObject): EcosystemOverviewData {
        val serversArr = o.optJSONArray("mcp_servers")
        val servers = buildList {
            if (serversArr != null) {
                for (i in 0 until serversArr.length()) {
                    val s = serversArr.optJSONObject(i) ?: continue
                    add(
                        McpServerItem(
                            name = s.optString("name", ""),
                            transport = s.optString("transport", "stdio"),
                            target = s.optString("target", ""),
                            enabled = s.optBoolean("enabled", true)
                        )
                    )
                }
            }
        }
        val skillsArr = o.optJSONArray("skills")
        val skills = buildList {
            if (skillsArr != null) {
                for (i in 0 until skillsArr.length()) {
                    val s = skillsArr.optJSONObject(i) ?: continue
                    add(
                        SkillItem(
                            name = s.optString("name", ""),
                            description = s.optString("description", ""),
                            source = s.optString("source", "user"),
                            path = s.optString("path", "")
                        )
                    )
                }
            }
        }
        return EcosystemOverviewData(
            mcpConfigPath = o.optString("mcp_config_path", ""),
            mcpWritable = o.optBoolean("mcp_writable", true),
            mcpServers = servers,
            skills = skills
        )
    }

    private fun parseTerminal(o: JSONObject): TerminalSnapshotData = TerminalSnapshotData(
        sessionId = o.optString("session_id", ""),
        running = o.optBoolean("running", false),
        exitCode = if (o.isNull("exit_code")) null else o.optInt("exit_code"),
        cwd = o.optString("cwd", ""),
        cols = o.optInt("cols", 80),
        rows = o.optInt("rows", 28),
        output = o.optString("output", "")
    )

    private fun parsePendingSkills(arr: JSONArray?): List<PendingSkillProposal> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val name = o.optString("name", "")
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    add(
                        PendingSkillProposal(
                            id = id,
                            profileId = o.optString("profile_id", "default"),
                            profileName = o.optString("profile_name", ""),
                            sessionId = o.optString("session_id", ""),
                            slug = o.optString("slug", ""),
                            name = name,
                            description = o.optString("description", ""),
                            content = o.optString("content", ""),
                            createdAt = o.optLong("created_at", 0L)
                        )
                    )
                }
            }
        }
    }

    private fun parseProfileDetail(o: JSONObject): AgentProfileDetail {
        val memArr = o.optJSONArray("memories")
        val mems = buildList {
            if (memArr != null) {
                for (i in 0 until memArr.length()) {
                    val m = memArr.optJSONObject(i) ?: continue
                    add(
                        ProfileMemoryItem(
                            id = m.optString("id", ""),
                            content = m.optString("content", ""),
                            enabled = m.optBoolean("enabled", true),
                            createdAt = m.optLong("created_at", 0L)
                        )
                    )
                }
            }
        }
        val skArr = o.optJSONArray("skills")
        val skills = buildList {
            if (skArr != null) {
                for (i in 0 until skArr.length()) {
                    val s = skArr.optJSONObject(i) ?: continue
                    add(
                        ProfileSkillItem(
                            slug = s.optString("slug", ""),
                            name = s.optString("name", ""),
                            description = s.optString("description", ""),
                            content = s.optString("content", ""),
                            enabled = s.optBoolean("enabled", true),
                            learnedFrom = s.optString("learned_from", ""),
                            createdAt = s.optLong("created_at", 0L),
                            updatedAt = s.optLong("updated_at", 0L)
                        )
                    )
                }
            }
        }
        return AgentProfileDetail(
            id = o.optString("id", "default"),
            name = o.optString("name", "Default Agent"),
            description = o.optString("description", ""),
            autoLearnSkills = o.optBoolean("auto_learn_skills", true),
            soul = o.optString("soul", ""),
            agents = o.optString("agents", ""),
            memories = mems,
            skills = skills
        )
    }

    private fun parseProfilesOverview(o: JSONObject): ProfilesOverviewData {
        val pArr = o.optJSONArray("profiles")
        val summaries = buildList {
            if (pArr != null) {
                for (i in 0 until pArr.length()) {
                    val p = pArr.optJSONObject(i) ?: continue
                    add(
                        AgentProfileSummary(
                            id = p.optString("id", ""),
                            name = p.optString("name", ""),
                            description = p.optString("description", ""),
                            autoLearnSkills = p.optBoolean("auto_learn_skills", true),
                            active = p.optBoolean("active", false),
                            memoriesCount = p.optInt("memories_count", 0),
                            skillsCount = p.optInt("skills_count", 0),
                            createdAt = p.optLong("created_at", 0L),
                            updatedAt = p.optLong("updated_at", 0L)
                        )
                    )
                }
            }
        }
        val activeObj = o.optJSONObject("active")
        return ProfilesOverviewData(
            activeProfileId = o.optString("active_profile_id", "default"),
            profiles = summaries,
            active = activeObj?.let(::parseProfileDetail) ?: AgentProfileDetail(),
            pendingSkills = parsePendingSkills(o.optJSONArray("pending_skills"))
        )
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }
}
