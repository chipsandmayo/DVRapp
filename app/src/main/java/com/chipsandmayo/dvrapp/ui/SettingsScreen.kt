package com.chipsandmayo.dvrapp.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.chipsandmayo.dvrapp.BuildConfig
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.net.DataSaver
import com.chipsandmayo.dvrapp.update.UpdateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer)) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
fun SettingsScreen(model: Model) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
    Text("Settings", style = MaterialTheme.typography.headlineSmall)
    Updates()

    Section("Data saver") {
        Text("Uses smaller video when you open one camera or a recording. The camera list always uses it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        for ((value, label) in listOf(DataSaver.Auto to "On mobile data only", DataSaver.Always to "Always", DataSaver.Never to "Never")) {
            Row(Modifier.fillMaxWidth().selectable(model.dataSaver == value, role = Role.RadioButton) { model.chooseDataSaver(value) }.padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RadioButton(model.dataSaver == value, null)
                Text(label)
            }
        }
    }

    Section("Server") {
        Text("Signed in as ${model.person?.name ?: model.lastName}")
        Text(model.client?.address?.let { "Connected through $it" } ?: "Not connected", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ model.changeServer() }) { Text("Change address") }
            OutlinedButton({ model.signOut() }) { Text("Sign out") }
        }
    }
}

@Composable
private fun Updates() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<UpdateManager.Release?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }

    fun run(work: suspend () -> Unit) {
        busy = true
        scope.launch { try { work() } finally { busy = false; progress = null } }
    }

    Section("App updates") {
        Text("Installed version ${BuildConfig.VERSION_NAME}")
        val ready = release
        if (ready == null) Button({
            run {
                state = "Checking…"
                try {
                    val latest = UpdateManager.latest()
                    if (latest.versionCode > BuildConfig.VERSION_CODE) { release = latest; state = "Version ${latest.versionName} is available." } else state = "You have the latest version."
                } catch (e: CancellationException) { throw e } catch (e: Exception) { state = "Couldn't check for updates. Check your internet connection." }
            }
        }, enabled = !busy) { Text("Check for updates") }
        else Button({
            run {
                try {
                    progress = 0f
                    val file = UpdateManager.download(context, ready.apkUrl) { progress = it }
                    state = if (UpdateManager.install(context, file)) "Follow Android's prompts to finish." else "Allow CameraDVR to install apps, then come back and tap Update again."
                } catch (e: CancellationException) { throw e } catch (e: Exception) { state = "The download didn't finish. Try again." }
            }
        }, enabled = !busy) { Text("Update to ${ready.versionName}") }
        state?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        progress?.let { p -> LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) }
        OutlinedButton({
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, UpdateManager.DOWNLOAD_URL), "Share download link"))
        }) { Text("Share download link") }
    }
}
