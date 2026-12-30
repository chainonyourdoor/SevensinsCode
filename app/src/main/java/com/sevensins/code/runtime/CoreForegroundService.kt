package com.sevensins.code.runtime

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.sevensins.code.MainActivity
import com.sevensins.code.R
import com.sevensins.code.data.PermissionRequest

class CoreForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "sevensinscode_engine"
        private const val APPROVAL_CHANNEL_ID = "sevensinscode_approvals"
        private const val ALERT_CHANNEL_ID = "sevensinscode_alerts"
        private const val NOTIF_ID = 2091
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_BODY = "body"
        private const val EXTRA_BUSY = "busy"

        private val lock = Any()
        private val activeReasons = LinkedHashMap<String, Pair<String, String>>()

        private fun canPostNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }

        private fun ensureApprovalChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    APPROVAL_CHANNEL_ID,
                    "SevensinsCode Approvals",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { setShowBadge(true) }
            )
        }

        private fun ensureAlertChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    ALERT_CHANNEL_ID,
                    "SevensinsCode Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }

        private fun permissionNotifId(rpcId: String): Int =
            42000 + (rpcId.hashCode() and 0x7FFF)

        @SuppressLint("MissingPermission")
        fun showPermissionNotification(context: Context, req: PermissionRequest) {
            if (!canPostNotifications(context)) return
            ensureApprovalChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPi = PendingIntent.getActivity(
                context,
                permissionNotifId(req.rpcId),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = req.toolTitle.ifBlank { req.toolName.ifBlank { "Approval Needed" } }
            val detail = req.toolDetail.ifBlank { title }
            val builder = NotificationCompat.Builder(context, APPROVAL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_agy_mark)
                .setContentTitle("Approval: $title")
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentPi)

            req.options.take(3).forEach { opt ->
                val actionIntent = Intent(context, PermissionActionReceiver::class.java).apply {
                    action = PermissionActionReceiver.ACTION_RESOLVE_PERMISSION
                    putExtra(PermissionActionReceiver.EXTRA_RPC_ID, req.rpcId)
                    putExtra(PermissionActionReceiver.EXTRA_OPTION_ID, opt.optionId)
                    putExtra(
                        PermissionActionReceiver.EXTRA_AUTO_APPROVE,
                        opt.kind == "allow_always" || opt.optionId == "allow_always"
                    )
                }
                val actionPi = PendingIntent.getBroadcast(
                    context,
                    ("${req.rpcId}:${opt.optionId}").hashCode(),
                    actionIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, opt.name.take(24), actionPi)
            }
            runCatching {
                NotificationManagerCompat.from(context).notify(permissionNotifId(req.rpcId), builder.build())
            }
        }

        fun cancelPermissionNotification(context: Context, rpcId: String) {
            if (rpcId.isBlank()) return
            runCatching {
                NotificationManagerCompat.from(context).cancel(permissionNotifId(rpcId))
            }
        }

        @SuppressLint("MissingPermission")
        fun showAgentAlertNotification(context: Context, title: String, body: String): Result<Unit> {
            if (!canPostNotifications(context)) {
                return Result.failure(IllegalStateException("POST_NOTIFICATIONS permission not granted"))
            }
            ensureAlertChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val notifId = 52000 + ((System.currentTimeMillis() % 10000L).toInt())
            val pi = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_agy_mark)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            return runCatching {
                NotificationManagerCompat.from(context).notify(notifId, notif)
            }
        }

        fun acquire(context: Context, reason: String, title: String, body: String, busy: Boolean) {
            synchronized(lock) { activeReasons[reason] = title to body }
            startOrUpdate(context, title, body, busy)
        }

        fun release(context: Context, reason: String) {
            val remaining: Pair<String, String>? = synchronized(lock) {
                if (activeReasons.remove(reason) == null) return
                activeReasons.values.lastOrNull()
            }
            if (remaining != null) {
                startOrUpdate(context, remaining.first, remaining.second, true)
            } else {
                runCatching { context.stopService(Intent(context, CoreForegroundService::class.java)) }
            }
        }

        private fun startOrUpdate(context: Context, title: String, body: String, busy: Boolean) {
            val intent = Intent(context, CoreForegroundService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_BODY, body)
                putExtra(EXTRA_BUSY, busy)
            }
            runCatching { context.startForegroundService(intent) }
                .onFailure { runCatching { context.startService(intent) } }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SevensinsCode Engine", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "SevensinsCode"
        val body = intent?.getStringExtra(EXTRA_BODY) ?: "Linux engine active"
        val busy = intent?.getBooleanExtra(EXTRA_BUSY, false) ?: false
        updateWakeLock(busy)
        startForeground(NOTIF_ID, buildNotification(title, body, busy))
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        updateWakeLock(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateWakeLock(hold: Boolean) {
        if (hold) {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sevensinscode:turn")
                wakeLock?.setReferenceCounted(false)
            }
            if (wakeLock?.isHeld == false) wakeLock?.acquire(30 * 60 * 1000L)
        } else if (wakeLock?.isHeld == true) {
            runCatching { wakeLock?.release() }
        }
    }

    private fun buildNotification(title: String, body: String, busy: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_agy_mark)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
        if (busy) {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }
}
