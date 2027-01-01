package com.chipsandmayo.dvrapp

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chipsandmayo.dvrapp.alerts.AlertService
import com.chipsandmayo.dvrapp.net.Camera
import com.chipsandmayo.dvrapp.net.DataSaver
import com.chipsandmayo.dvrapp.net.Person
import com.chipsandmayo.dvrapp.net.Saved
import com.chipsandmayo.dvrapp.net.ServerClient
import com.chipsandmayo.dvrapp.net.ServerException
import com.chipsandmayo.dvrapp.net.cleanAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

enum class Stage { AddServer, SignIn, Ready }

class Model(app: Application) : AndroidViewModel(app) {
    private val saved = Saved(app)
    private val network = app.getSystemService(ConnectivityManager::class.java)

    var client by mutableStateOf<ServerClient?>(null)
        private set
    var stage by mutableStateOf(Stage.AddServer)
        private set
    var person by mutableStateOf<Person?>(null)
        private set
    var cameras by mutableStateOf<List<Camera>>(emptyList())
        private set
    /** False until the first list has arrived. */
    var loaded by mutableStateOf(false)
        private set
    /** Shown while the server can't be reached. */
    var problem by mutableStateOf<String?>(null)
        private set
    var dataSaver by mutableStateOf(saved.dataSaver)
        private set
    private var metered by mutableStateOf(network.isActiveNetworkMetered)
    val saving get() = when (dataSaver) { DataSaver.Always -> true; DataSaver.Never -> false; DataSaver.Auto -> metered }

    var alerts by mutableStateOf(saved.alerts)
        private set
    var offerAlerts by mutableStateOf(!saved.alertsOffered && !saved.alerts)
        private set
    var showTime by mutableStateOf(saved.showTime)
        private set

    /** Where a tapped alert leads: live video, or the recording if there's a time. */
    data class Target(val camera: String, val time: Long?)
    var target by mutableStateOf<Target?>(null)

    val addresses get() = saved.addresses
    val lastName get() = saved.name

    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { metered = network.isActiveNetworkMetered; client?.lookAgain() }
        override fun onLost(n: Network) { client?.lookAgain() }
    }

    init {
        network.registerDefaultNetworkCallback(watcher)
        if (saved.addresses.isNotEmpty()) open()
        AlertService.update(app)
    }

    override fun onCleared() = network.unregisterNetworkCallback(watcher)

    private fun open() {
        val c = ServerClient(saved.addresses, saved.fingerprint)
        c.token = saved.token
        client = c
        stage = if (c.token == null) Stage.SignIn else Stage.Ready
    }

    // --- Adding the server ---
    class Found(val addresses: List<String>, val fingerprint: String?)

    /** Contacts the server and returns what it says about itself. Nothing is saved yet. */
    suspend fun look(home: String, away: String): Found {
        val list = listOf(home, away).filter { it.isNotBlank() }.map { cleanAddress(it) ?: throw IOException("\"${it.trim()}\" doesn't look like an address. Example: 192.168.1.20") }.distinct()
        if (list.isEmpty()) throw IOException("Enter the server's address.")
        for (address in list) {
            val fingerprint = try { ServerClient.inspect(address) } catch (e: IOException) { continue }
            try { ServerClient(listOf(address), fingerprint).findAddress() } catch (e: ServerException) { throw IOException("Something answered at $address, but it isn't CameraDVR Server.") }
            return Found(list, fingerprint)
        }
        throw IOException("Nothing answered. Check the address, that the server is running, and that \"Allow through firewall\" has been run on the server PC.")
    }

    fun use(found: Found) {
        // Keep the person signed in if only the addresses have changed.
        if (found.fingerprint != saved.fingerprint || found.fingerprint == null) saved.token = null
        saved.addresses = found.addresses
        saved.fingerprint = found.fingerprint
        open()
    }

    fun changeServer() { stage = Stage.AddServer }
    fun keepServer() { if (saved.addresses.isNotEmpty()) open() }

    // --- Signing in and out ---
    suspend fun signIn(name: String, password: String) {
        val c = client ?: return
        c.signIn(name, password)
        saved.token = c.token
        saved.name = name.trim()
        clear()
        stage = Stage.Ready
        AlertService.update(getApplication())
    }

    fun signOut() {
        val c = client
        saved.token = null
        clear()
        stage = Stage.SignIn
        AlertService.update(getApplication())
        viewModelScope.launch { c?.signOut() }
    }

    private fun clear() { person = null; cameras = emptyList(); loaded = false; problem = null }

    fun chooseAlerts(on: Boolean) {
        saved.alerts = on; saved.alertsOffered = true
        if (on) saved.lastAlert = -1 // Only from now on.
        alerts = on; offerAlerts = false
        AlertService.update(getApplication())
    }

    fun chooseShowTime(on: Boolean) { saved.showTime = on; showTime = on }

    fun chooseDataSaver(value: DataSaver) { saved.dataSaver = value; dataSaver = value }

    /** True while waiting for the DVR to confirm a change. */
    var switching by mutableStateOf(false)
        private set
    var switchProblem by mutableStateOf<String?>(null)
        private set

    /** Turns motion alerts on or off on the DVR, for one camera or all of them. */
    fun setAlerts(on: Boolean, camera: String? = null) = flip { it.setAlerts(on, camera) }

    /** Pauses recording on the DVR or starts it again. */
    fun setRecording(on: Boolean, camera: String? = null) = flip { it.setRecording(on, camera) }

    private fun flip(change: suspend (ServerClient) -> Unit) {
        val c = client ?: return
        if (switching) return
        switching = true; switchProblem = null
        viewModelScope.launch {
            try { change(c); refresh() }
            catch (e: IOException) { switchProblem = if (e is ServerException) e.message else "Couldn't reach the server, so check whether it changed." }
            finally { switching = false }
        }
    }

    /** Keeps the camera list up to date while the app is open. */
    suspend fun keepUpToDate() { while (true) { refresh(); delay(2000) } }

    private suspend fun refresh() {
        run {
            val c = client
            if (stage == Stage.Ready && c != null) {
                try {
                    val status = c.status()
                    if (c === client && stage == Stage.Ready) {
                        val several = status.cameras.map { it.dvr }.distinct().size > 1
                        person = status.person
                        cameras = if (several) status.cameras.map { it.copy(name = "${it.dvr}: ${it.name}") } else status.cameras
                        loaded = true
                        problem = null
                    }
                } catch (e: CancellationException) { throw e } catch (e: ServerException) {
                    if (e.status == 401 && c === client && stage == Stage.Ready) { saved.token = null; clear(); stage = Stage.SignIn } else problem = e.message
                } catch (e: IOException) { problem = "Can't reach the server. Trying again." }
            }
        }
    }
}
