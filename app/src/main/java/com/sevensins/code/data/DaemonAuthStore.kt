package com.sevensins.code.data

object DaemonAuthStore {
    @Volatile
    private var activeBaseUrl: String = "http://127.0.0.1:8900"

    @Volatile
    private var activeToken: String = ""

    fun update(baseUrl: String, token: String) {
        activeBaseUrl = baseUrl.trim().trimEnd('/')
        activeToken = token.trim()
    }

    fun clear() {
        activeToken = ""
    }

    fun currentCredentials(): Pair<String, String>? {
        val tok = activeToken
        if (tok.isEmpty()) return null
        return activeBaseUrl to tok
    }
}
