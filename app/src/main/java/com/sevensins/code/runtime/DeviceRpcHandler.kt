package com.sevensins.code.runtime

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

object DeviceRpcHandler {
    private const val MAX_OUTPUT_BYTES = 16_384

    suspend fun handle(context: Context, method: String, params: JSONObject): Pair<Boolean, String> {
        return when (method) {
            "android_shell" -> runShell(params)
            "android_device_info" -> collectDeviceInfo(context)
            "android_notify" -> postNotification(context, params)
            "android_clipboard" -> handleClipboard(context, params)
            "android_open_url" -> openUrl(context, params)
            else -> false to "Unsupported Android device RPC method: $method"
        }
    }

    private suspend fun runShell(params: JSONObject): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val command = params.optString("command", "").trim()
        if (command.isEmpty()) return@withContext false to "Missing required 'command' parameter"
        val access = params.optString("access", "normal").lowercase(Locale.US)
        val timeoutSecs = params.optLong("timeout_secs", 30L).coerceIn(5L, 180L)
        val argv = if (access == "root") listOf("su", "-c", command) else listOf("sh", "-c", command)
        val process = try {
            ProcessBuilder(argv).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            return@withContext false to "Failed launching ${argv.first()}: ${t.message ?: t.javaClass.simpleName}"
        }
        val buffer = ByteArrayOutputStream()
        var truncated = false
        val readerThread = Thread {
            runCatching {
                val chunk = ByteArray(2048)
                process.inputStream.use { input ->
                    while (true) {
                        val n = input.read(chunk)
                        if (n <= 0) break
                        val rem = MAX_OUTPUT_BYTES - buffer.size()
                        if (rem > 0) {
                            buffer.write(chunk, 0, minOf(n, rem))
                            if (n > rem) truncated = true
                        } else {
                            truncated = true
                        }
                    }
                }
            }
        }.apply { start() }

        val finished = runCatching { process.waitFor(timeoutSecs, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) {
            runCatching { process.destroyForcibly() }
            runCatching { readerThread.join(500) }
            val partial = buffer.toString(Charsets.UTF_8.name()).trim()
            return@withContext false to "Timed out after ${timeoutSecs}s" + if (partial.isNotEmpty()) "\n$partial" else ""
        }
        runCatching { readerThread.join(1500) }
        val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
        val out = buffer.toString(Charsets.UTF_8.name()).trimEnd().ifEmpty { "(no output)" }
        val body = buildString {
            append(out)
            if (truncated) append("\n...[truncated]")
            if (exitCode != 0) append("\n[exit_code=$exitCode]")
        }
        (exitCode == 0) to body
    }

    private fun collectDeviceInfo(context: Context): Pair<Boolean, String> {
        val info = JSONObject()
        info.put("manufacturer", Build.MANUFACTURER)
        info.put("brand", Build.BRAND)
        info.put("model", Build.MODEL)
        info.put("device", Build.DEVICE)
        info.put("android_release", Build.VERSION.RELEASE)
        info.put("sdk_int", Build.VERSION.SDK_INT)
        info.put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
        runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            if (bm != null) {
                info.put("battery_percent", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                info.put("battery_charging", bm.isCharging)
            }
        }
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mem = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mem)
                info.put("ram_total_mb", mem.totalMem / (1024L * 1024L))
                info.put("ram_available_mb", mem.availMem / (1024L * 1024L))
                info.put("low_memory", mem.lowMemory)
            }
        }
        return true to info.toString(2)
    }

    private fun postNotification(context: Context, params: JSONObject): Pair<Boolean, String> {
        val title = params.optString("title", "SevensinsCode").ifBlank { "SevensinsCode" }
        val body = params.optString("body", "").ifBlank { "Agent update" }
        return CoreForegroundService.showAgentAlertNotification(context, title, body).fold(
            onSuccess = { true to "Notification posted: $title" },
            onFailure = { err -> false to "Notification failed: ${err.message}" }
        )
    }

    private suspend fun handleClipboard(context: Context, params: JSONObject): Pair<Boolean, String> =
        withContext(Dispatchers.Main) {
            val action = params.optString("action", "read").lowercase(Locale.US)
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return@withContext false to "ClipboardManager unavailable"
            if (action == "write") {
                val text = params.optString("text", "")
                cm.setPrimaryClip(ClipData.newPlainText("SevensinsCode", text))
                true to "Wrote ${text.length} chars to clipboard"
            } else {
                val clip = cm.primaryClip
                val text = if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                } else ""
                true to text.ifEmpty { "(clipboard empty)" }
            }
        }

    private suspend fun openUrl(context: Context, params: JSONObject): Pair<Boolean, String> =
        withContext(Dispatchers.Main) {
            val url = params.optString("url", "").trim()
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                return@withContext false to "Only http:// and https:// URLs are allowed"
            }
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true to "Opened $url"
            }.getOrElse { err -> false to "Failed to open URL: ${err.message}" }
        }
}
