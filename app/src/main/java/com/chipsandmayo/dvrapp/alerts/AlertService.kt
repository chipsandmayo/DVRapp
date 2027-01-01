package com.chipsandmayo.dvrapp.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.chipsandmayo.dvrapp.MainActivity
import com.chipsandmayo.dvrapp.R
import com.chipsandmayo.dvrapp.net.Saved
import com.chipsandmayo.dvrapp.net.ServerClient
import com.chipsandmayo.dvrapp.net.ServerException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Listens to the server for movement, even when the app is closed.
 *
 * It keeps one connection open that is silent apart from alerts and a word every few minutes. Android only allows
 * that with a small notification of its own, which can be hidden in the phone's notification settings.
 */
class AlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val network by lazy { getSystemService(ConnectivityManager::class.java) }
    private val retry = Channel<Unit>(Channel.CONFLATED)
    private var socket: WebSocket? = null
    @Volatile private var lastHeard = 0L
    @Volatile private var off: Off? = null

    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { socket?.cancel(); retry.trySend(Unit) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
        val type = if (Build.VERSION.SDK_INT >= 34) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ONGOING, ongoing("Connecting to the server"), type)
        network.registerDefaultNetworkCallback(watcher)
        scope.launch { listen() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TURN_ON || intent?.action == RESUME) scope.launch { turnOn(intent.action == RESUME) }
        // A check every quarter of an hour, in case the connection died without a word.
        if (lastHeard > 0 && SystemClock.elapsedRealtime() - lastHeard > 10 * 60_000) { socket?.cancel(); retry.trySend(Unit) }
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15 * 60_000, checkUp(this))
        return START_STICKY
    }

    override fun onDestroy() {
        network.unregisterNetworkCallback(watcher)
        getSystemService(AlarmManager::class.java).cancel(checkUp(this))
        socket?.cancel()
        scope.cancel()
        connected.value = false
        super.onDestroy()
    }

    private suspend fun listen() {
        var wait = 2_000L
        while (true) {
            val saved = Saved(this)
            val token = saved.token
            if (token == null || !saved.alerts) { stopSelf(); return }
            val client = ServerClient(saved.addresses, saved.fingerprint).also { it.token = token }
            try {
                client.findAddress()
                client.status() // Fails straight away if the sign-in is no longer valid.
                val began = SystemClock.elapsedRealtime()
                stayConnected(client, saved)
                if (SystemClock.elapsedRealtime() - began > 60_000) wait = 2_000
            } catch (e: ServerException) {
                if (e.status == 401) { show(0, "Motion alerts have stopped", "Open CameraDVR and sign in again.", null, null); stopSelf(); return }
            } catch (e: IOException) { }
            connected.value = false
            notifications.notify(ONGOING, ongoing("No connection to the server. Trying again."))
            withTimeoutOrNull(wait) { retry.receive() }
            delay(500)
            wait = minOf(wait * 2, 5 * 60_000)
        }
    }

    private suspend fun stayConnected(client: ServerClient, saved: Saved) {
        val ended = CompletableDeferred<Unit>()
        val after = saved.lastAlert.takeIf { it >= 0 }
        socket = client.openAlerts(after, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                lastHeard = SystemClock.elapsedRealtime()
                connected.value = true
                notifications.notify(ONGOING, ongoing(off?.text ?: "Waiting for movement"))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                lastHeard = SystemClock.elapsedRealtime()
                val json = JSONObject(text)
                if (json.has("state")) { switched(json); return }
                if (json.has("newest")) {
                    val newest = json.getLong("newest")
                    // The first time, only new movement counts. A lower number means the server was set up afresh.
                    if (newest > 0 && (saved.lastAlert < 0 || newest < saved.lastAlert)) saved.lastAlert = newest
                    else if (saved.lastAlert < 0) saved.lastAlert = 0
                    return
                }
                val id = json.getLong("id")
                if (id <= saved.lastAlert) return
                saved.lastAlert = id
                alert(client, id, json.getString("camera"), json.getString("name"), Instant.parse(json.getString("at")).toEpochMilli())
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); ended.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { ended.complete(Unit) }
        })
        ended.await()
    }

    /** While alerts are off or recording is paused, this service's own notification turns into a red reminder, so it isn't forgotten. */
    private fun switched(json: JSONObject) {
        fun time(name: String) = if (json.isNull(name)) null else Instant.parse(json.getString(name)).toEpochMilli()
        fun some(count: Int, of: Int) = if (count < of) " on $count of $of cameras" else ""
        val alerts = json.getInt("off")
        val paused = json.optInt("paused")
        val who = listOf(if (alerts > 0) "by" else "", if (paused > 0) "pausedBy" else "").filter { it.isNotEmpty() && !json.isNull(it) }.map { json.getString(it) }.distinct()
        off = if (alerts + paused == 0) null else Off(
            when {
                paused == 0 -> "Motion alerts are off" + some(alerts, json.getInt("of"))
                alerts == 0 -> "Recording is paused" + some(paused, json.getInt("pausedOf"))
                else -> "Alerts are off and recording is paused"
            },
            if (who.isEmpty()) "" else "By ${who.joinToString(" and ")}",
            listOfNotNull(if (alerts > 0) time("since") else null, if (paused > 0) time("pausedSince") else null).maxOrNull(),
            alerts > 0 && json.optBoolean("canSwitch"), paused > 0 && json.optBoolean("canPause"),
        )
        notifications.notify(ONGOING, ongoing(off?.text ?: "Waiting for movement"))
    }

    private suspend fun turnOn(recording: Boolean) {
        val saved = Saved(this)
        val client = ServerClient(saved.addresses, saved.fingerprint).also { it.token = saved.token }
        // The reminder goes away when the server confirms the change.
        try { if (recording) client.setRecording(true, null) else client.setAlerts(true, null) }
        catch (e: IOException) { notifications.notify(ONGOING, ongoing(if (e is ServerException) e.message ?: "The server refused" else "Couldn't reach the server. Try again.")) }
    }

    /** Shows the alert at once, then adds the picture when it arrives. */
    private fun alert(client: ServerClient, id: Long, camera: String, name: String, at: Long) {
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CameraDVR:alert").apply { acquire(30_000) }
        scope.launch {
            try {
                val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                show(id, "Movement at $name", "At $time", camera to at, null)
                val picture = client.picture(id)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                if (picture != null) show(id, "Movement at $name", "At $time", camera to at, picture)
            } finally { if (awake.isHeld) awake.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun show(id: Long, title: String, text: String, where: Pair<String, Long>?, picture: Bitmap?) {
        val builder = NotificationCompat.Builder(this, MOTION)
            .setSmallIcon(R.drawable.ic_camera).setColor(0xFF7FD6C2.toInt())
            .setContentTitle(title).setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true).setOnlyAlertOnce(picture != null)
            // The lock screen shows that something moved, but not the picture, unless the phone is set to show everything.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open(where?.first, null, id.toInt() * 2))
        if (where != null) {
            builder.setWhen(where.second).setShowWhen(true)
            builder.addAction(0, "See recording", open(where.first, where.second, id.toInt() * 2 + 1))
        }
        if (picture != null) builder.setLargeIcon(picture).setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as Bitmap?))
        // One notification for each camera, so a busy one doesn't fill the screen.
        if (allowed(this)) notifications.notify(where?.first ?: "server", 2, builder.build())
    }

    private fun open(camera: String?, at: Long?, code: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        camera?.let { intent.putExtra(CAMERA, it) }
        at?.let { intent.putExtra(TIME, it) }
        return PendingIntent.getActivity(this, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun ongoing(text: String): Notification {
        val off = off
        val builder = NotificationCompat.Builder(this, if (off == null) RUNNING else SWITCHED)
            .setSmallIcon(R.drawable.ic_camera).setColor(if (off == null) 0xFF1B7A50.toInt() else 0xFFC2362A.toInt()).setColorized(off != null)
            .setContentTitle(off?.title ?: "Motion alerts are on").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(off?.since != null)
            .setPriority(if (off == null) NotificationCompat.PRIORITY_MIN else NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open(null, null, -1))
        off?.since?.let { builder.setWhen(it) }
        fun button(text: String, action: String) = builder.addAction(0, text, PendingIntent.getForegroundService(this, 1, Intent(this, AlertService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        if (off?.canSwitch == true) button("Turn alerts on", TURN_ON)
        if (off?.canPause == true) button("Resume recording", RESUME)
        return builder.build()
    }

    private class Off(val title: String, val text: String, val since: Long?, val canSwitch: Boolean, val canPause: Boolean)

    companion object {
        const val CAMERA = "camera"
        const val TIME = "time"
        private const val MOTION = "motion"
        private const val RUNNING = "running"
        private const val SWITCHED = "switched"
        private const val TURN_ON = "turn on"
        private const val RESUME = "resume"
        private const val ONGOING = 1

        val connected = MutableStateFlow(false)

        private fun createChannels(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(MOTION, "Movement", NotificationManager.IMPORTANCE_HIGH).apply { description = "When a camera sees something move" },
            NotificationChannel(SWITCHED, "Alerts off or recording paused", NotificationManager.IMPORTANCE_LOW).apply { description = "A silent reminder that stays while alerts are off or recording is paused" },
            NotificationChannel(RUNNING, "Staying connected", NotificationManager.IMPORTANCE_MIN).apply { description = "Shown while the app listens for movement. You can turn this one off." },
        ))

        private fun checkUp(context: Context) = PendingIntent.getForegroundService(context, 0, Intent(context, AlertService::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        /** Starts or stops listening, to match what's been chosen. */
        fun update(context: Context) {
            val saved = Saved(context)
            val intent = Intent(context, AlertService::class.java)
            if (saved.alerts && saved.token != null) ContextCompat.startForegroundService(context, intent) else context.stopService(intent)
        }

        /** True if Android may cut the connection to save battery while the phone is lying still. */
        fun canBeCutOff(context: Context) = !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

        @SuppressLint("BatteryLife")
        fun askToStayOn(context: Context) {
            try { context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))) }
            catch (e: android.content.ActivityNotFoundException) { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }
}

/** Carries on listening after the phone restarts or the app is updated. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) AlertService.update(context)
    }
}
