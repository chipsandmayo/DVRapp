package com.chipsandmayo.dvrapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.R
import com.chipsandmayo.dvrapp.Stage

val Rec = Color(0xFFFF6B4A)
val Night = Color(0xFF060D0F)
val On = Color(0xFF1B7A50)
val Off = Color(0xFFC2362A)

// The same colours as the DVR and the server.
private val Colours = darkColorScheme(
    primary = Color(0xFF7FD6C2), onPrimary = Color(0xFF0C2320),
    secondary = Color(0xFF7FD6C2), onSecondary = Color(0xFF0C2320),
    secondaryContainer = Color(0xFF2B4A50), onSecondaryContainer = Color(0xFFE9F1EF),
    background = Color(0xFF0F1D20), onBackground = Color(0xFFE9F1EF),
    surface = Color(0xFF0F1D20), onSurface = Color(0xFFE9F1EF), onSurfaceVariant = Color(0xFFA5BAB9),
    surfaceContainerLow = Color(0xFF172A2E), surfaceContainer = Color(0xFF172A2E), surfaceContainerHigh = Color(0xFF21393E), surfaceContainerHighest = Color(0xFF21393E),
    surfaceVariant = Color(0xFF21393E), outline = Color(0xFF5B7B82), outlineVariant = Color(0xFF345158),
    error = Color(0xFFFF9A82), onError = Color(0xFF3A0E04),
)

private enum class Tab { Live, Recordings, Settings }

@Composable
fun App(model: Model) = MaterialTheme(colorScheme = Colours) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (model.stage) {
            Stage.AddServer -> AddServerScreen(model)
            Stage.SignIn -> SignInScreen(model)
            Stage.Ready -> Home(model)
        }
    }
}

@Composable
private fun Home(model: Model) {
    var tab by rememberSaveable { mutableStateOf(Tab.Live) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    // Follow a tapped alert once the camera list is in.
    LaunchedEffect(model.target, model.loaded) {
        val t = model.target ?: return@LaunchedEffect
        if (!model.loaded) return@LaunchedEffect
        if (t.time != null && model.person?.recordings == true) { open = null; tab = Tab.Recordings } else { open = t.camera; model.target = null }
    }

    val camera = open?.let { id -> model.cameras.find { it.id == id } }
    if (camera != null) {
        BackHandler { open = null }
        CameraScreen(model, camera) { open = null }
        return
    }
    val canPlay = model.person?.recordings == true
    if (tab == Tab.Recordings && model.loaded && !canPlay) tab = Tab.Live
    BackHandler(tab != Tab.Live) { tab = Tab.Live }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar {
                @Composable
                fun item(t: Tab, icon: @Composable () -> Unit) {
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = icon, label = { Text(t.name) })
                }
                item(Tab.Live) { Icon(painterResource(R.drawable.ic_camera), null) }
                if (canPlay) item(Tab.Recordings) { Icon(painterResource(R.drawable.ic_play), null) }
                item(Tab.Settings) { Icon(Icons.Default.Settings, null) }
            }
        },
    ) { space ->
        Column(Modifier.padding(space).fillMaxSize()) {
            model.problem?.let { Text(it, Modifier.fillMaxWidth().background(Color(0xFF46351A)).padding(16.dp, 10.dp), color = Color(0xFFFFE2AE)) }
            if (tab == Tab.Live && model.offerAlerts && model.person?.alerts == true) AlertsOffer(model)
            if (tab == Tab.Live) AlertsSwitch(model)
            when (tab) {
                Tab.Live -> LiveScreen(model) { open = it }
                Tab.Recordings -> RecordingsScreen(model)
                Tab.Settings -> SettingsScreen(model)
            }
        }
    }
}
