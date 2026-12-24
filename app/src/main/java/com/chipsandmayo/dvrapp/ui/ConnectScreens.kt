package com.chipsandmayo.dvrapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.chipsandmayo.dvrapp.Model
import com.chipsandmayo.dvrapp.R
import com.chipsandmayo.dvrapp.net.checkCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
private fun Page(title: String, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
) {
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(96.dp).align(Alignment.CenterHorizontally))
        Text(title, style = MaterialTheme.typography.headlineSmall)
        content()
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun AddServerScreen(model: Model) {
    val scope = rememberCoroutineScope()
    var home by rememberSaveable { mutableStateOf(model.addresses.getOrElse(0) { "" }) }
    var away by rememberSaveable { mutableStateOf(model.addresses.getOrElse(1) { "" }) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<Model.Found?>(null) }

    fun connect() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { val f = model.look(home, away); if (f.fingerprint == null) model.use(f) else found = f }
            catch (e: CancellationException) { throw e } catch (e: IOException) { error = e.message }
            busy = false
        }
    }

    Page("Connect to your server") {
        Hint("On the server PC, open Settings in CameraDVR Server. The address is listed under Connecting from other devices.")
        val address = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
        OutlinedTextField(home, { home = it }, Modifier.fillMaxWidth().testTag("home"), label = { Text("Address at home") }, placeholder = { Text("192.168.1.20:8443") }, singleLine = true, keyboardOptions = address)
        OutlinedTextField(away, { away = it }, Modifier.fillMaxWidth(), label = { Text("Address from elsewhere (optional)") }, placeholder = { Text("cameras.example.com:8443") }, singleLine = true,
            keyboardOptions = address.copy(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { connect() }))
        Hint("With both, the app uses whichever one works where you are.")
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button({ connect() }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "Connecting…" else "Connect") }
        if (model.addresses.isNotEmpty()) TextButton({ model.keepServer() }, Modifier.fillMaxWidth()) { Text("Cancel") }
    }

    found?.let { f ->
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("Is this your server?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Check that this code matches the App check code in the server's Settings:")
                    Text(checkCode(f.fingerprint!!), Modifier.testTag("code"), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("If it's different, something else answered. Don't sign in.")
                }
            },
            confirmButton = { TextButton({ found = null; model.use(f) }) { Text("It matches") } },
            dismissButton = { TextButton({ found = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun SignInScreen(model: Model) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(model.lastName) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun signIn() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { model.signIn(name, password) } catch (e: CancellationException) { throw e } catch (e: IOException) { error = e.message }
            busy = false
        }
    }

    Page("Sign in") {
        Hint(model.addresses.firstOrNull() ?: "")
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("name"), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next))
        OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth().testTag("password"), label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { signIn() }))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button({ signIn() }, Modifier.fillMaxWidth().testTag("go"), enabled = !busy && name.isNotBlank() && password.isNotEmpty()) { Text(if (busy) "Signing in…" else "Sign in") }
        TextButton({ model.changeServer() }, Modifier.fillMaxWidth()) { Text("Use a different server") }
    }
}
