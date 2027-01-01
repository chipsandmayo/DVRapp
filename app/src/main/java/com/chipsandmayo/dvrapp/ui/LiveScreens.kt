package com.chipsandmayo.dvrapp.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.net.Camera
import com.chipsandmayo.dvrapp.net.ServerClient
import com.chipsandmayo.dvrapp.video.LivePlayer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun LiveScreen(model: Model, open: (String) -> Unit) {
    if (model.cameras.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
            if (!model.loaded) CircularProgressIndicator()
            else Text(if (model.person?.admin == true) "No cameras yet. Connect a DVR to the server, and its cameras appear here." else "No cameras yet. Ask whoever runs the server to give you access to some.",
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyVerticalGrid(GridCells.Adaptive(320.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(model.cameras, key = { it.id }) { camera ->
            Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).clip(RoundedCornerShape(8.dp)).background(Night).clickable(onClickLabel = "Open ${camera.name}") { open(camera.id) }) {
                // Tiles are small, so the small video is enough and keeps many cameras smooth.
                LiveVideo(model.client!!, camera, low = true, model.showTime, Modifier.fillMaxSize())
                CameraLabel(camera, Modifier.align(Alignment.BottomStart).padding(8.dp))
            }
        }
    }
}

@Composable
private fun CameraLabel(camera: Camera, modifier: Modifier = Modifier, showSwitch: Boolean = true) = Row(
    modifier.background(Night.copy(alpha = .78f), RoundedCornerShape(5.dp)).padding(10.dp, 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Text(camera.name, Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (camera.live && camera.recording) {
        Box(Modifier.size(9.dp).background(Rec, CircleShape))
        Text(if (camera.moving) "Rec, motion" else "Rec", color = MaterialTheme.colorScheme.error)
    } else if (camera.live && camera.armed) Text("Waiting for motion", Modifier.weight(2f, fill = false), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (showSwitch && camera.switchable && !camera.alertsOn) Chip("Alerts off")
    if (showSwitch && camera.pausable && camera.paused) Chip("Paused")
}

@Composable
private fun Chip(text: String) = Text(text, Modifier.background(Off, RoundedCornerShape(4.dp)).padding(6.dp, 0.dp), color = Color.White, maxLines = 1)

/** One camera's video, kept in proportion, with a message whenever there's no picture. */
@Composable
fun LiveVideo(client: ServerClient, camera: Camera, low: Boolean, showTime: Boolean, modifier: Modifier = Modifier) {
    var playing by remember { mutableStateOf(false) }
    // Moves on only when a frame is shown, so a frozen picture never shows the wrong time.
    var second by remember { mutableLongStateOf(0L) }
    var ratio by remember { mutableFloatStateOf(16 / 9f) }
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()

    Box(modifier, Alignment.Center) {
        // Nothing is streamed while the app is in the background.
        if (camera.live && state.isAtLeast(Lifecycle.State.STARTED)) key(client, camera.id, low) {
            AndroidView(
                factory = { context ->
                    TextureView(context).apply {
                        keepScreenOn = true
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            private var player: LivePlayer? = null
                            private var surface: Surface? = null
                            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                                val s = Surface(texture).also { surface = it }
                                player = LivePlayer(client, camera.id, low, s, { vw, vh -> if (vw > 0 && vh > 0) ratio = vw.toFloat() / vh }, { playing = it }, { second = System.currentTimeMillis() / 1000 })
                            }
                            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                player?.close()
                                surface?.release()
                                return true
                            }
                            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) {}
                            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
                        }
                    }
                },
                modifier = Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 16 / 9f).testTag("video ${camera.name}"),
            )
            DisposableEffect(Unit) { onDispose { playing = false } }
        }
        if (!camera.live) Text(camera.message ?: "Connecting…", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        else if (!playing) CircularProgressIndicator(Modifier.size(32.dp).testTag("waiting"))
        if (showTime && camera.live && playing && second > 0) TimeStamp(second * 1000, Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

private val Stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

@Composable
fun TimeStamp(time: Long, modifier: Modifier = Modifier) = Text(
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(Stamp),
    modifier.background(Night.copy(alpha = .78f), RoundedCornerShape(5.dp)).padding(8.dp, 2.dp).testTag("stamp"), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
)

/** One camera filling the screen. Pinch to zoom, double tap to zoom in or out. */
@Composable
fun CameraScreen(model: Model, camera: Camera, close: () -> Unit) {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var controls by remember { mutableStateOf(true) }
    fun limit(o: Offset): Offset {
        val x = size.width * (zoom - 1) / 2
        val y = size.height * (zoom - 1) / 2
        return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }
    val gestures = rememberTransformableState { scale, pan, _ -> zoom = (zoom * scale).coerceIn(1f, 8f); move = limit(move + pan * zoom) }

    Box(Modifier.fillMaxSize().background(Night)) {
        Box(
            Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
                .pointerInput(Unit) { detectTapGestures(onTap = { controls = !controls }, onDoubleTap = { zoom = if (zoom > 1f) 1f else 3f; move = Offset.Zero }) }
                .transformable(gestures),
        ) {
            LiveVideo(model.client!!, camera, model.saving, model.showTime, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = move.x; translationY = move.y })
        }
        if (controls) Column(Modifier.safeDrawingPadding().padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(close, Modifier.background(Night.copy(alpha = .78f), CircleShape)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                CameraLabel(camera, Modifier.weight(1f, fill = false), showSwitch = false)
            }
            CameraSwitches(model, camera)
        }
    }
}
