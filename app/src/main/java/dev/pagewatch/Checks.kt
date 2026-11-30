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

    private fun pending(ctx: Context, id: String) = PendingIntent.getBroadcast(
        ctx, id.hashCode(),
        Intent(ctx, AlarmReceiver::class.java).setAction(ACTION).putExtra("id", id),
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
        val pi = pending(ctx, m.id)
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        prefs(ctx).edit().putLong(m.id, at).apply()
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
        val m = Store.get(id) ?: return
        if (!m.enabled) return
        // Plan the next one straight away, so a failing check never breaks the chain.
        Scheduler.schedule(ctx, m, fromNow = true)
        Scheduler.runNow(ctx, id)
    }
}

/** Re-plans alarms after a restart or an app update (alarms do not survive those). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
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
            val start = SystemClock.elapsedRealtime()
            val now = System.currentTimeMillis()
            fun took() = SystemClock.elapsedRealtime() - start
            val result = try {
                val o = Runner.check(ctx, m)
                CheckResult(now, o.total, o.pages, m.op.test(o.total, m.threshold), null, o.perPage.joinToString(" + "), took())
            } catch (e: ScanException) {
                CheckResult(now, 0, 0, false, e.code, e.detail, took())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                CheckResult(now, 0, 0, false, e.message ?: e.javaClass.simpleName, null, took())
            }
            var alert: String? = null
            var problem: String? = null
            Store.update(m.id) { cur ->
                val failures = if (result.error != null) cur.failures + 1 else 0
                val met = if (result.error != null) cur.lastMet else result.met
                if (result.error == null) {
                    if (result.met && cur.lastMet != true) alert = Texts.met(ctx, cur, result.count)
                    else if (!result.met && cur.lastMet == true && cur.notifyWhenOver) alert = Texts.over(ctx, cur, result.count)
                } else if (failures == 3) {
                    problem = Texts.error(ctx, result.error)
                }
                cur.copy(lastMet = met, failures = failures, history = (listOf(result) + cur.history).take(HISTORY))
            }
            alert?.let { Alerts.show(ctx, m, it, problem = false) }
            problem?.let { Alerts.show(ctx, m, it, problem = true) }
        } finally {
            withContext(Dispatchers.Main) { Store.running.remove(m.id) }
        }
    }
}

object Alerts {
    const val CH_ALERTS = "alerts"
    const val CH_PROBLEMS = "problems"
    const val CH_RUNNING = "running"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, ctx.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_PROBLEMS, ctx.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_RUNNING, ctx.getString(R.string.channel_running), NotificationManager.IMPORTANCE_MIN))
    }

    fun show(ctx: Context, m: Monitor, text: String, problem: Boolean) {
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        channels(ctx)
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
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(m.id.hashCode() + if (problem) 1 else 0, n)
    }
}

/** Texts shared by notifications and screens. */
object Texts {
    fun labels(m: Monitor): String = m.picks.joinToString(" + ") { it.label }

    fun condition(m: Monitor): String = "${labels(m)} ${m.op.symbol} ${m.threshold}"

    fun met(ctx: Context, m: Monitor, count: Int) =
        ctx.getString(R.string.alert_met, count, labels(m), condition(m))

    fun over(ctx: Context, m: Monitor, count: Int) =
        ctx.getString(R.string.alert_over, count, labels(m), condition(m))

    fun error(ctx: Context, code: String?): String = when (code) {
        "no_items" -> ctx.getString(R.string.err_no_items)
        "timeout" -> ctx.getString(R.string.err_timeout)
        null -> ""
        else -> ctx.getString(R.string.err_other, code)
    }

    fun interval(ctx: Context, min: Int): String =
        if (min < 60) ctx.getString(R.string.every_min, min) else ctx.getString(R.string.every_hours, min / 60)
}
