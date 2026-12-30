package com.sevensins.code.data

import android.content.Context

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("sevensinscode_prefs", Context.MODE_PRIVATE)

    fun loadPrefs(): UserPrefs = UserPrefs(
        selectedContainer = prefs.getString("selected_container", "").orEmpty(),
        androidStorageMode = AndroidStorageMode.fromWire(prefs.getString("storage_mode", "ro")),
        daemonUrlOverride = prefs.getString("daemon_url_override", "").orEmpty()
    )

    fun savePrefs(p: UserPrefs) {
        prefs.edit()
            .putString("selected_container", p.selectedContainer)
            .putString("storage_mode", p.androidStorageMode.wireName)
            .putString("daemon_url_override", p.daemonUrlOverride)
            .apply()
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
