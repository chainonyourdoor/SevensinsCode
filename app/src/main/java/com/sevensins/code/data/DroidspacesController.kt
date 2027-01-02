package com.sevensins.code.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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
    val instanceId: String = "",
    val busy: Boolean = false
)

class DroidspacesController(private val context: Context) {

    companion object {
        private const val DAEMON_ASSET = "daemon/sevensinscoded"
        private const val DAEMON_SHA_ASSET = "daemon/sevensinscoded.sha256"
        private const val SIDECAR_ASSET = "daemon/infinite-sidecar"
        private const val SIDECAR_SHA_ASSET = "daemon/infinite-sidecar.sha256"
        private const val SIDECAR_VER_ASSET = "daemon/infinite-sidecar.version"
        private const val PSIPHON_ASSET = "daemon/psiphon-tunnel-core"
        private const val PSIPHON_SHA_ASSET = "daemon/psiphon-tunnel-core.sha256"
        private const val DAEMON_PORT_START = 8900
        private const val DAEMON_PORT_END = 8999
        private const val ANDROID_STORAGE_SRC = "/storage/emulated/0"
        private const val ANDROID_STORAGE_DEST = "/mnt/android"
        private const val SERVICE_NAME = "sevensinscode.service"
        private const val BIN_PATH = "/usr/local/bin/sevensinscoded"
        private const val SIDECAR_LIB_DIR = "/usr/local/lib/sevensinscode"
        private const val SIDECAR_BIN_PATH = "/usr/local/lib/sevensinscode/infinite-sidecar"
        private const val SIDECAR_VER_PATH = "/usr/local/lib/sevensinscode/infinite-sidecar.version"
        private const val PSIPHON_BIN_PATH = "/usr/local/lib/sevensinscode/psiphon-tunnel-core"
        private const val ENV_PATH = "/etc/sevensinscode/env"
        private const val TOKEN_PATH = "/etc/sevensinscode/token"
        private const val DATA_DIR = "/var/lib/sevensinscode"

        private val ANSI_REGEX = Regex("\\u001B\\[[0-9;]*[A-Za-z]")
        private val PORT_PAIR_REGEX = Regex("^(\\d+)(?::(\\d+))?(?:/(?:tcp|udp))?$", RegexOption.IGNORE_CASE)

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

    private fun stripAnsi(s: String): String = ANSI_REGEX.replace(s, "").trim()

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
        return r.stdout.lines().firstOrNull { it.trim().startsWith("/") }?.trim()?.takeIf { it.isNotEmpty() }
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

    private fun bundledSidecarSha(): String = runCatching {
        context.assets.open(SIDECAR_SHA_ASSET).bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")

    private fun bundledSidecarVer(): String = runCatching {
        context.assets.open(SIDECAR_VER_ASSET).bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")

    private fun hasBundledSidecar(): Boolean = runCatching {
        context.assets.open(SIDECAR_ASSET).use { true }
    }.getOrDefault(false)

    private fun bundledPsiphonSha(): String = runCatching {
        context.assets.open(PSIPHON_SHA_ASSET).bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")

    private fun hasBundledPsiphon(): Boolean = runCatching {
        context.assets.open(PSIPHON_ASSET).use { true }
    }.getOrDefault(false)

    suspend fun probeHttpHealth(baseUrl: String): DaemonHealthInfo = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/health")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext DaemonHealthInfo(false)
                val body = resp.body.string()
                val obj = JSONObject(body)
                val service = obj.optString("service", "")
                val ok = obj.optBoolean("ok", false) && service == "sevensinscoded"
                DaemonHealthInfo(
                    ok = ok,
                    service = service,
                    version = obj.optString("version", ""),
                    containerName = obj.optString("container_name", ""),
                    bindAddr = obj.optString("bind_addr", ""),
                    instanceId = obj.optString("instance_id", ""),
                    busy = obj.optBoolean("busy", false)
                )
            }
        } catch (_: Exception) {
            DaemonHealthInfo(false)
        }
    }

    private fun extractDelimited(text: String, startMarker: String, endMarker: String): String {
        val s = text.indexOf(startMarker)
        if (s < 0) return ""
        val after = s + startMarker.length
        val e = text.indexOf(endMarker, after)
        return if (e < 0) text.substring(after).trim() else text.substring(after, e).trim()
    }

    private fun parseKeyValueConfig(raw: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val idx = trimmed.indexOf('=')
            if (idx > 0) {
                val k = trimmed.substring(0, idx).trim()
                val v = trimmed.substring(idx + 1).trim().trim('"', '\'')
                map[k] = v
            }
        }
        return map
    }

