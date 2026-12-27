package com.chipsandmayo.dvrapp.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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

private fun since(camera: Camera): String {
    val at = camera.offSince ?: return ""
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(if (DateUtils.isToday(at)) "HH:mm" else "EEE d MMM HH:mm"))
    return "Since $time" + (camera.offBy?.let { ", by $it" } ?: "")
}

/** The big switch above the cameras. Green means every camera's alerts are on. Anything less is red. */
@Composable
fun AlertsSwitch(model: Model) {
    val mine = model.cameras.filter { it.switchable }
    if (mine.isEmpty()) return
    val off = mine.filter { !it.alertsOn }
    val on = off.isEmpty()
    val allowed = model.person?.canSwitch == true
    Column(Modifier.padding(8.dp, 8.dp, 8.dp, 0.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) On else Off)
                .toggleable(on, enabled = allowed && !model.switching, role = Role.Switch) { model.setAlerts(it) }.padding(16.dp, 12.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            if (model.switching) CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp) else Box(Modifier.size(16.dp).background(Color.White, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(if (on) "Alerts are ON" else if (off.size < mine.size) "Alerts are OFF on ${off.size} of ${mine.size} cameras" else "Alerts are OFF", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                val more = if (on) "" else since(off.maxBy { it.offSince ?: 0 })
                Text(listOf(more, if (!allowed) "" else if (on) "Tap to turn off" else "Tap to turn on").filter { it.isNotEmpty() }.joinToString(". "), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        model.switchProblem?.let { Text(it, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error) }
    }
}

/** The same for one camera, on its own screen. */
@Composable
fun CameraSwitch(model: Model, camera: Camera) {
    if (!camera.switchable) return
    Text(
        if (camera.alertsOn) "Alerts ON" else "Alerts OFF",
        Modifier.clip(RoundedCornerShape(24.dp)).background(if (camera.alertsOn) On else Off)
            .toggleable(camera.alertsOn, enabled = model.person?.canSwitch == true && !model.switching, role = Role.Switch) { model.setAlerts(it, camera.id) }.padding(16.dp, 13.dp),
        color = Color.White, fontWeight = FontWeight.Bold,
    )
}
