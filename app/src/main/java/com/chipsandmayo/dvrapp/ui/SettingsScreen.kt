package com.chipsandmayo.dvrapp.ui

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chipsandmayo.dvrapp.BuildConfig
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.alerts.AlertService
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

    if (model.person?.alerts == true || model.alerts) AlertSettings(model)

    Section("Video") {
        Row(Modifier.fillMaxWidth().toggleable(model.showTime, role = Role.Switch) { model.chooseShowTime(it) }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Show the date and time")
            Switch(model.showTime, null)
        }
    }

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

/** Turns alerts on, asking Android for what that needs. */
@Composable
private fun rememberAlertsOn(model: Model): () -> Unit {
    val context = LocalContext.current
    fun on() { model.chooseAlerts(true); if (AlertService.canBeCutOff(context)) AlertService.askToStayOn(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) on() }
    return { if (AlertService.allowed(context)) on() else ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
fun AlertsOffer(model: Model) {
    val on = rememberAlertsOn(model)
    Column(Modifier.padding(8.dp, 8.dp, 8.dp, 0.dp)) {
        Section("Get an alert when something moves?") {
            Text("Your phone shows which camera saw movement, with a picture, even when the app is closed.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(on) { Text("Turn on alerts") }
                OutlinedButton({ model.chooseAlerts(false) }) { Text("Not now") }
            }
        }
    }
}

@Composable
private fun AlertSettings(model: Model) = Section("Motion alerts") {
    val context = LocalContext.current
    val on = rememberAlertsOn(model)
    val connected by AlertService.connected.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(AlertService.allowed(context)) }
    var cutOff by remember { mutableStateOf(AlertService.canBeCutOff(context)) }
    LifecycleResumeEffect(Unit) { allowed = AlertService.allowed(context); cutOff = AlertService.canBeCutOff(context); onPauseOrDispose { } }

    Row(Modifier.fillMaxWidth().toggleable(model.alerts, role = Role.Switch) { if (it) on() else model.chooseAlerts(false) }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("Alert me when something moves")
        Switch(model.alerts, null)
    }
    if (model.alerts) {
        Text(if (connected) "Connected. Alerts arrive even when the app is closed." else "Connecting to the server…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!allowed) {
            Text("Notifications are blocked for CameraDVR on this phone.", color = MaterialTheme.colorScheme.error)
            OutlinedButton({ context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Open notification settings") }
        }
        if (cutOff) {
            Text("Android may delay alerts to save battery while the phone is lying still.", color = MaterialTheme.colorScheme.error)
            OutlinedButton({ AlertService.askToStayOn(context) }) { Text("Allow alerts at any time") }
        }
    }
    Text("Which cameras send alerts is set in CameraDVR on the DVR PC.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
