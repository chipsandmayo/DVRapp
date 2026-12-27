package com.chipsandmayo.dvrapp.ui

import android.app.DatePickerDialog
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.net.Clip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val Clock = DateTimeFormatter.ofPattern("HH:mm:ss")
private val zone: ZoneId get() = ZoneId.systemDefault()
private fun LocalDate.millis() = atStartOfDay(zone).toInstant().toEpochMilli()
private fun clock(time: Long) = Instant.ofEpochMilli(time).atZone(zone).format(Clock)
private fun length(seconds: Double) = seconds.toInt().let { if (it >= 60) "${it / 60} min ${it % 60} s" else "$it s" }

/** What's playing. A converted clip starts part-way in, so [offset] is how far in its first frame is. */
private data class Playing(val clip: Clip, val offset: Long, val converted: Boolean)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun RecordingsScreen(model: Model) {
    val client = model.client!!
    val context = LocalContext.current
    var day by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var cameraId by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = model.cameras.find { it.id == cameraId } ?: model.cameras.firstOrNull()
    var all by remember { mutableStateOf<Map<String, List<Clip>>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<Playing?>(null) }
    var position by remember { mutableLongStateOf(0L) }
    var playError by remember { mutableStateOf(false) }
    val date = LocalDate.ofEpochDay(day)
    val dayStart = date.millis()
    val dayEnd = date.plusDays(1).millis()
    val clips = all?.get(camera?.id).orEmpty().filter { it.end > dayStart }

    LaunchedEffect(client, day) {
        all = null; error = null
        while (true) {
            // Start a little early, to catch a clip that runs over midnight.
            try { all = client.recordings(dayStart - 3_600_000, dayEnd); error = null } catch (e: CancellationException) { throw e } catch (e: IOException) { error = e.message }
            delay(if (error != null) 5_000 else 20_000)
            if (error == null && date != LocalDate.now()) break
        }
    }

