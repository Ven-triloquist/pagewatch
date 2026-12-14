package dev.pagewatch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pagewatch.R
import dev.pagewatch.Updater

/** Value of the "open" state that leads to Settings (from the update notification). */
const val UPDATES_ROUTE = "#updates"

/**
 * Navigation as a small route stack: "home", "detail/<id>", "setup", "setup/<id>", "settings", "log".
 */
@Composable
fun App(openMonitor: MutableState<String?>) {
    val ctx = LocalContext.current
    var stack by rememberSaveable { mutableStateOf(listOf("home")) }
    val route = stack.last()

    fun go(r: String) { stack = stack + r }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun replace(r: String) { stack = stack.dropLast(1) + r }

    // Opened from the update notification: no pop-up as well. An unsaved monitor in setup is kept;
    // Settings → Updates opens once setup is left.
    var asked by rememberSaveable { mutableStateOf(false) }
    var updatesPending by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openMonitor.value) {
        openMonitor.value?.let {
            if (it == UPDATES_ROUTE) {
                asked = true
                if (route.startsWith("setup")) updatesPending = true else stack = listOf("home", "settings")
                if (Updater.state.value !is Updater.State.Available) Updater.check(ctx)
            } else {
                stack = listOf("home", "detail/$it")
            }
            openMonitor.value = null
        }
    }
    LaunchedEffect(route, updatesPending) {
        if (updatesPending && !route.startsWith("setup")) {
            updatesPending = false
            stack = listOf("home", "settings")
        }
    }

    // Pop-up once per new version, only on the home screen ("Later" keeps it quiet until the next one;
    // tapping outside only closes it for now).
    val up = Updater.state.value
    if (up is Updater.State.Available && !asked && route == "home" && Updater.dismissedVersion(ctx) != up.release.version) {
        LaunchedEffect(up.release.version) { Updater.popupShown(ctx, up.release.version) }
        val notes = up.release.notes.lines().map { it.replace("**", "").trim() }.filter { it.isNotBlank() }.take(3).joinToString("\n")
        AlertDialog(
            onDismissRequest = { asked = true },
            title = { Text(stringResource(R.string.update_dialog_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.update_dialog_text, up.release.version))
                    if (notes.isNotBlank()) Text(notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asked = true
                    if (ctx.packageManager.canRequestPackageInstalls()) Updater.update(ctx, up.release)
                    go("settings")
                }) { Text(stringResource(R.string.update_now)) }
            },
            dismissButton = {
                TextButton(onClick = { asked = true; Updater.dismiss(ctx, up.release.version) }) { Text(stringResource(R.string.later)) }
            },
        )
    }
    BackHandler(enabled = stack.size > 1) { back() }

    when {
        route == "home" -> HomeScreen(
            onOpen = { go("detail/$it") },
            onNew = { go("setup") },
            onSettings = { go("settings") },
        )
        route.startsWith("detail/") -> DetailScreen(
            id = route.removePrefix("detail/"),
            onBack = ::back,
            onEdit = { go("setup/$it") },
        )
        route == "setup" || route.startsWith("setup/") -> SetupScreen(
            editId = route.removePrefix("setup").removePrefix("/").ifEmpty { null },
            onBack = ::back,
            onSaved = { replace("detail/$it") },
        )
        route == "settings" -> SettingsScreen(onBack = ::back, onLog = { go("log") })
        route == "log" -> LogScreen(onBack = ::back)
    }
}
