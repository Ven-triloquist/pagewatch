package dev.pagewatch.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pagewatch.AppLog
import dev.pagewatch.R

/** The diagnostic log, newest first, with Save to Downloads, Share and Clear. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lines = remember(tick) { AppLog.read().lines().filter { it.isNotBlank() }.reversed().take(1500) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.log)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { tick++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.reload)) }
                    IconButton(onClick = {
                        val text = AppLog.header(ctx) + "\n" + AppLog.read()
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.takeLast(90_000))
                        ctx.startActivity(Intent.createChooser(send, null))
                    }) { Icon(Icons.Default.Share, stringResource(R.string.share)) }
                    IconButton(onClick = { AppLog.clear(); tick++ }) { Icon(Icons.Default.Delete, stringResource(R.string.clear_log)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Column(Modifier.fillMaxWidth().background(Gradients.header).padding(16.dp)) {
                Text(stringResource(R.string.log_hint), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.bodyMedium)
                Button(
                    onClick = {
                        val name = AppLog.saveToDownloads(ctx)
                        Toast.makeText(
                            ctx,
                            if (name != null) ctx.getString(R.string.log_saved, name) else ctx.getString(R.string.log_not_saved),
                            Toast.LENGTH_LONG,
                        ).show()
                    },
                    modifier = Modifier.padding(top = 10.dp),
                ) { Text(stringResource(R.string.save_downloads)) }
            }
            if (lines.isEmpty()) {
                Text(stringResource(R.string.log_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(lines) { line ->
                    val bad = line.contains("FAILED") || line.contains("NOT ") || line.contains("BLOCKED") || line.contains("DOZE") || line.contains("error")
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .background(if (bad) Brand.Coral.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                }
            }
        }
    }
}
