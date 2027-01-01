package com.chipsandmayo.dvrapp.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.net.Camera
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun since(at: Long?, by: String?): String {
    at ?: return ""
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(if (DateUtils.isToday(at)) "HH:mm" else "EEE d MMM HH:mm"))
    return "Since $time" + (by?.let { ", by $it" } ?: "")
}

/** The big switches above the cameras. Green means on for every camera. Anything less is red. */
@Composable
fun Switches(model: Model) {
    val alerts = model.cameras.filter { it.switchable }
    val recorders = model.cameras.filter { it.pausable }
    if (alerts.isEmpty() && recorders.isEmpty()) return
    Column(Modifier.padding(8.dp, 8.dp, 8.dp, 0.dp)) {
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            if (alerts.isNotEmpty()) {
                val off = alerts.filter { !it.alertsOn }
                val last = off.maxByOrNull { it.offSince ?: 0 }
                BigSwitch("Alerts", "OFF", off.size, alerts.size, since(last?.offSince, last?.offBy), "Tap to turn off", "Tap to turn on", model.person?.canSwitch == true, model.switching) { model.setAlerts(it) }
            }
            if (recorders.isNotEmpty()) {
                val off = recorders.filter { it.paused }
                val last = off.maxByOrNull { it.pausedSince ?: 0 }
                BigSwitch("Recording", "PAUSED", off.size, recorders.size, since(last?.pausedSince, last?.pausedBy), "Tap to pause", "Tap to resume", model.person?.canPause == true, model.switching) { model.setRecording(it) }
            }
        }
        model.switchProblem?.let { Text(it, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun RowScope.BigSwitch(name: String, no: String, off: Int, of: Int, since: String, turnOff: String, turnOn: String, allowed: Boolean, busy: Boolean, change: (Boolean) -> Unit) {
    val on = off == 0
    Row(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(if (on) On else Off)
            .toggleable(on, enabled = allowed && !busy, role = Role.Switch, onValueChange = change).padding(12.dp, 10.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp) else Box(Modifier.size(14.dp).background(Color.White, CircleShape))
        Column {
            Text(if (on) "$name ON" else if (off < of) "$name $no on $off of $of" else "$name $no", color = Color.White, fontWeight = FontWeight.Bold)
            if (!on && since.isNotEmpty()) Text(since, color = Color.White, style = MaterialTheme.typography.bodySmall)
            if (allowed) Text(if (on) turnOff else turnOn, color = Color.White, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The same for one camera, on its own screen. */
@Composable
fun CameraSwitches(model: Model, camera: Camera) = Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
    if (camera.switchable) SmallSwitch(if (camera.alertsOn) "Alerts ON" else "Alerts OFF", camera.alertsOn, model.person?.canSwitch == true && !model.switching) { model.setAlerts(it, camera.id) }
    if (camera.pausable) SmallSwitch(if (camera.paused) "Recording PAUSED" else "Recording ON", !camera.paused, model.person?.canPause == true && !model.switching) { model.setRecording(it, camera.id) }
}

@Composable
private fun SmallSwitch(text: String, on: Boolean, enabled: Boolean, change: (Boolean) -> Unit) = Text(
    text,
    Modifier.clip(RoundedCornerShape(24.dp)).background(if (on) On else Off).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).padding(16.dp, 13.dp),
    color = Color.White, fontWeight = FontWeight.Bold,
)
