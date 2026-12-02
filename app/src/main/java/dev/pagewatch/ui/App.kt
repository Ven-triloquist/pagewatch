package dev.pagewatch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Navigation as a small route stack: "home", "detail/<id>", "setup", "setup/<id>", "settings", "log".
 */
@Composable
fun App(openMonitor: MutableState<String?>) {
    var stack by rememberSaveable { mutableStateOf(listOf("home")) }
    val route = stack.last()

    fun go(r: String) { stack = stack + r }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun replace(r: String) { stack = stack.dropLast(1) + r }

    LaunchedEffect(openMonitor.value) {
        openMonitor.value?.let { stack = listOf("home", "detail/$it"); openMonitor.value = null }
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
