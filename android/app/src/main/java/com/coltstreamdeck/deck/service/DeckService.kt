package com.coltstreamdeck.deck.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import android.content.pm.ServiceInfo
import com.coltstreamdeck.deck.MainActivity
import com.coltstreamdeck.deck.R
import com.coltstreamdeck.deck.core.DeckRepository
import com.coltstreamdeck.deck.core.model.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val CHANNEL_ID = "coltdeck_connection"
private const val NOTIFICATION_ID = 4201

/**
 * Keeps host sockets alive while the deck is not in the foreground.
 *
 * Android will freeze background network work aggressively, and a deck that
 * silently stops reacting is worse than one that is obviously off - so the
 * connection lives in a foreground service whose notification doubles as a
 * live status readout (which hosts are up, whether Claude is waiting on you).
 */
class DeckService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private lateinit var repo: DeckRepository

    override fun onCreate() {
        super.onCreate()
        repo = DeckRepository.get(this)
        createChannel()
        // API 34 requires the foreground service type at the call site, not just
        // in the manifest; ServiceCompat handles the older signatures.
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Starting…", null),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
        watchState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        repo.onAppForeground()
        // Restart if the system kills us: a deck should come back on its own.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        watcher?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun watchState() {
        watcher = scope.launch {
            repo.hostStatuses.collectLatest { statuses ->
                val connected = statuses.values.filter { it.state == ConnectionState.CONNECTED }
                val pending = repo.permissions.value.size
                val title = when {
                    connected.isEmpty() -> "No host connected"
                    connected.size == 1 -> "Connected to ${connected.first().host.name}"
                    else -> "Connected to ${connected.size} hosts"
                }
                val detail = when {
                    pending > 0 -> "$pending permission request${if (pending == 1) "" else "s"} waiting"
                    else -> statuses.values.joinToString(" · ") { "${it.host.name}: ${label(it.state)}" }
                }
                notify(title, detail)
            }
        }
    }

    private fun label(state: ConnectionState): String = when (state) {
        ConnectionState.CONNECTED -> "up"
        ConnectionState.CONNECTING -> "connecting"
        ConnectionState.UNAUTHORIZED -> "token rejected"
        ConnectionState.ERROR -> "error"
        ConnectionState.DISCONNECTED -> "down"
    }

    private fun notify(title: String, detail: String?) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(title, detail))
    }

    private fun buildNotification(title: String, detail: String?): Notification {
        val openFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            openFlags,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, DeckService::class.java).apply { action = ACTION_STOP },
            openFlags,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(detail)
            .setSmallIcon(R.drawable.ic_deck_notification)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, "Disconnect", stop)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Deck connection",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows which machines the deck is connected to."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_STOP = "com.coltstreamdeck.deck.STOP"

        fun start(context: Context) {
            val intent = Intent(context, DeckService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DeckService::class.java))
        }
    }
}