    val player = remember(client) {
        val source = OkHttpDataSource.Factory(client.http).setDefaultRequestProperties(mapOf("Authorization" to "Bearer ${client.token}"))
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(source)).build()
    }
    fun play(clip: Clip, at: Long, convert: Boolean = model.saving) {
        val into = (at - clip.start).coerceIn(0, maxOf(0L, clip.end - clip.start - 1000))
        val base = client.url("recordings/${camera!!.id}/${clip.file}")
        playing = Playing(clip, if (convert) into else 0, convert)
        playError = false
        player.setMediaItem(MediaItem.fromUri(Uri.parse(if (convert) "$base/convert?from=${into / 1000.0}&low=${model.saving}" else base)), if (convert) 0L else into)
        player.prepare()
        player.play()
    }
    val next by rememberUpdatedState(fun() { val p = playing ?: return; clips.find { it.start > p.clip.start }?.let { play(it, it.start, p.converted) } })
    val retry by rememberUpdatedState(fun() {
        // If this phone can't play the camera's own video, ask for a converted copy.
        val p = playing
        if (p != null && !p.converted) play(p.clip, p.clip.start + player.currentPosition, true) else playError = true
    })
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) next() }
            override fun onPlayerError(e: PlaybackException) { retry() }
        }
        player.addListener(listener)
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    LaunchedEffect(player) { while (true) { playing?.let { position = it.clip.start + it.offset + player.currentPosition }; delay(250) } }

    // Opened from an alert: go to that camera and day, and play from just before the movement.
    val target = model.target
    LaunchedEffect(target) {
        if (target?.time == null) return@LaunchedEffect
        cameraId = target.camera
        day = Instant.ofEpochMilli(target.time).atZone(zone).toLocalDate().toEpochDay()
        delay(30_000) // Give up if there's no recording of it, so it doesn't start playing much later.
        model.target = null
    }
    LaunchedEffect(target, clips, camera?.id) {
        if (target?.time == null || camera?.id != target.camera) return@LaunchedEffect
        val at = target.time - 5_000
        (clips.find { target.time >= it.start && target.time <= it.end + 5_000 })?.let { model.target = null; play(it, maxOf(at, it.start)) }
    }

    if (camera == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No cameras yet.") }; return }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).aspectRatio(16 / 9f, matchHeightConstraintsFirst = true).background(Night).align(Alignment.CenterHorizontally), Alignment.Center) {
            if (playing != null) AndroidView({ PlayerView(it).apply { setShowNextButton(false); setShowPreviousButton(false); keepScreenOn = true } }, Modifier.fillMaxSize().testTag("player"), update = { it.player = player })
            if (model.showTime && playing != null && !playError) TimeStamp(position, Modifier.align(Alignment.TopEnd).padding(8.dp))
            if (playing == null || playError) Text(if (playError) "This recording can't be played. It may have been deleted." else "Choose a time below", Modifier.background(Night).padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                var menu by remember { mutableStateOf(false) }
                TextButton({ menu = true }) { Text(camera.name, maxLines = 1); Icon(Icons.Default.ArrowDropDown, null) }
                DropdownMenu(menu, { menu = false }) {
                    model.cameras.forEach { c -> DropdownMenuItem({ Text(c.name) }, { cameraId = c.id; menu = false; playing = null; player.stop() }) }
                }
            }
            IconButton({ day-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
            TextButton({ DatePickerDialog(context, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toEpochDay() }, date.year, date.monthValue - 1, date.dayOfMonth).show() }) {
                Text(if (date == LocalDate.now()) "Today" else date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
            }
            IconButton({ day++ }, enabled = date < LocalDate.now()) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
        }

        Timeline(clips, dayStart, dayEnd, if (playing != null) position else null) { time, slack ->
            (clips.find { time >= it.start && time < it.end } ?: clips.filter { time > it.start - slack && time < it.end + slack }.minByOrNull { kotlin.math.abs(it.start - time) })?.let { play(it, time) }
        }

        if (clips.isEmpty()) Text(error ?: if (all == null) "Loading…" else if (!camera.live && all?.containsKey(camera.id) != true) "The DVR isn't connected, so its recordings can't be listed." else "Nothing was recorded on this day.",
            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val list = rememberLazyListState()
        LazyColumn(Modifier.weight(1f), list) {
            items(clips.asReversed(), key = { it.file }) { clip ->
                val current = playing?.clip?.file == clip.file
                Row(Modifier.fillMaxWidth().background(if (current) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent).clickable { play(clip, clip.start) }.testTag("clip").padding(16.dp, 13.dp), Arrangement.SpaceBetween) {
                    Text(clock(clip.start) + if (current) "  playing ${clock(position)}" else "")
                    Text(if (clip.inProgress) "Recording now" else length(clip.seconds), color = if (clip.inProgress) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** The day from midnight to midnight, with recorded times coloured in. */
@Composable
private fun Timeline(clips: List<Clip>, from: Long, to: Long, at: Long?, onPick: (time: Long, slack: Long) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.padding(horizontal = 16.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = "Recorded times" }
                .pointerInput(from, to) { detectTapGestures { p -> pick(from + ((to - from) * (p.x / size.width)).toLong(), (to - from) * 24 / size.width) } },
        ) {
            fun x(time: Long) = ((time - from).toFloat() / (to - from) * size.width).coerceIn(0f, size.width)
            drawRect(Night)
            for (c in clips) drawRect(if (c.inProgress) Rec else Color(0xFF4E9F90), Offset(x(c.start), 0f), Size(maxOf(2.dp.toPx(), x(c.end) - x(c.start)), size.height))
            for (hour in 6..18 step 6) drawLine(muted.copy(alpha = .4f), Offset(size.width * hour / 24, 0f), Offset(size.width * hour / 24, size.height))
            if (at != null && at in from..to) drawLine(Color.White, Offset(x(at), 0f), Offset(x(at), size.height), 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.SpaceBetween) { listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = muted) } }
    }
}
