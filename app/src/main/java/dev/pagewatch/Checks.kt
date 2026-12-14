package dev.pagewatch

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Scheduling: one exact alarm per monitor (fires on time, also when the phone is idle).
 * The alarm starts [CheckService], a short foreground service, so the app and the page
 * renderer stay awake while the page is checked. WorkManager is only a fallback for when
 * Android refuses to start the service.
 */
object Scheduler {
    private const val ACTION = "dev.pagewatch.CHECK"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("schedule", Context.MODE_PRIVATE)

    /** When the next check of this monitor is due (0 = none). */
    fun nextAt(ctx: Context, id: String): Long = prefs(ctx).getLong(id, 0)

    private fun pending(ctx: Context, id: String, at: Long = 0) = PendingIntent.getBroadcast(
        ctx, id.hashCode(),
        Intent(ctx, AlarmReceiver::class.java).setAction(ACTION).putExtra("id", id).putExtra("at", at),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Next check: one interval after the last one (or soon, if that moment has passed). */
    fun schedule(ctx: Context, m: Monitor, fromNow: Boolean = false) {
        if (!m.enabled) { cancel(ctx, m.id); return }
        val now = System.currentTimeMillis()
        val interval = m.intervalMin.coerceAtLeast(5) * 60_000L
        val base = if (fromNow) now else (m.last?.time ?: now)
        val at = (base + interval).coerceAtLeast(now + 30_000)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, m.id, at)
        val exact = am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        prefs(ctx).edit().putLong(m.id, at).apply()
        AppLog.i("[${m.name}] next check at ${AppLog.time(at)}" + if (exact) "" else " (exact alarms NOT allowed, may be late)")
    }

    fun cancel(ctx: Context, id: String) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, id))
        prefs(ctx).edit().remove(id).apply()
    }

    fun scheduleAll(ctx: Context) {
        Store.init(ctx)
        val wm = WorkManager.getInstance(ctx)
        Store.all().forEach {
            wm.cancelUniqueWork("monitor-${it.id}") // periodic work from 0.1.x
            schedule(ctx, it)
        }
    }

    /** Runs a check now: as a foreground service, or via WorkManager if Android does not allow that. */
    fun runNow(ctx: Context, id: String) {
        try {
            ctx.startForegroundService(Intent(ctx, CheckService::class.java).putExtra("id", id))
        } catch (e: Exception) {
            AppLog.i("could not start the check service (${e.javaClass.simpleName}: ${e.message}); using the job scheduler instead")
            val req = OneTimeWorkRequestBuilder<CheckWorker>()
                .setInputData(workDataOf("id" to id))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("now-$id", ExistingWorkPolicy.KEEP, req)
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        Store.init(ctx)
        AppLog.init(ctx)
        val m = Store.get(id) ?: return
        val planned = intent.getLongExtra("at", 0)
        val late = if (planned > 0) " (planned ${AppLog.time(planned)}, ${(System.currentTimeMillis() - planned) / 1000} s late)" else ""
        AppLog.i("[${m.name}] alarm$late")
        if (!m.enabled) return
        // Plan the next one straight away, so a failing check never breaks the chain.
        Scheduler.schedule(ctx, m, fromNow = true)
        Scheduler.runNow(ctx, id)
    }
}

