package dev.pagewatch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.work.WorkManager
import dev.pagewatch.ui.App
import dev.pagewatch.ui.UPDATES_ROUTE
import dev.pagewatch.ui.PageWatchTheme

class MainActivity : ComponentActivity() {

    /** Monitor id from a tapped notification; the UI opens its detail screen. */
    val openMonitor = mutableStateOf<String?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        AppLog.init(this)
        Alerts.channels(this)
        if (savedInstanceState == null) {
            val v = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
            AppLog.i("app opened, version $v · ${AppLog.state(this)}")
        }
        migrate()
        // A downloaded update is deleted once it is installed or abandoned (not while one is running).
        if (Updater.state.value !is Updater.State.Downloading && Updater.state.value != Updater.State.Installing) Updater.cleanup(this)
        Updater.checkNowAndThen(this)
        Scheduler.scheduleAll(this)
        enableEdgeToEdge()
        openMonitor.value = target(intent)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            PageWatchTheme {
                App(openMonitor)
            }
        }
    }

    /** 0.1.x scheduled checks with WorkManager periodic work; 0.2.0 uses exact alarms instead. */
    private fun migrate() {
        val p = getSharedPreferences("app", MODE_PRIVATE)
        if (p.getInt("schema", 1) < 2) {
            WorkManager.getInstance(this).cancelAllWork()
            p.edit().putInt("schema", 2).apply()
        }
    }

    /** Where a tapped notification leads: a monitor's id, or [UPDATES_ROUTE] for Settings → Updates. */
    private fun target(intent: Intent?): String? =
        intent?.getStringExtra("monitor") ?: if (intent?.getBooleanExtra("updates", false) == true) UPDATES_ROUTE else null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        target(intent)?.let { openMonitor.value = it }
    }
}
