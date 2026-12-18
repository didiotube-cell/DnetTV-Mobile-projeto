package br.com.streamhub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/**
 * Mantém o app "vivo" enquanto os downloads rápidos (FastDl) estão rodando, com a notificação de progresso.
 * Sem isso o Android encerra o processo pouco depois de o app ir para o segundo plano.
 */
class DlService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var wl: PowerManager.WakeLock? = null
    private var hadWork = false

    private val tick = object : Runnable {
        override fun run() {
            val act = FastDl.active()
            if (act.isEmpty()) { finish(); return }
            hadWork = true
            var d = 0L
            var t = 0L
            for (j in act) { d += j.done.get(); t += j.total }
            val pct = if (t > 0) (d * 100 / t).toInt() else 0
            val txt = if (act.size > 1) "${act.size} arquivos" else "1 arquivo"
            try {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .notify(NID, build("Baixando $txt", if (t > 0) "$pct%" else "", pct, t <= 0))
            } catch (_: Exception) {}
            h.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        try { startForeground(NID, build("Baixando", "", 0, true)) } catch (_: Exception) {}
        if (wl == null) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dnettv:download").also { it.acquire(3 * 60 * 60 * 1000L) }
            } catch (_: Exception) {}
        }
        h.removeCallbacks(tick)
        h.post(tick)
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun finish() {
        h.removeCallbacks(tick)
        stopForeground(true)
        try { wl?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        wl = null
        if (hadWork) {
            try {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .notify(NID + 1, base("Downloads finalizados", "Toque para assistir sem internet")
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setAutoCancel(true).build())
            } catch (_: Exception) {}
        }
        stopSelf()
    }

    override fun onDestroy() {
        h.removeCallbacks(tick)
        try { wl?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(NotificationChannel(CH, "Downloads", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun base(title: String, text: String): Notification.Builder {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MobileActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return b.setContentTitle(title).setContentText(text).setContentIntent(open)
    }

    private fun build(title: String, text: String, pct: Int, indeterminate: Boolean): Notification =
        base(title, text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct, indeterminate)
            .build()

    companion object {
        private const val CH = "dl"
        private const val NID = 4101
    }
}
