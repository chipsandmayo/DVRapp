package com.chipsandmayo.dvrapp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.chipsandmayo.dvrapp.alerts.AlertService
import com.chipsandmayo.dvrapp.ui.App
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.keepUpToDate() } }
        setContent { App(model) }
        if (savedInstanceState == null) follow(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); follow(intent) }

    private fun follow(intent: Intent) {
        val camera = intent.getStringExtra(AlertService.CAMERA) ?: return
        model.target = Model.Target(camera, if (intent.hasExtra(AlertService.TIME)) intent.getLongExtra(AlertService.TIME, 0) else null)
    }
}