    private fun parseDaemonPort(portForwards: String): Int? {
        for (rawTok in portForwards.split(",", ";", " ")) {
            val tok = rawTok.trim().trim('"', '\'')
            if (tok.isEmpty()) continue
            val m = PORT_PAIR_REGEX.matchEntire(tok) ?: continue
            val hostPort = m.groupValues[1].toIntOrNull() ?: continue
            if (hostPort in DAEMON_PORT_START..DAEMON_PORT_END) {
                return hostPort
            }
        }
        return null
    }

    private fun parseStorageMode(cfg: Map<String, String>, legacyAndroidStorage: Boolean): AndroidStorageMode {
        val binds = (cfg["bind_mounts"] ?: "").trim().trim('"', '\'')
        for (rawSpec in binds.split(",")) {
            val spec = rawSpec.trim().trim('"', '\'')
            val parts = spec.split(":")
            if (parts.size >= 2 && parts[1] == ANDROID_STORAGE_DEST) {
                val opt = parts.getOrNull(2)?.lowercase()?.trim('"', '\'') ?: "rw"
                return if (opt == "ro") AndroidStorageMode.READ_ONLY else AndroidStorageMode.READ_WRITE
            }
        }
        return if (legacyAndroidStorage) AndroidStorageMode.READ_WRITE else AndroidStorageMode.OFF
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
        val rootDir = findContainersRoot()

        val scanScript = buildString {
            append("echo '__DS_SHOW_START__'\n")
            append("${q(bin)} --json show 2>/dev/null || true\n")
            append("echo '__DS_SHOW_END__'\n")
            append("if [ -d ${q(rootDir)} ]; then\n")
            append("  for d in ${q(rootDir)}/*; do\n")
            append("    [ -d \"\$d\" ] || continue\n")
            append("    name=\$(basename \"\$d\")\n")
            append("    echo \"__DS_CFG_START:\${name}__\"\n")
            append("    cat \"\$d/container.config\" 2>/dev/null || true\n")
            append("    echo '__DS_CFG_END__'\n")
            append("  done\n")
            append("fi\n")
        }
        val out = runSu(scanScript, 18).stdout

        val runningMap = mutableMapOf<String, JSONObject>()
        val showBlock = extractDelimited(out, "__DS_SHOW_START__", "__DS_SHOW_END__")
        runCatching {
            val idx = showBlock.indexOf('{')
            if (idx >= 0) {
                val root = JSONObject(showBlock.substring(idx))
                val arr = root.optJSONArray("running")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val name = obj.optString("name", "").trim()
                        if (validContainerName(name)) runningMap[name] = obj
                    }
                }
            }
        }

        val configMap = mutableMapOf<String, Map<String, String>>()
        val cfgRegex = Regex("__DS_CFG_START:([^\\n]+)__\\n([\\s\\S]*?)__DS_CFG_END__")
        cfgRegex.findAll(out).forEach { m ->
            val name = m.groupValues[1].trim()
            if (validContainerName(name)) {
                configMap[name] = parseKeyValueConfig(m.groupValues[2])
            }
        }

        val liveInfoMap = mutableMapOf<String, JSONObject>()
        val runningNames = runningMap.keys.filter { validContainerName(it) }.sorted()
        if (runningNames.isNotEmpty()) {
            val infoScript = buildString {
                runningNames.forEach { n ->
                    append("echo \"__DS_INFO_START:$n\"\n")
                    append("${q(bin)} --name=${q(n)} --json info 2>/dev/null || true\n")
                    append("echo '__DS_INFO_END__'\n")
                }
            }
            val infoOut = runSu(infoScript, 15).stdout
            val infoRegex = Regex("__DS_INFO_START:([^\\n]+)\\n([\\s\\S]*?)__DS_INFO_END__")
            infoRegex.findAll(infoOut).forEach { m ->
                val n = m.groupValues[1].trim()
                val body = m.groupValues[2]
                val idx = body.indexOf('{')
                if (idx >= 0) {
                    runCatching { liveInfoMap[n] = JSONObject(body.substring(idx)) }
                }
            }
        }

        val allNames = (configMap.keys + runningMap.keys).filter { validContainerName(it) }.sorted()
        val containers = allNames.map { name ->
            val cfg = configMap[name].orEmpty()
            val runObj = runningMap[name]
            val info = liveInfoMap[name]
            val os = info?.optString("os", "")?.ifBlank { null }
                ?: runObj?.optString("os", "")?.ifBlank { null }
                ?: "Linux"
            val netMode = (info?.optString("networking_mode", "")?.ifBlank { null }
                ?: cfg["net_mode"]
                ?: "nat").lowercase()
            val natIp = info?.optString("nat_ip", "")?.ifBlank { null }
                ?: cfg["static_nat_ip"]
                ?: ""
            val portForwards = info?.optString("port_forwards", "")?.ifBlank { null }
                ?: cfg["port_forwards"]
                ?: ""
            val cfgLegacyStorage = (cfg["enable_android_storage"] ?: "").lowercase() in setOf("1", "true", "yes", "on")
            val androidStorage = if (info != null && info.has("android_storage")) {
                info.optInt("android_storage", if (cfgLegacyStorage) 1 else 0) == 1
            } else {
                cfgLegacyStorage
            }
            val ramUsedKb = info?.optLong("ram_used_kb", -1L)?.takeIf { it >= 0 }
                ?: runObj?.optLong("ram_used_kb", -1L)?.takeIf { it >= 0 }
            val uptime = info?.optString("uptime", "")?.ifBlank { null }
                ?: runObj?.optString("uptime", "")
                ?: ""
            val pid = info?.optInt("pid", 0)?.takeIf { it > 0 }
                ?: runObj?.optInt("pid", 0)?.takeIf { it > 0 }

            DroidspacesContainer(
                name = name,
                running = runObj != null,
                daemonPort = parseDaemonPort(portForwards),
                storageMode = parseStorageMode(cfg, androidStorage),
                portForwards = portForwards,
                hostname = cfg["hostname"] ?: runObj?.optString("hostname", name) ?: name,
                os = os,
                pid = pid,
                netMode = netMode,
                natIp = natIp,
                ramUsedKb = ramUsedKb,
                uptime = uptime
            )
        }.sortedWith(compareByDescending<DroidspacesContainer> { it.running }.thenBy { it.name.lowercase() })

        DroidspacesScanResult(
            rootAvailable = true,
            binaryInstalled = true,
            containers = containers
        )
    }

    private fun allocatePort(targetName: String, containers: List<DroidspacesContainer>): Int {
        val target = containers.find { it.name == targetName }
        val usedByOthers = containers
            .filter { it.name != targetName }
            .mapNotNull { it.daemonPort }
            .toSet()

        val existing = target?.daemonPort
        if (existing != null && existing in DAEMON_PORT_START..DAEMON_PORT_END && existing !in usedByOthers) {
            return existing
        }
        for (port in DAEMON_PORT_START..DAEMON_PORT_END) {
            if (port !in usedByOthers) return port
        }
        return DAEMON_PORT_START
    }

    /**
     * Atomically updates container.config using UNQUOTED Droidspaces key=value syntax
     * and auto-repairs any previously quoted port_forwards / bind_mounts entries.
     */
    private fun ensureContainerConfig(
        rootDir: String,
        name: String,
        port: Int,
        storageMode: AndroidStorageMode
    ): Result<Boolean> {
        val cfgPath = "$rootDir/$name/container.config"
        val raw = runSu("cat ${q(cfgPath)} 2>/dev/null || true", 8).stdout
        if (raw.isBlank()) return Result.success(false)

        val lines = raw.lines().toMutableList()
        val map = parseKeyValueConfig(raw)
        var changed = false

        // Detect whether raw file currently has broken quotes on port_forwards / bind_mounts
        val rawPortsLine = lines.firstOrNull { it.trim().startsWith("port_forwards=") }.orEmpty()
        val rawBindsLine = lines.firstOrNull { it.trim().startsWith("bind_mounts=") }.orEmpty()
        val hadQuotedPorts = rawPortsLine.contains('"') || rawPortsLine.contains('\'')
        val hadQuotedBinds = rawBindsLine.contains('"') || rawBindsLine.contains('\'')

        val netMode = (map["net_mode"] ?: "nat").lowercase()
        if (netMode != "host") {
            val existingPorts = (map["port_forwards"] ?: "").trim()
            val portList = existingPorts
                .split(',')
                .map { it.trim().trim('"', '\'') }
                .filter { it.isNotEmpty() }
                .toMutableList()
            val desiredSpec = "$port:$port"
            val hasDesired = portList.any {
                it == desiredSpec || it == "$port" || it.startsWith("$port:$port/")
            }
            if (!hasDesired || hadQuotedPorts) {
                portList.removeAll { spec ->
                    val m = PORT_PAIR_REGEX.matchEntire(spec)
                    val hp = m?.groupValues?.get(1)?.toIntOrNull()
                    val cp = m?.groupValues?.get(2)?.toIntOrNull() ?: hp
                    hp != null && hp == cp && hp in DAEMON_PORT_START..DAEMON_PORT_END
                }
                portList.add(desiredSpec)
                val newVal = portList.joinToString(",")
                val idx = lines.indexOfFirst { it.trim().startsWith("port_forwards=") }
                if (idx >= 0) lines[idx] = "port_forwards=$newVal"
                else lines.add("port_forwards=$newVal")
                changed = true
            }
        }

        val legacyStorageVal = (map["enable_android_storage"] ?: "").lowercase()
        if (legacyStorageVal in setOf("1", "true", "yes", "on")) {
            for (i in lines.indices) {
                if (lines[i].trim().startsWith("enable_android_storage=")) {
                    lines[i] = "enable_android_storage=0"
                }
            }
            changed = true
        }

        val existingBinds = (map["bind_mounts"] ?: "").trim()
        val bindList = existingBinds
            .split(',')
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotEmpty() }
            .filterNot { spec ->
                val parts = spec.split(':')
                parts.size >= 2 && parts[1] == ANDROID_STORAGE_DEST
            }
            .toMutableList()

        when (storageMode) {
            AndroidStorageMode.OFF -> Unit
            AndroidStorageMode.READ_ONLY -> bindList.add("$ANDROID_STORAGE_SRC:$ANDROID_STORAGE_DEST:ro")
            AndroidStorageMode.READ_WRITE -> bindList.add("$ANDROID_STORAGE_SRC:$ANDROID_STORAGE_DEST:rw")
        }

        val newBindsVal = bindList.joinToString(",")
        if (newBindsVal != existingBinds || hadQuotedBinds) {
            val idx = lines.indexOfFirst { it.trim().startsWith("bind_mounts=") }
            if (newBindsVal.isEmpty()) {
                if (idx >= 0) lines.removeAt(idx)
            } else if (idx >= 0) {
                lines[idx] = "bind_mounts=$newBindsVal"
            } else {
                lines.add("bind_mounts=$newBindsVal")
            }
            changed = true
        }

        if (changed) {
            val tmpLocal = File(context.cacheDir, "container.config.tmp")
            val remoteTmp = "$rootDir/$name/.container.config.tmp.${System.currentTimeMillis()}"
            try {
                tmpLocal.writeText(lines.joinToString("\n").trimEnd() + "\n")
                tmpLocal.setReadable(true, false)
                val writeOut = runSu(
                    "cp ${q(tmpLocal.absolutePath)} ${q(remoteTmp)} && test -s ${q(remoteTmp)} && chmod 644 ${q(remoteTmp)} && mv -f ${q(remoteTmp)} ${q(cfgPath)}",
                    10
                )
                if (writeOut.exitCode != 0) {
                    runSu("rm -f ${q(remoteTmp)}", 5)
                    val msg = stripAnsi((writeOut.stderr + "\n" + writeOut.stdout).trim())
                    return Result.failure(RuntimeException("Failed writing container.config: $msg"))
                }
            } finally {
                tmpLocal.delete()
            }
        }
        return Result.success(changed)
    }

    suspend fun startContainer(name: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validContainerName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
        val bin = findDroidspacesBin() ?: return@withContext Result.failure(IllegalStateException("Droidspaces binary not found"))
        val cfgPath = "${findContainersRoot()}/$name/container.config"
        val r = runSu("${q(bin)} --conf=${q(cfgPath)} start", 45)
        if (r.exitCode == 0) Result.success(Unit)
        else Result.failure(IllegalStateException(stripAnsi(r.stderr.ifBlank { r.stdout.ifBlank { "Failed to start container $name" } })))
    }

    suspend fun stopContainer(name: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validContainerName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
        val bin = findDroidspacesBin() ?: return@withContext Result.failure(IllegalStateException("Droidspaces binary not found"))
        val r = runSu("${q(bin)} --name=${q(name)} stop", 30)
        if (r.exitCode == 0) Result.success(Unit)
        else Result.failure(IllegalStateException(stripAnsi(r.stderr.ifBlank { r.stdout.ifBlank { "Failed to stop container $name" } })))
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
        val scanRes = scan()
        if (!scanRes.rootAvailable || !scanRes.binaryInstalled) {
            return@withContext ProvisionDaemonResult(false, error = scanRes.error ?: "Droidspaces unavailable")
        }
        val bin = findDroidspacesBin()
            ?: return@withContext ProvisionDaemonResult(false, error = "Droidspaces binary not found")
        val rootDir = findContainersRoot()
        val target = scanRes.containers.find { it.name == containerName }
            ?: return@withContext ProvisionDaemonResult(false, error = "Container '$containerName' not found in Droidspaces")

        val port = allocatePort(containerName, scanRes.containers)
        val bindHost = if (target.netMode == "host") "127.0.0.1" else "0.0.0.0"

        // A working agent is never interrupted: attach to it and update on a later connect.
        if (target.running) {
            val url = "http://127.0.0.1:$port"
            val live = probeHttpHealth(url)
            if (live.ok && live.busy && live.containerName == containerName) {
                val token = readContainerToken(containerName).getOrNull()
                if (token != null) {
                    onProgress("Agent is busy, attaching without restarting…")
                    return@withContext ProvisionDaemonResult(
                        ok = true,
                        baseUrl = url,
                        token = token,
                        containerName = containerName,
                        port = port,
                        // Differs from the bundled hash, so the next connect provisions again.
                        deployedSha = "pending"
                    )
                }
            }
        }

        onProgress("Configuring port $port & storage for $containerName…")
        val cfgResult = ensureContainerConfig(rootDir, containerName, port, storageMode)
        if (cfgResult.isFailure) {
            return@withContext ProvisionDaemonResult(false, error = cfgResult.exceptionOrNull()?.message ?: "Config update failed")
        }
        val configChanged = cfgResult.getOrDefault(false)
        val cfgPath = "$rootDir/$containerName/container.config"

        if (configChanged && target.running) {
            onProgress("Restarting $containerName to apply port ($port) & storage…")
            runSu("${q(bin)} --name=${q(containerName)} stop", 25)
            delay(900)
            val startRes = runSu("${q(bin)} --conf=${q(cfgPath)} start", 45)
            if (startRes.exitCode != 0) {
                return@withContext ProvisionDaemonResult(
                    false,
                    error = stripAnsi((startRes.stderr + "\n" + startRes.stdout).trim()).ifBlank { "Container restart failed" }
                )
            }
        } else if (!target.running) {
            onProgress("Starting Linux container $containerName…")
            val startRes = runSu("${q(bin)} --conf=${q(cfgPath)} start", 45)
            if (startRes.exitCode != 0) {
                return@withContext ProvisionDaemonResult(
                    false,
                    error = stripAnsi((startRes.stderr + "\n" + startRes.stdout).trim()).ifBlank { "Could not start container $containerName" }
                )
            }
        }

        // Wait for container exec readiness
        onProgress("Waiting for $containerName Linux runtime…")
        val readyScript = """
            READY=0
            i=0
            while [ "${'$'}i" -lt 12 ]; do
              if [ "${'$'}i" -lt 7 ]; then
                if ${q(bin)} --name=${q(containerName)} run -- sh -c 'test -S /run/systemd/private' >/dev/null 2>&1; then
                  READY=1; break
                fi
              else
                if ${q(bin)} --name=${q(containerName)} run -- true >/dev/null 2>&1; then
                  READY=1; break
                fi
              fi
              sleep 1
              i=${'$'}((i + 1))
            done
            echo "READY=${'$'}READY"
        """.trimIndent()
        val readyRes = runSu(readyScript, 25)
        if (!readyRes.stdout.contains("READY=1")) {
            return@withContext ProvisionDaemonResult(false, error = "Container $containerName did not become ready in time")
        }

        val bundledSha = bundledDaemonSha()
        val remoteSha = runSu(
            "${q(bin)} --name=${q(containerName)} run -- sh -c 'sha256sum $BIN_PATH 2>/dev/null | cut -d\" \" -f1 || true'",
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
                        FileOutputStream(tmpFile).use { output -> input.copyTo(output, 65536) }
                    }
                    tmpFile.setReadable(true, false)
                    val pushRes = runSu(
                        "cat ${q(tmpFile.absolutePath)} | ${q(bin)} --name=${q(containerName)} --stdin run -- sh -c " +
                            "'mkdir -p /usr/local/bin $DATA_DIR /etc/sevensinscode && " +
                            "cat > ${BIN_PATH}.tmp && test -s ${BIN_PATH}.tmp && chmod 755 ${BIN_PATH}.tmp && mv -f ${BIN_PATH}.tmp $BIN_PATH'",
                        40
                    )
                    if (pushRes.exitCode != 0) {
                        return@withContext ProvisionDaemonResult(
                            false,
                            error = "Daemon deploy failed: ${stripAnsi(pushRes.stderr.ifBlank { pushRes.stdout })}"
                        )
                    }
                } finally {
                    tmpFile.delete()
                }
            }
        }

        if (hasBundledSidecar()) {
            val bundledSideSha = bundledSidecarSha()
            val remoteSideSha = runSu(
                "${q(bin)} --name=${q(containerName)} run -- sh -c 'sha256sum $SIDECAR_BIN_PATH 2>/dev/null | cut -d\" \" -f1 || true'",
                10
            ).stdout.trim()
            if (remoteSideSha.isEmpty() || (bundledSideSha.isNotEmpty() && bundledSideSha != remoteSideSha)) {
                onProgress("Deploying infinite-sidecar into $containerName…")
                val tmpSide = File(context.cacheDir, "infinite-sidecar.bin")
                try {
                    context.assets.open(SIDECAR_ASSET).use { input ->
                        FileOutputStream(tmpSide).use { output -> input.copyTo(output, 65536) }
                    }
                    tmpSide.setReadable(true, false)
                    runSu(
                        "cat ${q(tmpSide.absolutePath)} | ${q(bin)} --name=${q(containerName)} --stdin run -- sh -c " +
                            "'mkdir -p $SIDECAR_LIB_DIR && " +
                            "cat > ${SIDECAR_BIN_PATH}.tmp && test -s ${SIDECAR_BIN_PATH}.tmp && chmod 755 ${SIDECAR_BIN_PATH}.tmp && mv -f ${SIDECAR_BIN_PATH}.tmp $SIDECAR_BIN_PATH'",
                        35
                    )
                    val sideVer = bundledSidecarVer()
                    if (sideVer.isNotEmpty()) {
                        runSu(
                            "${q(bin)} --name=${q(containerName)} run -- sh -c \"echo ${sideVer.replace(Regex("[^0-9A-Za-z._-]"), "")} > $SIDECAR_VER_PATH\"",
                            8
                        )
                    }
                } finally {
                    tmpSide.delete()
                }
            }
        }

        if (hasBundledPsiphon()) {
            val bundledPsiSha = bundledPsiphonSha()
            val remotePsiSha = runSu(
                "${q(bin)} --name=${q(containerName)} run -- sh -c 'sha256sum $PSIPHON_BIN_PATH 2>/dev/null | cut -d\" \" -f1 || true'",
                10
            ).stdout.trim()
            if (remotePsiSha.isEmpty() || (bundledPsiSha.isNotEmpty() && bundledPsiSha != remotePsiSha)) {
                onProgress("Deploying psiphon-tunnel-core into $containerName…")
                val tmpPsi = File(context.cacheDir, "psiphon-tunnel-core.bin")
                try {
                    context.assets.open(PSIPHON_ASSET).use { input ->
                        FileOutputStream(tmpPsi).use { output -> input.copyTo(output, 65536) }
                    }
                    tmpPsi.setReadable(true, false)
                    runSu(
                        "cat ${q(tmpPsi.absolutePath)} | ${q(bin)} --name=${q(containerName)} --stdin run -- sh -c " +
                            "'mkdir -p $SIDECAR_LIB_DIR && " +
                            "cat > ${PSIPHON_BIN_PATH}.tmp && test -s ${PSIPHON_BIN_PATH}.tmp && chmod 755 ${PSIPHON_BIN_PATH}.tmp && mv -f ${PSIPHON_BIN_PATH}.tmp $PSIPHON_BIN_PATH'",
                        35
                    )
                } finally {
                    tmpPsi.delete()
                }
            }
        }

        onProgress("Starting sevensinscoded on port $port…")
        val envContent = buildString {
            append("SEVENSINSCODE_BIND=$bindHost:$port\n")
            append("SEVENSINSCODE_CONTAINER_NAME=$containerName\n")
            append("SEVENSINSCODE_HOME=/root\n")
            append("HOME=/root\n")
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

        // An unresponsive daemon is restarted even when nothing on disk changed.
        val forceRestart = if (probeHttpHealth("http://127.0.0.1:$port").ok) 0 else 1
        val startDaemonScript = """
            mkdir -p /etc/sevensinscode $DATA_DIR /root/workspace
            cat << 'ENV_EOF' > $ENV_PATH
$envContent
ENV_EOF
            chmod 600 $ENV_PATH
            STAMP_FILE=$DATA_DIR/running.stamp
            stamp() {
              cat $BIN_PATH $SIDECAR_BIN_PATH $SIDECAR_VER_PATH $PSIPHON_BIN_PATH $ENV_PATH /etc/systemd/system/$SERVICE_NAME 2>/dev/null | sha256sum | cut -d' ' -f1
            }
            unchanged() {
              [ $forceRestart = 0 ] && [ "${'$'}(stamp)" = "${'$'}(cat ${'$'}STAMP_FILE 2>/dev/null)" ]
            }
            if command -v systemctl >/dev/null 2>&1 && [ -S /run/systemd/private ]; then
              cat << 'UNIT_EOF' > /etc/systemd/system/$SERVICE_NAME
$unitContent
UNIT_EOF
              systemctl daemon-reload
              systemctl enable $SERVICE_NAME >/dev/null 2>&1 || true
              if ! { unchanged && systemctl is-active --quiet $SERVICE_NAME; }; then
                systemctl restart $SERVICE_NAME && stamp > ${'$'}STAMP_FILE
              fi
            elif ! { unchanged && pidof sevensinscoded >/dev/null 2>&1; }; then
              pkill -f '$BIN_PATH' 2>/dev/null || true
              sleep 0.3
              set -a; . $ENV_PATH; set +a
              nohup $BIN_PATH > $DATA_DIR/daemon.log 2>&1 </dev/null &
              stamp > ${'$'}STAMP_FILE
            fi
        """.trimIndent()

        val bootRes = runSu(
            "${q(bin)} --name=${q(containerName)} run -- sh -c ${q(startDaemonScript)}",
            25
        )
        if (bootRes.exitCode != 0) {
            return@withContext ProvisionDaemonResult(
                false,
                error = "Failed starting sevensinscoded: ${stripAnsi(bootRes.stderr.ifBlank { bootRes.stdout })}"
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
                error = "sevensinscoded did not respond on $baseUrl. ${stripAnsi(logTail).take(240)}"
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
