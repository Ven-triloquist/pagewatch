package dev.pagewatch.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pagewatch.CheckResult
import dev.pagewatch.Checks
import dev.pagewatch.R
import dev.pagewatch.Store
import dev.pagewatch.Texts
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(id: String, onBack: () -> Unit, onEdit: (String) -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val v = Store.version.intValue
    val m = Store.get(id)
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(m == null) { if (m == null) onBack() }
    if (m == null) return

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { onEdit(id) }) { Icon(Icons.Default.Edit, stringResource(R.string.edit)) }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { MonitorCard(m, onClick = null) }
            item {
                Button(
                    onClick = { Checks.checkNow(ctx, id) },
                    enabled = id !in Store.running,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Icon(Icons.Default.Refresh, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.check_now), fontWeight = FontWeight.SemiBold)
                }
            }
            if (!m.enabled) item {
                Text(stringResource(R.string.paused_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (m.history.size >= 2) item {
                Panel {
                    Text(stringResource(R.string.chart_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Chart(m.history.take(30).reversed(), if (m.op.change) null else m.threshold)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Legend(Brand.Mint, stringResource(R.string.state_met))
                        Legend(Brand.Sky, stringResource(R.string.state_not_met))
                        Legend(Brand.Coral, stringResource(R.string.state_error))
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.history),
                    Modifier.padding(top = 8.dp, start = 4.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                )
            }
            if (m.history.isEmpty()) item {
                Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(m.history) { r -> HistoryRow(r) }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_body, m.name)) },
            confirmButton = {
                TextButton(onClick = {
                    Checks.cancel(ctx, id)
                    Store.delete(id)
                    confirmDelete = false
                    onBack()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(18.dp),
    ) { content() }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Bars per check (oldest left), coloured by outcome, with the threshold as a dashed line. */
@Composable
private fun Chart(results: List<CheckResult>, threshold: Int?) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val max = (results.filter { it.error == null }.maxOfOrNull { it.count } ?: 0).coerceAtLeast(threshold ?: 0).coerceAtLeast(1)
    Row {
        Column(Modifier.height(140.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(max.toString(), style = MaterialTheme.typography.labelSmall, color = label)
            Text("0", style = MaterialTheme.typography.labelSmall, color = label)
        }
        Spacer(Modifier.width(8.dp))
        Canvas(Modifier.weight(1f).height(140.dp)) {
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 2f)
            val slot = size.width / results.size.coerceAtLeast(8)
            val barW = slot * 0.62f
            results.forEachIndexed { i, r ->
                val color = when {
                    r.error != null -> Brand.Coral
                    r.met -> Brand.Mint
                    else -> Brand.Sky
                }
                val h = if (r.error != null) 8f else (r.count.toFloat() / max * size.height).coerceAtLeast(6f)
                drawRoundRect(color, Offset(i * slot + (slot - barW) / 2, size.height - h), Size(barW, h), CornerRadius(6f, 6f))
            }
            if (threshold != null) {
                val y = size.height - threshold.toFloat() / max * size.height
                drawLine(Brand.Amber, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
            }
        }
    }
}

@Composable
private fun HistoryRow(r: CheckResult) {
    val ctx = LocalContext.current
    val time = DateFormat.getMediumDateFormat(ctx).format(Date(r.time)) + " " + DateFormat.getTimeFormat(ctx).format(Date(r.time))
    val (icon, color) = when {
        r.error != null -> Icons.Default.Warning to Brand.Coral
        r.met -> Icons.Default.Check to Brand.Mint
        else -> Icons.Default.Close to Brand.Sky
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = color)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(time, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            val secs = if (r.durationMs > 0) " · " + stringResource(R.string.took_seconds, (r.durationMs + 500) / 1000) else ""
            Text(
                if (r.error != null) Texts.error(ctx, r.error) + secs
                else stringResource(R.string.history_pages, r.pages) + secs,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            r.detail?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
            }
        }
        if (r.error == null) Text(r.count.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
    }
}
