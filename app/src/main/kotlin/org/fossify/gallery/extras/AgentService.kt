package org.fossify.gallery.extras

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import org.fossify.commons.helpers.isQPlus
import org.fossify.gallery.R
import kotlin.concurrent.thread

/** Keeps the agent working with the screen off, with its progress in a notification. */
class AgentService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.agent), NotificationManager.IMPORTANCE_LOW))
        notifications.createNotificationChannel(NotificationChannel(RESULTS, getString(R.string.agent_results), NotificationManager.IMPORTANCE_HIGH))
        ServiceCompat.startForeground(this, ID, notification(), if (isQPlus()) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (intent?.action == STOP) {
            Agent.stop()
            if (worker == null) finish()
            return START_NOT_STICKY
        }
        if (worker == null) {
            val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "galeryon:agent")
            lock.acquire(MOST_TIME)
            worker = thread(name = "agent", priority = Thread.NORM_PRIORITY - 1) {
                try {
                    Agent.work(applicationContext)
                } finally {
                    if (lock.isHeld) lock.release()
                    handler.post(::finish)
                }
            }
            handler.post(::update)
        }
        return START_NOT_STICKY
    }

    private fun update() {
        if (worker == null) return
        notifications.notify(ID, notification())
        handler.postDelayed(::update, 2000)
    }

    /** Android allows such work for six hours a day. The rest is done by the next run. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Agent.stop()
        finish()
    }

    private fun finish() {
        worker = null
        handler.removeCallbacksAndMessages(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!Agent.state.isBusy) {
            // an older one still there would keep this one silent
            notifications.cancel(ID + 1)
            notifications.notify(ID + 1, notification())
        }
        stopSelf()
    }

    /** Finding nothing more leaves nothing to look through, so this result shows itself on top of the screen. */
    private val isNothingFound get() = !Agent.state.isBusy && Agent.state.expanded?.found?.any { it.cnt == 0 } == true

    private fun notification() = NotificationCompat.Builder(this, if (isNothingFound) RESULTS else CHANNEL).apply {
        if (isNothingFound) priority = NotificationCompat.PRIORITY_HIGH
        val state = Agent.state
        // what a tap opens: the result of this run, or the screen of the agent
        val note = if (state.isBusy) null else AgentNotes.all(this@AgentService).firstOrNull()
        val screen = note?.screen(this@AgentService) ?: Intent(this@AgentService, AgentActivity::class.java)
        setSmallIcon(R.drawable.ic_bell_plain_vector)
        setContentTitle(getString(R.string.agent))
        setContentText(describe(this@AgentService, state))
        if (!state.isBusy) setStyle(NotificationCompat.BigTextStyle().bigText(describe(this@AgentService, state)))
        setContentIntent(PendingIntent.getActivity(this@AgentService, if (note == null) 0 else 2, screen, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        setOnlyAlertOnce(true)
        if (!state.isBusy) {
            setAutoCancel(true)
        } else {
            setOngoing(true)
            setProgress(state.total * Agent.STEPS, state.steps, state.total == 0 || state.phase == Agent.Phase.TAGGING && !state.isLearning)
            val stop = Intent(this@AgentService, AgentService::class.java).setAction(STOP)
            addAction(0, getString(R.string.agent_stop), PendingIntent.getService(this@AgentService, 1, stop, PendingIntent.FLAG_IMMUTABLE))
        }
    }.build()

    private companion object {
        const val CHANNEL = "agent"
        const val RESULTS = "agent_results"
        const val ID = 7301
        const val STOP = "stop"
        const val MOST_TIME = 7 * 3_600_000L
    }
}
