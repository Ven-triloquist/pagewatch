package dev.pagewatch.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pagewatch.R
import dev.pagewatch.Updater

/** Settings → Updates: check, download and install a new version from inside the app. */
@Composable
fun UpdateSection(version: String) {
    val ctx = LocalContext.current
    val st = Updater.state.value
    // Re-read when coming back from "Install unknown apps".
    val mayInstall = rememberOnResume { ctx.packageManager.canRequestPackageInstalls() }

    Text(stringResource(R.string.updates_body, version), style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(8.dp))
    when (st) {
        is Updater.State.Available -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Gradients.fresh).padding(16.dp),
        ) {
            Text(stringResource(R.string.update_available, st.release.version), color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            val notes = st.release.notes.lines().filter { it.isNotBlank() }.take(6).joinToString("\n").take(600)
            if (notes.isNotBlank()) {
                Text(notes.replace("**", ""), color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
            if (!mayInstall) {
                Text(stringResource(R.string.allow_installs), color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
            Button(
                onClick = {
                    if (ctx.packageManager.canRequestPackageInstalls()) Updater.update(ctx, st.release)
                    else ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)))
                },
                modifier = Modifier.padding(top = 10.dp),
            ) { Text(stringResource(if (mayInstall) R.string.update_now else R.string.allow_installs_button)) }
        }
        is Updater.State.Downloading -> Column {
            Text(stringResource(R.string.downloading_update, st.release.version, st.percent), style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        Updater.State.Installing -> Busy(stringResource(R.string.installing_update))
        Updater.State.Checking -> Busy(stringResource(R.string.checking_updates))
        Updater.State.UpToDate -> {
            Text(stringResource(R.string.up_to_date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(onClick = { Updater.check(ctx) }, modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.check_updates)) }
        }
        is Updater.State.Failed -> {
            Text(stringResource(R.string.update_failed, st.message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { Updater.check(ctx) }, modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.check_updates)) }
        }
        Updater.State.Idle -> Button(onClick = { Updater.check(ctx) }) { Text(stringResource(R.string.check_updates)) }
    }
    TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.RELEASES))) }) {
        Text(stringResource(R.string.open_github))
    }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
