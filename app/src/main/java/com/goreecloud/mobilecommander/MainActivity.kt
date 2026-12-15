package com.goreecloud.mobilecommander

import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val session = LocalConsentSession(SystemClock::elapsedRealtime)
    private var result by mutableStateOf<Map<Capability, String>>(emptyMap())
    private var approved by mutableStateOf(false)
    private var notice by mutableStateOf("No local diagnostic session.")
    private var generation by mutableIntStateOf(0)
    private val selected = mutableStateListOf<Capability>()
    private lateinit var guidancePreferences: SharedPreferences
    private var guidance by mutableStateOf(GuidanceProgress.restore(null, null))
    private var replayStep by mutableStateOf<Int?>(null)

    private fun saveGuidance(next: GuidanceProgress) {
        guidancePreferences.edit {
            putInt("setup_step", next.step)
            putBoolean("tips_dismissed", next.tipsDismissed)
        }
        guidance = next
    }

    private fun advanceGuide() {
        val replay = replayStep
        if (replay == null) saveGuidance(guidance.advance())
        else replayStep = if (replay + 1 == GuidanceProgress.COMPLETE) null else replay + 1
    }

    private fun backGuide() {
        val replay = replayStep
        if (replay == null) saveGuidance(guidance.back())
        else replayStep = (replay - 1).coerceAtLeast(0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        guidancePreferences = getSharedPreferences("local_guidance_v1", MODE_PRIVATE)
        val stored = guidancePreferences.all
        guidance = GuidanceProgress.restore(stored["setup_step"], stored["tips_dismissed"])
        val diagnostics = LocalDiagnostics(this)
        setContent {
            GoreeCloudExpressiveTheme(dynamicWallpaperColors = false, reduceMotion = true) {
                Surface(Modifier.fillMaxSize()) {
                    LaunchedEffect(generation) {
                        while (approved) {
                            val remaining = session.remainingMillis()
                            if (remaining == 0L) {
                                clear("Session expired. Results cleared.")
                                break
                            }
                            delay(remaining)
                        }
                    }
                    val guideStep = replayStep ?: guidance.step
                    BackHandler(enabled = replayStep != null || guideStep in 1 until GuidanceProgress.COMPLETE) {
                        if (replayStep == 0) replayStep = null else backGuide()
                    }
                    Column(
                        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("Mobile Commander", style = MaterialTheme.typography.headlineMedium)
                        if (guideStep < GuidanceProgress.COMPLETE) {
                            SetupGuide(guideStep, replayStep != null, ::advanceGuide, ::backGuide,
                                exit = { replayStep = null })
                        } else {
                            Text("LOCAL PREVIEW", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text("Remote access is not available in this build. Nothing leaves this app.",
                                style = MaterialTheme.typography.bodyLarge)
                            HorizontalDivider()
                            Text("Diagnostic access", style = MaterialTheme.typography.titleLarge)
                            Text("Select the information you want to inspect. Approval lasts up to 60 seconds and ends when the app loses its resumed state.")
                            if (!guidance.tipsDismissed) {
                                DiagnosticTip(approved, selected.isNotEmpty(), result.isNotEmpty()) {
                                    saveGuidance(guidance.dismissTips())
                                }
                            }
                            Capability.values().forEach { cap ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .toggleable(value = cap in selected, enabled = !approved, role = Role.Checkbox) { checked ->
                                        if (checked) selected.add(cap) else selected.remove(cap)
                                    }, verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = cap in selected, onCheckedChange = null, enabled = !approved)
                                    Spacer(Modifier.width(12.dp))
                                    Text(label(cap), style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                            if (!approved) {
                                Button(onClick = {
                                    if (selected.isNotEmpty()) {
                                        if (session.approve(selected.toSet())) {
                                            approved = true
                                            generation++
                                            notice = "Local access approved. Tap Read selected."
                                        } else {
                                            clear("Session unavailable. Approve again.")
                                        }
                                    }
                                }, enabled = selected.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                                    Text("Approve local inspection")
                                }
                            } else {
                                Button(onClick = {
                                    val next = linkedMapOf<Capability, String>()
                                    selected.forEach { cap ->
                                        val value = session.read(cap) {
                                            try { diagnostics.collect(it) }
                                            catch (_: RuntimeException) { "Unavailable on this device" }
                                        }
                                        if (value != null) next[cap] = value
                                    }
                                    if (next.size != selected.size || session.remainingMillis() == 0L) clear("Session ended. Approve again.")
                                    else { result = next; notice = "Local results. Not shared or saved." }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Read selected") }
                                OutlinedButton(onClick = { clear("Session stopped. Results cleared.") },
                                    modifier = Modifier.fillMaxWidth()) { Text("Stop and clear") }
                            }
                            Text(notice, style = MaterialTheme.typography.bodyMedium)
                            if (result.isNotEmpty()) {
                                HorizontalDivider()
                                Text("Results", style = MaterialTheme.typography.titleLarge)
                                result.forEach { (cap, value) ->
                                    Text(label(cap), style = MaterialTheme.typography.labelLarge)
                                    Text(value, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                            HorizontalDivider()
                            Text("About this preview", style = MaterialTheme.typography.titleMedium)
                            Text("0.1.0-dev.1 · No network, service, pairing, screen capture, privileged access or stored grants.",
                                style = MaterialTheme.typography.bodyMedium)
                            HorizontalDivider()
                            Text(stringResource(R.string.guide_support), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = {
                                clear("Session ended. Setup guide opened.")
                                replayStep = 0
                            }) { Text(stringResource(R.string.guide_replay)) }
                            if (guidance.tipsDismissed) {
                                TextButton(onClick = { saveGuidance(guidance.replayTips()) }) {
                                    Text(stringResource(R.string.tip_replay))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun clear(message: String) {
        session.stop()
        approved = false
        result = emptyMap()
        selected.clear()
        notice = message
        generation++
    }

    override fun onPause() {
        clear("Session ended because the app was paused.")
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && approved) clear("Session ended because the window lost focus.")
    }

    private fun label(cap: Capability) = when (cap) {
        Capability.BATTERY_STATUS -> "Battery level and charging"
        Capability.STORAGE_SUMMARY -> "Available storage"
        Capability.DEVICE_INFO -> "Android version"
    }
}
