package com.sevensins.code.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class DroidspacesScanResult(
    val rootAvailable: Boolean,
    val binaryInstalled: Boolean,
    val containers: List<DroidspacesContainer>,
    val error: String? = null
)

data class ProvisionDaemonResult(
    val ok: Boolean,
    val baseUrl: String = "",
    val token: String = "",
    val containerName: String = "",
    val port: Int = 8900,
    val deployedSha: String = "",
    val error: String? = null
)

data class DaemonHealthInfo(
    val ok: Boolean,
    val service: String = "",
    val version: String = "",
    val containerName: String = "",
    val bindAddr: String = "",
    val instanceId: String = ""
)

class DroidspacesController(private val context: Context) {

    companion object {
        private const val DAEMON_ASSET = "daemon/sevensinscoded"
        private const val DAEMON_SHA_ASSET = "daemon/sevensinscoded.sha256"
        private const val DAEMON_PORT_START = 8900
        private const val DAEMON_PORT_END = 8999
        private const val ANDROID_BIND_MOUNT = "/storage/emulated/0:/mnt/android"
        private const val SERVICE_NAME = "sevensinscode.service"
        private const val BIN_PATH = "/usr/local/bin/sevensinscoded"
        private const val ENV_PATH = "/etc/sevensinscode/env"
        private const val TOKEN_PATH = "/etc/sevensinscode/token"
        private const val DATA_DIR = "/var/lib/sevensinscode"

        private val CANDIDATE_BINARIES = listOf(
            "/data/local/Droidspaces/bin/droidspaces",
            "/data/local/droidspaces/bin/droidspaces",
            "/usr/local/bin/droidspaces",
            "/system/bin/droidspaces"
        )
        private val CANDIDATE_CONTAINERS_DIRS = listOf(
            "/data/local/Droidspaces/Containers",
            "/data/local/droidspaces/Containers"
        )
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    private data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String)

