package com.webridge.app.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.webridge.app.MainActivity
import com.webridge.app.R

/**
 * 下载期间挂一个前台通知，避免锁屏后被系统回收。
 * 不做实际工作，任务跑在 Application 的协程里。
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, build("准备中"))
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private fun build(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL,
                getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) }
            nm.createNotificationChannel(channel)
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL = "download"
        private const val NOTIF_ID = 4101

        fun start(context: Context) {
            runCatching {
                val i = Intent(context, KeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, KeepAliveService::class.java)) }
        }

        /** 更新通知里的进度文案。 */
        fun update(context: Context, text: String) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.notify(NOTIF_ID, Notification.Builder(context, CHANNEL)
                    .setContentTitle(context.getString(R.string.notif_title))
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setOngoing(true)
                    .build())
            }
        }
    }
}
