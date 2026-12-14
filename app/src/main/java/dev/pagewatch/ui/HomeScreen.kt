package dev.pagewatch.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.pagewatch.Alerts
import dev.pagewatch.Checks
import dev.pagewatch.Monitor
import dev.pagewatch.R
import dev.pagewatch.Scheduler
import dev.pagewatch.Store
import dev.pagewatch.Texts
import dev.pagewatch.Updater
import java.util.Date

@SuppressLint("BatteryLife")
@Composable
fun HomeScreen(onOpen: (String) -> Unit, onNew: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val v = Store.version.intValue // redraw on every change
    val monitors = Store.all()
    val notifOk = rememberOnResume { Alerts.allowed(ctx) }
    val batteryFree = rememberOnResume { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }

    Scaffold(
        topBar = {
            Box(Modifier.fillMaxWidth().background(Gradients.header).statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 20.dp)) {
                Column(Modifier.align(Alignment.CenterStart)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    val met = monitors.count { it.last?.met == true && it.last?.error == null }
                    Text(
                        if (monitors.isEmpty()) stringResource(R.string.tagline)
                        else stringResource(R.string.summary, monitors.size, met),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
                IconButton(onClick = onSettings, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = Color.White)
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNew,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(stringResource(R.string.new_monitor), fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 16.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            (Updater.state.value as? Updater.State.Available)?.let { up ->
                item { Banner(stringResource(R.string.update_banner, up.release.version), onClick = onSettings) }
            }
            if (!notifOk && monitors.isNotEmpty()) item {
                Banner(stringResource(R.string.notif_banner)) {
                    ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                }
            }
            if (!batteryFree && monitors.isNotEmpty()) item {
                Banner(stringResource(R.string.battery_banner)) {
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
                }
            }
            if (monitors.isEmpty()) item { Empty() }
            items(monitors, key = { it.id }) { m -> MonitorCard(m, onClick = { onOpen(m.id) }) }
        }
    }
}

/** Value re-read every time the screen comes back (e.g. from a system settings screen). */
@Composable
fun <T> rememberOnResume(read: () -> T): T {
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return remember(tick) { read() }
}

@Composable
private fun Banner(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Gradients.warn).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Warning, null, tint = Color.White)
        Spacer(Modifier.width(12.dp))
        Text(text, color = Color.White, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Empty() {
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(Gradients.header), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Search, null, Modifier.size(48.dp), tint = Color.White)
        }
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

fun stateBrush(m: Monitor, running: Boolean = false): Brush {
    val last = m.last
    return when {
        !m.enabled -> Gradients.paused
        last == null -> Gradients.fresh
        last.error != null -> Gradients.error
        last.met -> Gradients.met
        else -> Gradients.waiting
    }
}

/** The colourful monitor card: gradient by state, big count, condition, mini chart. */
@Composable
fun MonitorCard(m: Monitor, onClick: (() -> Unit)?) {
    val ctx = LocalContext.current
    val running = m.id in Store.running
    val last = m.last
    val white = Color.White
    val soft = Color.White.copy(alpha = 0.82f)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(stateBrush(m, running))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = white)
                Text(
                    (Uri.parse(m.url).host ?: m.url).removePrefix("www.") + " · " + Texts.interval(ctx, m.intervalMin),
                    style = MaterialTheme.typography.bodySmall, color = soft,
                )
            }
            if (onClick != null) {
                Switch(
                    checked = m.enabled,
                    onCheckedChange = { on ->
                        val next = m.copy(enabled = on)
                        Store.save(next)
                        Checks.schedule(ctx, next)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = white, checkedTrackColor = white.copy(alpha = 0.35f), checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = white.copy(alpha = 0.8f), uncheckedTrackColor = Color.Black.copy(alpha = 0.2f), uncheckedBorderColor = white.copy(alpha = 0.5f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (last == null || last.error != null) "–" else last.count.toString(),
                style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Black, color = white,
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(Texts.condition(LocalContext.current, m), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = white)
                Text(
                    when {
                        running -> stringResource(R.string.checking)
                        last == null -> stringResource(R.string.never_checked)
                        else -> stringResource(
                            R.string.checked_ago,
                            DateUtils.getRelativeTimeSpanString(last.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
                        )
                    },
                    style = MaterialTheme.typography.bodySmall, color = soft,
                )
                val next = Scheduler.nextAt(ctx, m.id)
                if (m.enabled && next > 0 && !running) {
                    Text(
                        stringResource(R.string.next_check, DateFormat.getTimeFormat(ctx).format(Date(next))),
                        style = MaterialTheme.typography.bodySmall, color = soft,
                    )
                }
            }
            if (running) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = white)
            else StateChip(m)
        }
        val counts = m.history.take(16).reversed()
        if (counts.size >= 2) {
            Spacer(Modifier.height(12.dp))
            Sparkline(counts.map { if (it.error != null) null else it.count }, if (m.op.change) null else m.threshold)
        }
    }
}

@Composable
fun StateChip(m: Monitor) {
    val last = m.last
    val text = when {
        !m.enabled -> stringResource(R.string.state_paused)
        last == null -> stringResource(R.string.state_new)
        last.error != null -> stringResource(R.string.state_error)
        last.met -> stringResource(R.string.state_met)
        else -> stringResource(R.string.state_not_met)
    }
    Text(
        text,
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.22f)).padding(horizontal = 12.dp, vertical = 6.dp),
        color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
    )
}

/** Small white bar chart of recent counts (null = failed check), with the threshold as a line. */
@Composable
private fun Sparkline(values: List<Int?>, threshold: Int?) {
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val max = (values.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(threshold ?: 0).coerceAtLeast(1).toFloat()
        val slot = size.width / values.size
        val barW = slot * 0.6f
        values.forEachIndexed { i, v ->
            val h = if (v == null) 3f else (v / max * size.height).coerceAtLeast(3f)
            drawRoundRect(
                color = if (v == null) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.75f),
                topLeft = Offset(i * slot + (slot - barW) / 2, size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(3f, 3f),
            )
        }
        if (threshold != null) {
            val y = size.height - threshold / max * size.height
            drawLine(Color.White.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 2f,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        }
    }
}
