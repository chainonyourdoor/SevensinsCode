package com.sevensins.code.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("sevensinscode_prefs", Context.MODE_PRIVATE)

    fun loadPrefs(): UserPrefs = UserPrefs(
        selectedContainer = prefs.getString("selected_container", "").orEmpty(),
        androidStorageMode = AndroidStorageMode.fromWire(prefs.getString("storage_mode", "ro")),
        daemonUrlOverride = prefs.getString("daemon_url_override", "").orEmpty(),
        themeMode = ThemeMode.fromWire(prefs.getString("theme_mode", "system")),
        dynamicColor = prefs.getBoolean("dynamic_color", true),
        themePalette = ThemePalette.fromWire(prefs.getString("theme_palette", "blue")),
        appFontFamily = AppFontFamily.fromWire(prefs.getString("app_font_family", "app")),
        codeFontFamily = CodeFontFamily.fromWire(prefs.getString("code_font_family", "jetbrains")),
        progressBarStyle = ProgressBarStyle.fromWire(prefs.getString("progress_bar_style", "squiggly")),
        chatDensity = ChatDensity.fromWire(prefs.getString("chat_density", "comfortable")),
        chatFontSizeSp = prefs.getFloat("chat_font_sp", 15f),
        codeFontSizeSp = prefs.getFloat("code_font_sp", 12f),
        hideScreenPreview = prefs.getBoolean("hide_screen_preview", false),
        ttsAutoSpeak = prefs.getBoolean("tts_auto_speak", false),
        ttsSpeechRate = prefs.getFloat("tts_speech_rate", 1.0f),
        pinnedSessionIds = prefs.getStringSet("pinned_sessions", emptySet()).orEmpty().toSet(),
        archivedSessionIds = prefs.getStringSet("archived_sessions", emptySet()).orEmpty().toSet()
    )

    fun savePrefs(p: UserPrefs) {
        prefs.edit()
            .putString("selected_container", p.selectedContainer)
            .putString("storage_mode", p.androidStorageMode.wireName)
            .putString("daemon_url_override", p.daemonUrlOverride)
            .putString("theme_mode", p.themeMode.wireName)
            .putBoolean("dynamic_color", p.dynamicColor)
            .putString("theme_palette", p.themePalette.wireName)
            .putString("app_font_family", p.appFontFamily.wireName)
            .putString("code_font_family", p.codeFontFamily.wireName)
            .putString("progress_bar_style", p.progressBarStyle.wireName)
            .putString("chat_density", p.chatDensity.wireName)
            .putFloat("chat_font_sp", p.chatFontSizeSp)
            .putFloat("code_font_sp", p.codeFontSizeSp)
            .putBoolean("hide_screen_preview", p.hideScreenPreview)
            .putBoolean("tts_auto_speak", p.ttsAutoSpeak)
            .putFloat("tts_speech_rate", p.ttsSpeechRate)
            .putStringSet("pinned_sessions", p.pinnedSessionIds)
            .putStringSet("archived_sessions", p.archivedSessionIds)
            .apply()
    }

    fun loadSavedAnswers(): List<SavedAnswerItem> {
        val raw = prefs.getString("saved_answers_json", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SavedAnswerItem(
                            id = o.optString("id", "saved-$i"),
                            sessionId = o.optString("sessionId", ""),
                            sessionTitle = o.optString("sessionTitle", "Chat"),
                            content = o.optString("content", ""),
                            savedAt = o.optLong("savedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveSavedAnswers(items: List<SavedAnswerItem>) {
        val arr = JSONArray()
        items.take(200).forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("sessionId", item.sessionId)
                    .put("sessionTitle", item.sessionTitle)
                    .put("content", item.content)
                    .put("savedAt", item.savedAt)
            )
        }
        prefs.edit().putString("saved_answers_json", arr.toString()).apply()
    }

    fun exportBackupJson(): String {
        val p = loadPrefs()
        val saved = loadSavedAnswers()
        val savedArr = JSONArray()
        saved.forEach {
            savedArr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("sessionId", it.sessionId)
                    .put("sessionTitle", it.sessionTitle)
                    .put("content", it.content)
                    .put("savedAt", it.savedAt)
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("themeMode", p.themeMode.wireName)
            .put("dynamicColor", p.dynamicColor)
            .put("themePalette", p.themePalette.wireName)
            .put("appFontFamily", p.appFontFamily.wireName)
            .put("codeFontFamily", p.codeFontFamily.wireName)
            .put("progressBarStyle", p.progressBarStyle.wireName)
            .put("chatDensity", p.chatDensity.wireName)
            .put("chatFontSizeSp", p.chatFontSizeSp.toDouble())
            .put("codeFontSizeSp", p.codeFontSizeSp.toDouble())
            .put("hideScreenPreview", p.hideScreenPreview)
            .put("ttsAutoSpeak", p.ttsAutoSpeak)
            .put("ttsSpeechRate", p.ttsSpeechRate.toDouble())
            .put("androidStorageMode", p.androidStorageMode.wireName)
            .put("savedAnswers", savedArr)
            .toString(2)
    }

    fun importBackupJson(raw: String): Result<Unit> = runCatching {
        val obj = JSONObject(raw)
        val cur = loadPrefs()
        val next = cur.copy(
            themeMode = ThemeMode.fromWire(obj.optString("themeMode", cur.themeMode.wireName)),
            dynamicColor = obj.optBoolean("dynamicColor", cur.dynamicColor),
            themePalette = ThemePalette.fromWire(obj.optString("themePalette", cur.themePalette.wireName)),
            appFontFamily = AppFontFamily.fromWire(obj.optString("appFontFamily", cur.appFontFamily.wireName)),
            codeFontFamily = CodeFontFamily.fromWire(obj.optString("codeFontFamily", cur.codeFontFamily.wireName)),
            progressBarStyle = ProgressBarStyle.fromWire(obj.optString("progressBarStyle", cur.progressBarStyle.wireName)),
            chatDensity = ChatDensity.fromWire(obj.optString("chatDensity", cur.chatDensity.wireName)),
            chatFontSizeSp = obj.optDouble("chatFontSizeSp", cur.chatFontSizeSp.toDouble()).toFloat().coerceIn(13f, 19f),
            codeFontSizeSp = obj.optDouble("codeFontSizeSp", cur.codeFontSizeSp.toDouble()).toFloat().coerceIn(10f, 16f),
            hideScreenPreview = obj.optBoolean("hideScreenPreview", cur.hideScreenPreview),
            ttsAutoSpeak = obj.optBoolean("ttsAutoSpeak", cur.ttsAutoSpeak),
            ttsSpeechRate = obj.optDouble("ttsSpeechRate", cur.ttsSpeechRate.toDouble()).toFloat().coerceIn(0.6f, 1.8f),
            androidStorageMode = AndroidStorageMode.fromWire(obj.optString("androidStorageMode", cur.androidStorageMode.wireName))
        )
        savePrefs(next)
        val savedArr = obj.optJSONArray("savedAnswers")
        if (savedArr != null) {
            val list = buildList {
                for (i in 0 until savedArr.length()) {
                    val o = savedArr.optJSONObject(i) ?: continue
                    add(
                        SavedAnswerItem(
                            id = o.optString("id", "saved-$i"),
                            sessionId = o.optString("sessionId", ""),
                            sessionTitle = o.optString("sessionTitle", "Chat"),
                            content = o.optString("content", ""),
                            savedAt = o.optLong("savedAt", 0L)
                        )
                    )
                }
            }
            saveSavedAnswers(list)
        }
    }

    fun loadDaemonCache(): CachedDaemonSession = CachedDaemonSession(
        containerName = prefs.getString("cache_container", "").orEmpty(),
        baseUrl = prefs.getString("cache_url", "").orEmpty(),
        token = prefs.getString("cache_token", "").orEmpty(),
        deployedSha = prefs.getString("cache_sha", "").orEmpty()
    )

    fun saveDaemonCache(c: CachedDaemonSession) {
        prefs.edit()
            .putString("cache_container", c.containerName)
            .putString("cache_url", c.baseUrl)
            .putString("cache_token", c.token)
            .putString("cache_sha", c.deployedSha)
            .apply()
    }

    fun clearDaemonCache() {
        prefs.edit()
            .remove("cache_container")
            .remove("cache_url")
            .remove("cache_token")
            .remove("cache_sha")
            .apply()
    }
}
