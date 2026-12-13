package io.github.mopedg.nasdrop.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.mopedg.nasdrop.core.Transfer
import io.github.mopedg.nasdrop.core.TransferKind
import io.github.mopedg.nasdrop.core.TransferStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps the app alive while uploads/downloads run, even when the user leaves the app,
 * and shows the progress as a notification.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class TransferService : Service() {
    private val scope = MainScope()
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(emptyList()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (observer == null) {
            val manager = (application as NasDropApplication).state.transfers
            observer = scope.launch {
                manager.items.sample(500).collect { items ->
                    if (items.none { it.status.isActive }) {
                        finish(items)
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(items))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ limits dataSync services to 6h per day.
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun finish(items: List<Transfer>) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val failed = items.count { it.status == TransferStatus.FAILED }
        val uploaded = items.count { it.status == TransferStatus.DONE && it.kind == TransferKind.UPLOAD }
        if (failed > 0 || uploaded > 0) {
            val text = buildList {
                if (uploaded > 0) add(if (uploaded == 1) "1 Datei hochgeladen" else "$uploaded Dateien hochgeladen")
                if (failed > 0) add("$failed fehlgeschlagen")
            }.joinToString(", ")
            val done = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_nasdrop)
                .setContentTitle("NasDrop")
                .setContentText(text)
                .setContentIntent(openAppIntent())
                .setAutoCancel(true)
                .build()
            getSystemService(NotificationManager::class.java).notify(DONE_NOTIFICATION_ID, done)
        }
        stopSelf()
    }

    private fun buildNotification(items: List<Transfer>): Notification {
        val active = items.filter { it.status.isActive }
        val total = active.sumOf { it.totalBytes.coerceAtLeast(0) }
        val done = active.sumOf { it.doneBytes }
        val uploads = active.count { it.kind == TransferKind.UPLOAD }
        val title = when {
            active.isEmpty() -> "Übertragung startet …"
            uploads == active.size -> if (uploads == 1) "Lade 1 Datei hoch" else "Lade $uploads Dateien hoch"
            uploads == 0 -> if (active.size == 1) "Lade 1 Datei herunter" else "Lade ${active.size} Dateien herunter"
            else -> "${active.size} Übertragungen"
        }
        val running = active.firstOrNull { it.status == TransferStatus.RUNNING }
        val retrying = active.firstOrNull { it.status == TransferStatus.WAITING_RETRY }
        val text = when {
            retrying != null && running == null -> "Verbindung unterbrochen – versuche es gleich erneut"
            running != null -> running.name
            else -> "Wartet …"
        }
        val percent = if (total > 0) ((done * 100) / total).toInt() else 0
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nasdrop)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent, total <= 0)
            .setContentIntent(openAppIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Übertragungen", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Fortschritt beim Hoch- und Herunterladen"
                },
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "transfers"
        private const val NOTIFICATION_ID = 1
        private const val DONE_NOTIFICATION_ID = 2

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java))
            }
        }
    }
}
