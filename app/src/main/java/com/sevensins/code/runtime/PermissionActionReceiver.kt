package com.sevensins.code.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sevensins.code.data.DaemonAuthStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class PermissionActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_RESOLVE_PERMISSION = "com.sevensins.code.ACTION_RESOLVE_PERMISSION"
        const val EXTRA_RPC_ID = "rpc_id"
        const val EXTRA_OPTION_ID = "option_id"
        const val EXTRA_AUTO_APPROVE = "auto_approve"

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val httpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .build()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RESOLVE_PERMISSION) return
        val rpcId = intent.getStringExtra(EXTRA_RPC_ID)?.takeIf { it.isNotBlank() } ?: return
        val optionId = intent.getStringExtra(EXTRA_OPTION_ID)?.takeIf { it.isNotBlank() } ?: return
        val autoApprove = intent.getBooleanExtra(EXTRA_AUTO_APPROVE, false)

        CoreForegroundService.cancelPermissionNotification(context, rpcId)
        val creds = DaemonAuthStore.currentCredentials() ?: return
        val (baseUrl, token) = creds
        val pending = goAsync()

        Thread {
            try {
                val payload = JSONObject()
                    .put("rpc_id", rpcId)
                    .put("option_id", optionId)
                    .put("auto_approve", autoApprove)
                    .toString()
                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/permission")
                    .header("Authorization", "Bearer $token")
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().close()
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }.start()
    }
}
