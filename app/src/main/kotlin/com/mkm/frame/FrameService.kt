package com.mkm.frame

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Keeps the app alive (and the CPU awake) while a video is being prepared in the background. */
class FrameService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build(this, intent?.getStringExtra("text") ?: "جاري التجهيز…", intent?.getIntExtra("pct", -1) ?: -1, ongoing = true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        if (wake == null) wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mkmframe:prepare").apply { acquire(3 * 60 * 60 * 1000L) }
        return START_NOT_STICKY
    }

    override fun onDestroy() { runCatching { wake?.release() }; super.onDestroy() }

    companion object {
        private const val CH = "prepare"; private const val ID = 7; private const val DONE_ID = 8

        private fun channel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, "تجهيز الفيديو", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel("done", "انتهاء التجهيز", NotificationManager.IMPORTANCE_DEFAULT))
        }

        private fun build(ctx: Context, text: String, pct: Int, ongoing: Boolean): Notification {
            channel(ctx)
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Builder(ctx, if (ongoing) CH else "done")
                .setSmallIcon(R.drawable.ic_stat_frame)
                .setContentTitle("MKM Frame").setContentText(text)
                .setContentIntent(open).setOngoing(ongoing).setOnlyAlertOnce(true).setAutoCancel(!ongoing)
                .apply { if (ongoing) setProgress(100, pct.coerceAtLeast(0), pct < 0) else setTimeoutAfter(60_000) }
                .build()
        }

        fun start(ctx: Context, text: String) {
            ctx.startForegroundService(Intent(ctx, FrameService::class.java).putExtra("text", text))
        }
        private var lastPct = -2
        fun progress(ctx: Context, text: String, pct: Int) {
            if (pct == lastPct) return; lastPct = pct
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx, text, pct, true)) }
        }
        fun finish(ctx: Context, text: String) {
            lastPct = -2
            ctx.stopService(Intent(ctx, FrameService::class.java))
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(DONE_ID, build(ctx, text, -1, false)) }
        }
    }
}