/** Re-plans alarms after a restart or an app update (alarms do not survive those). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AppLog.init(ctx)
        AppLog.i("${intent.action?.substringAfterLast('.')}: planning checks again")
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updater.cleanup(ctx)
        Scheduler.scheduleAll(ctx)
    }
}

/** Short foreground service that runs queued checks one after the other, then stops. */
class CheckService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.init(this)
        AppLog.init(this)
        Alerts.channels(this)
        val n = Notification.Builder(this, Alerts.CH_RUNNING)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(getString(R.string.checking))
            .setOngoing(true)
            .build()
        startForeground(0x5057, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        intent?.getStringExtra("id")?.let { queue.trySend(it) }
        if (!started) {
            started = true
            scope.launch {
                while (true) {
                    val id = withTimeoutOrNullSafe { queue.receive() } ?: break
                    val m = Store.get(id) ?: continue
                    if (id in Store.running) continue
                    Checks.run(this@CheckService, m)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    /** Waits up to 3 s for more work, so back-to-back alarms share one service run. */
    private suspend fun <T> withTimeoutOrNullSafe(block: suspend () -> T): T? =
        kotlinx.coroutines.withTimeoutOrNull(3_000) { block() }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Fallback when the foreground service may not be started. */
class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext)
        AppLog.init(applicationContext)
        AppLog.i("check started by the job scheduler (fallback)")
        val id = inputData.getString("id") ?: return Result.failure()
        val m = Store.get(id) ?: return Result.success()
        Checks.run(applicationContext, m)
        return Result.success()
    }
}

object Checks {
    private const val HISTORY = 60

    /** Saved or toggled: plan the next alarm. */
    fun schedule(ctx: Context, m: Monitor) = Scheduler.schedule(ctx, m)

    fun cancel(ctx: Context, id: String) = Scheduler.cancel(ctx, id)

    fun checkNow(ctx: Context, id: String) = Scheduler.runNow(ctx, id)

    suspend fun run(ctx: Context, m: Monitor) {
        withContext(Dispatchers.Main) { Store.running.add(m.id) }
        try {
            AppLog.init(ctx)
            AppLog.i("[${m.name}] check starts · ${AppLog.state(ctx)}")
            val start = SystemClock.elapsedRealtime()
            val now = System.currentTimeMillis()
            fun took() = SystemClock.elapsedRealtime() - start
            val prev = m.lastGood
            val result = try {
                var o = Runner.check(ctx, m)
                // "Changes": a walk that reached fewer pages than last time is more likely a page that
                // did not load than a shorter list, so check once more before reporting a change.
                if (m.op.change && prev != null && o.pages < prev.pages && o.total != prev.count) {
                    AppLog.i("[${m.name}] only ${o.pages} pages this time (last time ${prev.pages}); checking again")
                    o = Runner.check(ctx, m)
                }
                CheckResult(now, o.total, o.pages, m.op.test(o.total, m.threshold, prev?.count), null, o.perPage.joinToString(" + "), took())
            } catch (e: ScanException) {
                CheckResult(now, 0, 0, false, e.code, e.detail, took())
            } catch (e: kotlinx.coroutines.CancellationException) {
                AppLog.i("[${m.name}] check was stopped (${e.message})")
                throw e
            } catch (e: Exception) {
                CheckResult(now, 0, 0, false, e.message ?: e.javaClass.simpleName, null, took())
            }
            AppLog.i(
                "[${m.name}] " + (if (result.error == null) "result ${result.count} (${result.detail}) on ${result.pages} pages"
                else "FAILED ${result.error}: ${result.detail}") + " in ${result.durationMs / 1000} s"
            )
            var alert: String? = null
            var problem: String? = null
            var why = ""
            Store.update(m.id) { cur ->
                val failures = if (result.error != null) cur.failures + 1 else 0
                val met = if (result.error != null) cur.lastMet else result.met
                if (result.error == null) {
                    val before = cur.lastGood?.count
                    when {
                        cur.op.change && result.met -> { alert = Texts.changed(ctx, cur, before ?: 0, result.count); why = "changed from $before to ${result.count}" }
                        cur.op.change -> why = if (before == null) "first count, kept as the starting point" else "no change ($before)"
                        result.met && cur.lastMet != true -> { alert = Texts.met(ctx, cur, result.count); why = "condition now met" }
                        result.met && cur.repeatWhileMet -> { alert = Texts.met(ctx, cur, result.count); why = "condition still met (notify every check)" }
                        result.met -> why = "condition still met; already notified, repeat is off"
                        cur.lastMet == true && cur.notifyWhenOver -> { alert = Texts.over(ctx, cur, result.count); why = "condition no longer met" }
                        else -> why = "condition not met"
                    }
                } else if (failures == 3) {
                    problem = Texts.error(ctx, result.error)
                    why = "3 failures in a row"
                } else {
                    why = "failure $failures in a row"
                }
                cur.copy(lastMet = met, failures = failures, history = (listOf(result) + cur.history).take(HISTORY))
            }
            val shown = alert?.let { Alerts.show(ctx, m, it, problem = false) } ?: problem?.let { Alerts.show(ctx, m, it, problem = true) }
            AppLog.i("[${m.name}] $why; " + when (shown) {
                null -> "no notification"
                true -> "notification shown"
                false -> "notification NOT shown: notifications are blocked for PageWatch"
            })
            // Piggyback: at most every 12 h, look for a new PageWatch version and notify once.
            runCatching { Updater.backgroundCheck(ctx) }
        } finally {
            withContext(Dispatchers.Main) { Store.running.remove(m.id) }
        }
    }
}

object Alerts {
    const val CH_ALERTS = "alerts"
    const val CH_PROBLEMS = "problems"
    const val CH_RUNNING = "running"
    const val CH_UPDATES = "updates"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, ctx.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_PROBLEMS, ctx.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_RUNNING, ctx.getString(R.string.channel_running), NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_UPDATES, ctx.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** True when notifications from PageWatch can appear at all (permission, app switch and alert channel). */
    fun allowed(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            nm.areNotificationsEnabled() &&
            nm.getNotificationChannel(CH_ALERTS)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** "PageWatch X is available": tapping it opens Settings → Updates. False if notifications are blocked. */
    fun update(ctx: Context, version: String): Boolean {
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        channels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return false
        val open = PendingIntent.getActivity(
            ctx, 0x5550,
            Intent(ctx, MainActivity::class.java).putExtra("updates", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = ctx.getString(R.string.update_banner, version)
        val n = Notification.Builder(ctx, CH_UPDATES)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(0xFF00A389.toInt())
            .setContentTitle(ctx.getString(R.string.update_dialog_title))
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(0x5550, n)
        return true
    }

    /** Test from Settings: shows a sample alert; false if notifications are blocked. */
    fun test(ctx: Context): Boolean {
        val sample = Monitor("test", "PageWatch", "", 15, "", emptyList(), emptyList(), null, Op.GE, 1, false, 1, false, true, false)
        val ok = show(ctx, sample, ctx.getString(R.string.test_notification_text), problem = false)
        AppLog.i("test notification: " + if (ok) "shown" else "NOT shown, notifications are blocked")
        return ok
    }

    /** Returns false if the notification could not be shown (notifications blocked). */
    fun show(ctx: Context, m: Monitor, text: String, problem: Boolean): Boolean {
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        channels(ctx)
        if (!ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return false
        val open = PendingIntent.getActivity(
            ctx, m.id.hashCode(),
            Intent(ctx, MainActivity::class.java).putExtra("monitor", m.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, if (problem) CH_PROBLEMS else CH_ALERTS)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(0xFF00A389.toInt())
            .setContentTitle(m.name)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(m.id.hashCode() + if (problem) 1 else 0, n)
        return true
    }
}

/** Texts shared by notifications and screens. */
object Texts {
    fun labels(m: Monitor): String = m.picks.joinToString(" + ") { it.label }

    fun condition(ctx: Context, m: Monitor): String = when (m.op) {
        Op.CHANGES -> ctx.getString(R.string.cond_changes, labels(m))
        Op.RISES -> ctx.getString(R.string.cond_rises, labels(m))
        Op.FALLS -> ctx.getString(R.string.cond_falls, labels(m))
        else -> "${labels(m)} ${m.op.symbol} ${m.threshold}"
    }

    fun changed(ctx: Context, m: Monitor, from: Int, to: Int) =
        ctx.getString(R.string.alert_changed, labels(m), from, to)

    fun met(ctx: Context, m: Monitor, count: Int) =
        ctx.getString(R.string.alert_met, count, labels(m), condition(ctx, m))

    fun over(ctx: Context, m: Monitor, count: Int) =
        ctx.getString(R.string.alert_over, count, labels(m), condition(ctx, m))

    fun error(ctx: Context, code: String?): String = when (code) {
        "no_items" -> ctx.getString(R.string.err_no_items)
        "timeout" -> ctx.getString(R.string.err_timeout)
        null -> ""
        else -> ctx.getString(R.string.err_other, code)
    }

    fun interval(ctx: Context, min: Int): String =
        if (min < 60) ctx.getString(R.string.every_min, min) else ctx.getString(R.string.every_hours, min / 60)
}
