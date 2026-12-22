package proveit.android

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.app.PendingIntent.FLAG_UPDATE_CURRENT
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import proveit.Plan
import proveit.Session
import proveit.Words

/**
 * The running time outside of the app, and the few things it says by itself.
 *
 * Android counts the time in the notification, so the app can sleep. From
 * Android 16 on it is also a chip in the status bar.
 */
object Notices {
    const val RUNNING = 1
    private const val DONE = 2; private const val REMIND = 3
    private const val RED = 0xFFD6361F.toInt()

    fun prepare(app: Context) {
        val all = NotificationManagerCompat.from(app)
        // Without a sound: it is there the whole session.
        all.createNotificationChannel(NotificationChannel("session", "running session", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false); setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        all.createNotificationChannel(NotificationChannel("done", "timer is over", NotificationManager.IMPORTANCE_HIGH))
        all.createNotificationChannel(NotificationChannel("remind", "reminders", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun open(app: Context) = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT)
    private fun builder(app: Context, channel: String) = NotificationCompat.Builder(app, channel).setSmallIcon(R.drawable.dot).setColor(RED).setContentIntent(open(app)).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    /** null means a voice chat before the session. */
    fun running(app: Context, session: Session?, tag: String?, now: Long): Notification = builder(app, "session").apply {
        setOngoing(true); setOnlyAlertOnce(true); setSilent(true)
        setCategory(NotificationCompat.CATEGORY_STOPWATCH)
        setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        setContentTitle(tag ?: session?.plan?.mode?.name?.lowercase() ?: "proveit")
        if (session == null) { setContentText("voice"); setShowWhen(false); return@apply }
        setRequestPromotedOngoing(true)
        val ran = session.running(now); val end = session.timerEnd
        when {
            session.isPaused -> {
                val shown = Words.length(if (session.plan.mode == Plan.Mode.TIMER) session.reading(now).shown else ran)
                setShowWhen(false); setContentText("paused at $shown"); setShortCriticalText("paused")
            }
            end != null -> { setWhen(end); setUsesChronometer(true); setChronometerCountDown(true) }
            // A pomodoro changes direction again and again, so it shows the whole running time, as on the iPhone.
            else -> { setWhen(now - (ran * 1000).toLong()); setUsesChronometer(true) }
        }
    }.build()

    /** Shows what the session is, or takes it away, and sets the alarm for its end. */
    fun show(app: App, session: Session?, tag: String?, now: Long) {
        when {
            TalkService.running -> TalkService.refresh(app)
            session == null -> NotificationManagerCompat.from(app).cancel(RUNNING)
            else -> post(app, RUNNING, running(app, session, tag, now))
        }
        alarm(app, Alarm.END, session?.timerEnd)
    }

    fun done(app: Context, tag: String?) = post(app, DONE, builder(app, "done").setContentTitle("done").setContentText(tag).setCategory(NotificationCompat.CATEGORY_ALARM).setAutoCancel(true).build())
    fun remind(app: Context) = post(app, REMIND, builder(app, "remind").setContentTitle("proveit???").setCategory(NotificationCompat.CATEGORY_REMINDER).setAutoCancel(true).build())
    fun clear(app: Context) = NotificationManagerCompat.from(app).run { cancel(DONE); cancel(REMIND) }

    fun allowed(app: Context) = NotificationManagerCompat.from(app).areNotificationsEnabled()

    private fun post(app: Context, id: Int, what: Notification) {
        // Without permission nothing is shown, and nothing else changes.
        try { NotificationManagerCompat.from(app).notify(id, what) } catch (_: SecurityException) {}
    }

    fun remindAt(app: Context, at: Long?) = alarm(app, Alarm.REMIND, at)

    private fun alarm(app: Context, what: String, at: Long?) {
        val clock = app.getSystemService(AlarmManager::class.java)
        val ring = PendingIntent.getBroadcast(app, 0, Intent(app, Alarm::class.java).setAction(what), FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT)
        if (at == null) return clock.cancel(ring)
        // Also while the phone sleeps. Before Android 13 somebody can take the exact ones away.
        if (Build.VERSION.SDK_INT < 31 || clock.canScheduleExactAlarms()) clock.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
        else clock.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
    }
}

/** Rings at the end of a timer and for a reminder. Android starts the app for it if it has to. */
class Alarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val model = (context.applicationContext as App).model
        when (intent.action) { END -> model.alarm(); REMIND -> model.remindNow() }
    }
    companion object { const val END = "end"; const val REMIND = "remind" }
}

/** Alarms are gone after a restart, and wrong after a journey. Making the model sets them again. */
class Restarted : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { (context.applicationContext as App).model.run { changed(); reloaded() } }
}
