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
import dev.pagewatch.ui.App
import dev.pagewatch.ui.PageWatchTheme

class MainActivity : ComponentActivity() {

    /** Monitor id from a tapped notification; the UI opens its detail screen. */
    val openMonitor = mutableStateOf<String?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Alerts.channels(this)
        enableEdgeToEdge()
        openMonitor.value = intent?.getStringExtra("monitor")
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            PageWatchTheme {
                App(openMonitor)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("monitor")?.let { openMonitor.value = it }
    }
}
