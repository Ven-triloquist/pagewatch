package dev.pagewatch.ui

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Intent
import android.net.Uri
import android.os.LocaleList
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.pagewatch.Alerts
import dev.pagewatch.R

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onLog: () -> Unit) {
    val ctx = LocalContext.current
    // Re-read permission states when coming back from the system screens.
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    @Suppress("UNUSED_VARIABLE") val readTick = tick

    val lm = ctx.getSystemService(LocaleManager::class.java)
    val current = lm.applicationLocales.toLanguageTags().substringBefore('-').ifEmpty { null }
    val notificationsOn = Alerts.allowed(ctx)
    val batteryFree = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState())) {
            Section(stringResource(R.string.language))
            listOf(null to R.string.lang_system, "en" to R.string.lang_en, "nl" to R.string.lang_nl).forEach { (tag, label) ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        lm.applicationLocales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
                    }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = current == tag, onClick = null)
                    Text(stringResource(label), Modifier.padding(start = 12.dp))
                }
            }

            Spacer(Modifier.height(24.dp))
            Section(stringResource(R.string.background))
            Status(
                ok = notificationsOn,
                text = stringResource(if (notificationsOn) R.string.notif_on else R.string.notif_off),
                action = stringResource(R.string.open_settings),
            ) {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
            OutlinedButton(
                onClick = {
                    if (!Alerts.test(ctx)) Toast.makeText(ctx, ctx.getString(R.string.notif_off), Toast.LENGTH_LONG).show()
                },
                modifier = Modifier.padding(top = 4.dp),
            ) { Text(stringResource(R.string.test_notification)) }
            Spacer(Modifier.height(12.dp))
            Status(
                ok = batteryFree,
                text = stringResource(if (batteryFree) R.string.battery_on else R.string.battery_off),
                action = stringResource(R.string.allow),
            ) {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
            }

            Spacer(Modifier.height(24.dp))
            Section(stringResource(R.string.log))
            Text(stringResource(R.string.log_body), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onLog, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.open_log)) }

            Spacer(Modifier.height(24.dp))
            Section(stringResource(R.string.updates))
            Text(stringResource(R.string.updates_body, version), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL))) },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text(stringResource(R.string.get_update)) }

            Spacer(Modifier.height(24.dp))
            Section(stringResource(R.string.about))
            Text(stringResource(R.string.about_body, version), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Latest release on GitHub (private repo: opens in the browser where you are signed in). */
private const val RELEASES_URL = "https://github.com/Ven-triloquist/pagewatch/releases/latest"

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Status(ok: Boolean, text: String, action: String, onAction: () -> Unit) {
    Column {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
        if (!ok) OutlinedButton(onClick = onAction, modifier = Modifier.padding(top = 4.dp)) { Text(action) }
    }
}