    private fun runSu(script: String, timeoutSec: Long = 20): ShellResult {
        return try {
            val proc = ProcessBuilder("su", "-c", script).start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val tOut = Thread {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { outBuf.append(it).append('\n') }
                }
            }
            val tErr = Thread {
                proc.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { errBuf.append(it).append('\n') }
                }
            }
            tOut.start(); tErr.start()
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return ShellResult(124, outBuf.toString(), "Command timed out after ${timeoutSec}s")
            }
            tOut.join(1500); tErr.join(1500)
            ShellResult(proc.exitValue(), outBuf.toString().trimEnd(), errBuf.toString().trimEnd())
        } catch (e: Exception) {
            ShellResult(127, "", e.message ?: "su failed")
        }
    }

    private fun q(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

    private fun validContainerName(name: String): Boolean =
        name.isNotBlank() && name.matches(Regex("^[A-Za-z0-9._-]+$"))

    private fun findDroidspacesBin(): String? {
        val check = CANDIDATE_BINARIES.joinToString(" ") { q(it) }
        val r = runSu(
            "for p in $check; do [ -x \"\$p\" ] && { echo \"\$p\"; exit 0; }; done; " +
                "command -v droidspaces 2>/dev/null || true",
            8
        )
        val found = r.stdout.lines().firstOrNull { it.trim().startsWith("/") }?.trim()
        return found?.takeIf { it.isNotEmpty() }
    }

    private fun findContainersRoot(): String {
        val check = CANDIDATE_CONTAINERS_DIRS.joinToString(" ") { q(it) }
        val r = runSu(
            "for d in $check; do [ -d \"\$d\" ] && { echo \"\$d\"; exit 0; }; done; " +
                "echo '/data/local/Droidspaces/Containers'",
            8
        )
        return r.stdout.lines().firstOrNull()?.trim().orEmpty()
            .ifEmpty { "/data/local/Droidspaces/Containers" }
    }

    fun bundledDaemonSha(): String = runCatching {
        context.assets.open(DAEMON_SHA_ASSET).bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")

    fun hasBundledDaemon(): Boolean = runCatching {
        context.assets.open(DAEMON_ASSET).use { true }
    }.getOrDefault(false)

    suspend fun probeHttpHealth(baseUrl: String): DaemonHealthInfo = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/health")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext DaemonHealthInfo(false)
                val body = resp.body?.string().orEmpty()
                val obj = JSONObject(body)
                val service = obj.optString("service", "")
                val ok = obj.optBoolean("ok", false) && service == "sevensinscoded"
                DaemonHealthInfo(
                    ok = ok,
                    service = service,
                    version = obj.optString("version", ""),
                    containerName = obj.optString("container_name", ""),
                    bindAddr = obj.optString("bind_addr", ""),
                    instanceId = obj.optString("instance_id", "")
                )
            }
        } catch (_: Exception) {
            DaemonHealthInfo(false)
        }
    }

    suspend fun scan(): DroidspacesScanResult = withContext(Dispatchers.IO) {
        val idCheck = runSu("id -u", 6)
        if (idCheck.exitCode != 0 || idCheck.stdout.trim() != "0") {
            return@withContext DroidspacesScanResult(
                rootAvailable = false,
                binaryInstalled = false,
                containers = emptyList(),
                error = "Root (su) is not granted. Allow root access for SevensinsCode or connect manually."
            )
        }
        val bin = findDroidspacesBin()
        if (bin == null) {
            return@withContext DroidspacesScanResult(
                rootAvailable = true,
                binaryInstalled = false,
                containers = emptyList(),
                error = "Droidspaces binary not found in /data/local/Droidspaces/bin/droidspaces."
            )
        }

        val scanRes = runSu("${q(bin)} scan 2>/dev/null || true", 15)
        val parsed = parseScanJson(scanRes.stdout)
        val rootDir = findContainersRoot()
        val enriched = mutableListOf<DroidspacesContainer>()

        if (parsed.isNotEmpty()) {
            for (c in parsed) {
                val cfg = readContainerConfig(rootDir, c.name)
                enriched.add(
                    c.copy(
                        daemonPort = cfg.daemonPort,
                        storageMode = cfg.storageMode,
                        portForwards = cfg.portForwards
                    )
                )
            }
        } else {
            val lsRes = runSu("ls -1 ${q(rootDir)} 2>/dev/null || true", 8)
            val names = lsRes.stdout.lines().map { it.trim() }.filter { validContainerName(it) }
            for (name in names) {
                val cfg = readContainerConfig(rootDir, name)
                val running = isContainerRunning(bin, name)
                enriched.add(
                    DroidspacesContainer(
                        name = name,
                        running = running,
                        daemonPort = cfg.daemonPort,
                        storageMode = cfg.storageMode,
                        portForwards = cfg.portForwards
                    )
                )
            }
        }

        DroidspacesScanResult(
            rootAvailable = true,
            binaryInstalled = true,
            containers = enriched.sortedWith(
                compareByDescending<DroidspacesContainer> { it.running }.thenBy { it.name.lowercase() }
            )
        )
    }

    private fun parseScanJson(raw: String): List<DroidspacesContainer> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val startIdx = text.indexOfFirst { it == '[' || it == '{' }
        if (startIdx < 0) return emptyList()
        val jsonText = text.substring(startIdx)
        return try {
            val arr: JSONArray = if (jsonText.startsWith("[")) {
                JSONArray(jsonText)
            } else {
                val obj = JSONObject(jsonText)
                obj.optJSONArray("containers") ?: return emptyList()
            }
            val out = mutableListOf<DroidspacesContainer>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "").trim()
                if (!validContainerName(name)) continue
                val statusStr = o.optString("status", "").lowercase()
                val running = o.optBoolean("running", false) ||
                    statusStr == "running" ||
                    statusStr == "active" ||
                    o.optInt("pid", 0) > 0
                out.add(
                    DroidspacesContainer(
                        name = name,
                        running = running,
                        hostname = o.optString("hostname", ""),
                        os = o.optString("os", o.optString("distro", "")),
                        pid = o.optInt("pid", 0).takeIf { it > 0 },
                        netMode = o.optString("net_mode", o.optString("network_mode", "")),
                        natIp = o.optString("nat_ip", o.optString("ip", "")),
                        ramUsedKb = o.optLong("ram_used_kb", -1L).takeIf { it >= 0 },
                        uptime = o.optString("uptime", "")
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private data class ParsedContainerConfig(
        val daemonPort: Int?,
        val storageMode: AndroidStorageMode,
        val portForwards: String,
        val rawMap: LinkedHashMap<String, String>
    )

    private fun readContainerConfig(rootDir: String, name: String): ParsedContainerConfig {
        val cfgPath = "$rootDir/$name/container.config"
        val res = runSu("cat ${q(cfgPath)} 2>/dev/null || true", 8)
        val map = LinkedHashMap<String, String>()
        res.stdout.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val idx = trimmed.indexOf('=')
            if (idx > 0) {
                val k = trimmed.substring(0, idx).trim()
                val v = trimmed.substring(idx + 1).trim().trim('"')
                map[k] = v
            }
        }
        val portForwards = map["port_forwards"] ?: map["PORT_FORWARDS"] ?: ""
        val daemonPort = parseDaemonPort(portForwards)
        val binds = map["bind_mounts"] ?: map["BIND_MOUNTS"] ?: ""
        val storageMode = when {
            binds.contains("$ANDROID_BIND_MOUNT:rw") ||
                (binds.contains(ANDROID_BIND_MOUNT) && !binds.contains("$ANDROID_BIND_MOUNT:ro")) ->
                AndroidStorageMode.READ_WRITE
            binds.contains("$ANDROID_BIND_MOUNT:ro") -> AndroidStorageMode.READ_ONLY
            else -> AndroidStorageMode.OFF
        }
        return ParsedContainerConfig(daemonPort, storageMode, portForwards, map)
    }

    private fun parseDaemonPort(portForwards: String): Int? {
        for (token in portForwards.split(",", ";", " ").map { it.trim() }.filter { it.isNotEmpty() }) {
            val clean = token.substringBefore("/")
            val parts = clean.split(":")
            val hostPort = parts.firstOrNull()?.toIntOrNull() ?: continue
            if (hostPort in DAEMON_PORT_START..DAEMON_PORT_END) {
                return hostPort
            }
        }
        return null
    }

    private fun allocatePortForContainer(rootDir: String, targetName: String): Int {
        val used = mutableSetOf<Int>()
        val ls = runSu("ls -1 ${q(rootDir)} 2>/dev/null || true", 8)
        for (name in ls.stdout.lines().map { it.trim() }.filter { validContainerName(it) }) {
            val cfg = readContainerConfig(rootDir, name)
            if (name == targetName && cfg.daemonPort != null) {
                return cfg.daemonPort
            }
            if (cfg.daemonPort != null) used.add(cfg.daemonPort)
        }
        for (port in DAEMON_PORT_START..DAEMON_PORT_END) {
            if (port !in used) return port
        }
        return DAEMON_PORT_START
    }

    private fun isContainerRunning(bin: String, name: String): Boolean {
        val r = runSu("${q(bin)} --name=${q(name)} status 2>/dev/null || true", 8)
        val out = r.stdout.lowercase()
        return r.exitCode == 0 && (out.contains("running") || out.contains("active"))
    }

    private fun updateContainerConfigIfNeeded(
        rootDir: String,
        name: String,
        port: Int,
        storageMode: AndroidStorageMode
    ): Boolean {
        val cfgPath = "$rootDir/$name/container.config"
        val exists = runSu("[ -f ${q(cfgPath)} ] && echo yes || echo no", 6).stdout.trim() == "yes"
        if (!exists) return false

        val res = runSu("cat ${q(cfgPath)}", 8)
        if (res.exitCode != 0) return false

        var changed = false
        val desiredPortEntry = "$port:$port"
        val lines = res.stdout.lines().toMutableList()
        var foundPorts = false
        var foundBinds = false

        for (i in lines.indices) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.startsWith("#") || !trimmed.contains("=")) continue
            val key = trimmed.substringBefore("=").trim()
            val value = trimmed.substringAfter("=").trim().trim('"')

            if (key.equals("port_forwards", ignoreCase = true)) {
                foundPorts = true
                val entries = value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                val already = entries.any { it.substringBefore("/") == desiredPortEntry }
                if (!already) {
                    entries.removeAll { tok ->
                        val hp = tok.substringBefore("/").substringBefore(":").toIntOrNull()
                        hp != null && hp in DAEMON_PORT_START..DAEMON_PORT_END
                    }
                    entries.add(desiredPortEntry)
                    lines[i] = "$key=\"${entries.joinToString(",")}\""
                    changed = true
                }
            } else if (key.equals("bind_mounts", ignoreCase = true)) {
                foundBinds = true
                val entries = value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                val cleaned = entries.filterNot { it.startsWith(ANDROID_BIND_MOUNT) }.toMutableList()
                when (storageMode) {
                    AndroidStorageMode.READ_ONLY -> cleaned.add("$ANDROID_BIND_MOUNT:ro")
                    AndroidStorageMode.READ_WRITE -> cleaned.add("$ANDROID_BIND_MOUNT:rw")
                    AndroidStorageMode.OFF -> Unit
                }
                val newVal = cleaned.joinToString(",")
                if (newVal != value) {
                    lines[i] = "$key=\"$newVal\""
                    changed = true
                }
            }
        }

        if (!foundPorts) {
            lines.add("port_forwards=\"$desiredPortEntry\"")
            changed = true
        }
        if (!foundBinds && storageMode != AndroidStorageMode.OFF) {
            val suffix = if (storageMode == AndroidStorageMode.READ_WRITE) "rw" else "ro"
            lines.add("bind_mounts=\"$ANDROID_BIND_MOUNT:$suffix\"")
            changed = true
        }

        if (changed) {
            val content = lines.joinToString("\n") + "\n"
            val writeRes = runSu("cat << 'SEVENSINSCODE_CFG_EOF' > ${q(cfgPath)}\n$content\nSEVENSINSCODE_CFG_EOF", 10)
            return writeRes.exitCode == 0
        }
        return false
    }

    suspend fun startContainer(name: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validContainerName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
        val bin = findDroidspacesBin() ?: return@withContext Result.failure(IllegalStateException("Droidspaces binary not found"))
        val r = runSu("${q(bin)} --name=${q(name)} start", 45)
        if (r.exitCode == 0) Result.success(Unit)
        else Result.failure(IllegalStateException(r.stderr.ifBlank { r.stdout.ifBlank { "Failed to start container $name" } }))
    }

    suspend fun stopContainer(name: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validContainerName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
        val bin = findDroidspacesBin() ?: return@withContext Result.failure(IllegalStateException("Droidspaces binary not found"))
        val r = runSu("${q(bin)} --name=${q(name)} stop", 30)
        if (r.exitCode == 0) Result.success(Unit)
        else Result.failure(IllegalStateException(r.stderr.ifBlank { r.stdout.ifBlank { "Failed to stop container $name" } }))
    }

    suspend fun readContainerToken(name: String): Result<String> = withContext(Dispatchers.IO) {
        if (!validContainerName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
        val bin = findDroidspacesBin() ?: return@withContext Result.failure(IllegalStateException("Droidspaces binary not found"))
        val r = runSu("${q(bin)} --name=${q(name)} run -- sh -c 'cat $TOKEN_PATH 2>/dev/null || true'", 12)
        val tok = r.stdout.lines().map { it.trim() }.firstOrNull { it.length >= 16 }
        if (tok != null) Result.success(tok)
        else Result.failure(IllegalStateException("Token not found inside container $name"))
    }

    suspend fun provisionAndStartDaemon(
        containerName: String,
        storageMode: AndroidStorageMode,
        onProgress: (String) -> Unit = {}
    ): ProvisionDaemonResult = withContext(Dispatchers.IO) {
        if (!validContainerName(containerName)) {
            return@withContext ProvisionDaemonResult(false, error = "Invalid container name: $containerName")
        }
        val bin = findDroidspacesBin()
            ?: return@withContext ProvisionDaemonResult(false, error = "Droidspaces binary not found")
        val rootDir = findContainersRoot()
        val port = allocatePortForContainer(rootDir, containerName)

        onProgress("Configuring port $port & storage for $containerName…")
        val configChanged = updateContainerConfigIfNeeded(rootDir, containerName, port, storageMode)
        var running = isContainerRunning(bin, containerName)
        if (running && configChanged) {
            onProgress("Restarting $containerName to apply port/storage config…")
            runSu("${q(bin)} --name=${q(containerName)} restart", 45)
            delay(1500)
            running = isContainerRunning(bin, containerName)
        }
        if (!running) {
            onProgress("Starting Linux container $containerName…")
            val startRes = runSu("${q(bin)} --name=${q(containerName)} start", 45)
            if (startRes.exitCode != 0) {
                return@withContext ProvisionDaemonResult(
                    false,
                    error = startRes.stderr.ifBlank { startRes.stdout.ifBlank { "Could not start container $containerName" } }
                )
            }
            delay(1500)
        }

        val bundledSha = bundledDaemonSha()
        val remoteSha = runSu(
            "${q(bin)} --name=${q(containerName)} run -- sh -c 'cat $DATA_DIR/.daemon_sha 2>/dev/null || true'",
            10
        ).stdout.trim()
        val hasBinaryInside = runSu(
            "${q(bin)} --name=${q(containerName)} run -- sh -c '[ -x $BIN_PATH ] && echo yes || echo no'",
            10
        ).stdout.trim() == "yes"

        if (!hasBinaryInside || (bundledSha.isNotEmpty() && bundledSha != remoteSha)) {
            if (!hasBundledDaemon()) {
                if (!hasBinaryInside) {
                    return@withContext ProvisionDaemonResult(
                        false,
                        error = "No sevensinscoded binary bundled in APK and none installed in $containerName."
                    )
                }
            } else {
                onProgress("Deploying sevensinscoded into $containerName…")
                val tmpFile = File(context.cacheDir, "sevensinscoded.bin")
                try {
                    context.assets.open(DAEMON_ASSET).use { input ->
                        FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                    }
                    val stagePath = "/data/local/tmp/sevensinscoded.stage"
                    val copyStage = runSu("cp ${q(tmpFile.absolutePath)} ${q(stagePath)} && chmod 755 ${q(stagePath)}", 15)
                    if (copyStage.exitCode != 0) {
                        return@withContext ProvisionDaemonResult(false, error = "Stage copy failed: ${copyStage.stderr}")
                    }
                    val pushRes = runSu(
                        "cat ${q(stagePath)} | ${q(bin)} --name=${q(containerName)} run -- sh -c " +
                            "'mkdir -p /usr/local/bin $DATA_DIR /etc/sevensinscode && " +
                            "cat > ${BIN_PATH}.new && chmod 755 ${BIN_PATH}.new && mv -f ${BIN_PATH}.new $BIN_PATH && " +
                            "printf %s ${q(bundledSha)} > $DATA_DIR/.daemon_sha' && rm -f ${q(stagePath)}",
                        40
                    )
                    if (pushRes.exitCode != 0) {
                        return@withContext ProvisionDaemonResult(
                            false,
                            error = "Daemon deploy failed: ${pushRes.stderr.ifBlank { pushRes.stdout }}"
                        )
                    }
                } finally {
                    tmpFile.delete()
                }
            }
        }

        onProgress("Starting sevensinscoded on port $port…")
        val envContent = buildString {
            append("SEVENSINSCODE_BIND=0.0.0.0:$port\n")
            append("SEVENSINSCODE_CONTAINER_NAME=$containerName\n")
            append("SEVENSINSCODE_HOME=/root\n")
            append("SEVENSINSCODE_DATA_DIR=$DATA_DIR\n")
            append("SEVENSINSCODE_TOKEN_FILE=$TOKEN_PATH\n")
            append("PATH=/root/.cargo/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\n")
        }
        val unitContent = """
            [Unit]
            Description=SevensinsCode Native Rust Agent Daemon
            After=network.target

            [Service]
            Type=simple
            EnvironmentFile=-$ENV_PATH
            ExecStart=$BIN_PATH
            Restart=always
            RestartSec=2
            WorkingDirectory=/root

            [Install]
            WantedBy=multi-user.target
        """.trimIndent() + "\n"

        val startDaemonScript = """
            mkdir -p /etc/sevensinscode $DATA_DIR /root/workspace
            cat << 'ENV_EOF' > $ENV_PATH
$envContent
ENV_EOF
            chmod 600 $ENV_PATH
            if command -v systemctl >/dev/null 2>&1 && [ -d /run/systemd/system ]; then
              cat << 'UNIT_EOF' > /etc/systemd/system/$SERVICE_NAME
$unitContent
UNIT_EOF
              systemctl daemon-reload
              systemctl enable $SERVICE_NAME >/dev/null 2>&1 || true
              systemctl restart $SERVICE_NAME
            else
              pkill -f '$BIN_PATH' 2>/dev/null || true
              sleep 0.3
              set -a; . $ENV_PATH; set +a
              nohup $BIN_PATH > $DATA_DIR/daemon.log 2>&1 </dev/null &
            fi
        """.trimIndent()

        val bootRes = runSu(
            "${q(bin)} --name=${q(containerName)} run -- sh -c ${q(startDaemonScript)}",
            25
        )
        if (bootRes.exitCode != 0) {
            return@withContext ProvisionDaemonResult(
                false,
                error = "Failed starting sevensinscoded: ${bootRes.stderr.ifBlank { bootRes.stdout }}"
            )
        }

        val baseUrl = "http://127.0.0.1:$port"
        var healthy = false
        for (attempt in 1..20) {
            val h = probeHttpHealth(baseUrl)
            if (h.ok) {
                healthy = true
                break
            }
            delay(350)
        }
        if (!healthy) {
            val logTail = runSu(
                "${q(bin)} --name=${q(containerName)} run -- sh -c 'tail -n 20 $DATA_DIR/daemon.log 2>/dev/null || journalctl -u $SERVICE_NAME -n 20 --no-pager 2>/dev/null || true'",
                10
            ).stdout.trim()
            return@withContext ProvisionDaemonResult(
                false,
                error = "sevensinscoded did not respond on $baseUrl. ${logTail.take(240)}"
            )
        }

        val tokRes = readContainerToken(containerName)
        val token = tokRes.getOrElse {
            return@withContext ProvisionDaemonResult(false, error = it.message ?: "Failed reading daemon token")
        }

        ProvisionDaemonResult(
            ok = true,
            baseUrl = baseUrl,
            token = token,
            containerName = containerName,
            port = port,
            deployedSha = bundledSha
        )
    }
}
