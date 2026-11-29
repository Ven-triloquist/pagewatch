package dev.pagewatch

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Notification
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext)
        val id = inputData.getString("id") ?: return Result.failure()
        val m = Store.get(id) ?: return Result.success()
        if (!m.enabled && !inputData.getBoolean("manual", false)) return Result.success()
        Checks.run(applicationContext, m)
        return Result.success()
    }
}

object Checks {
    private const val HISTORY = 40

    fun schedule(ctx: Context, m: Monitor) {
        val wm = WorkManager.getInstance(ctx)
        val name = "monitor-${m.id}"
        if (!m.enabled) { wm.cancelUniqueWork(name); return }
        val req = PeriodicWorkRequestBuilder<CheckWorker>(m.intervalMin.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
            .setInputData(workDataOf("id" to m.id))
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setInitialDelay(m.intervalMin.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context, id: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork("monitor-$id")
    }

    fun checkNow(ctx: Context, id: String) {
        val req = OneTimeWorkRequestBuilder<CheckWorker>()
            .setInputData(workDataOf("id" to id, "manual" to true))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("now-$id", ExistingWorkPolicy.KEEP, req)
    }

    suspend fun run(ctx: Context, m: Monitor) {
        withContext(Dispatchers.Main) { Store.running.add(m.id) }
        try {
            val now = System.currentTimeMillis()
            val result = try {
                val o = Runner.check(ctx, m)
                CheckResult(now, o.total, o.pages, m.op.test(o.total, m.threshold), null)
            } catch (e: ScanException) {
                CheckResult(now, 0, 0, false, e.code)
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                CheckResult(now, 0, 0, false, "timeout")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                CheckResult(now, 0, 0, false, e.message ?: e.javaClass.simpleName)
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
    private const val CH_ALERTS = "alerts"
    private const val CH_PROBLEMS = "problems"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, ctx.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_PROBLEMS, ctx.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_DEFAULT))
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
