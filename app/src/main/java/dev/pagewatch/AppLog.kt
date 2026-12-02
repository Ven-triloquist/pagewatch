package dev.pagewatch

import android.Manifest
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostic log in the app's own files (never sent anywhere). Settings → Log shows it and can
 * save it to Downloads, so a failing background check can be explained afterwards.
 * Two files of up to ~300 KB each: when the current one is full it becomes the old one.
 */
object AppLog {
    private const val MAX = 300_000L
    private var dir: File? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun time(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))

    fun init(ctx: Context) {
        if (dir == null) dir = ctx.applicationContext.filesDir
    }

    private fun file() = File(dir, "log.txt")
    private fun old() = File(dir, "log.old.txt")

    @Synchronized
    fun i(msg: String) {
        val d = dir ?: return
        runCatching {
            val f = File(d, "log.txt")
            if (f.length() > MAX) { old().delete(); f.renameTo(old()) }
            file().appendText("${fmt.format(Date())}  $msg\n")
        }
    }

    /** Whole log, oldest first. */
    @Synchronized
    fun read(): String = runCatching {
        (if (old().exists()) old().readText() else "") + (if (file().exists()) file().readText() else "")
    }.getOrDefault("")

    @Synchronized
    fun clear() {
        file().delete(); old().delete()
    }

    /** Saves the log as a text file in Downloads; returns the file name, or null if that failed. */
    fun saveToDownloads(ctx: Context): String? = runCatching {
        val name = "pagewatch-log-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".txt"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { it.write((header(ctx) + "\n" + read()).toByteArray()) }
        name
    }.getOrNull()

    /** App version and phone, for the top of a saved log. */
    fun header(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        return "PageWatch $v · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n${state(ctx)}\n"
    }

    /** Everything about the phone that can stop or delay a background check, in one line. */
    fun state(ctx: Context): String {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val type = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val blocked = when (cm.restrictBackgroundStatus) {
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "data saver ON"
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "data saver on, app allowed"
            else -> "data saver off"
        }
        val notif = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val alertsCh = nm.getNotificationChannel(Alerts.CH_ALERTS)?.importance
        return listOf(
            "screen " + if (pm.isInteractive) "on" else "off",
            if (pm.isDeviceIdleMode) "DOZE" else "not dozing",
            if (pm.isPowerSaveMode) "battery saver ON" else "battery saver off",
            "battery optimisation " + if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) "off (good)" else "ON",
            "network $type" + (if (validated) " ok" else " NOT validated") + (if (cm.isActiveNetworkMetered) " metered" else ""),
            blocked,
            "notifications " + (if (notif && nm.areNotificationsEnabled()) "allowed" else "BLOCKED") +
                (if (alertsCh == NotificationManager.IMPORTANCE_NONE) ", alert channel OFF" else ""),
        ).joinToString(" · ")
    }
}
