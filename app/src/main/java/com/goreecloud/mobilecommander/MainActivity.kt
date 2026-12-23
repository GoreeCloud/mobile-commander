package com.goreecloud.mobilecommander

import android.content.SharedPreferences
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val session = LocalConsentSession(SystemClock::elapsedRealtime)
    private var result by mutableStateOf<Map<Capability, String>>(emptyMap())
    private var approved by mutableStateOf(false)
    private var remainingSeconds by mutableIntStateOf(0)
    private var notice by mutableStateOf("No local diagnostic session.")
    private var generation by mutableIntStateOf(0)
    private val selected = mutableStateListOf<Capability>()
    private lateinit var guidancePreferences: SharedPreferences
    private lateinit var screenPrivacy: ScreenPrivacy
    private var guidance by mutableStateOf(GuidanceProgress.restore(null, null))
    private var replayStep by mutableStateOf<Int?>(null)
    private var fileAccess by mutableStateOf(LocalFileAccess.initial())
    private var fileUri by mutableStateOf<Uri?>(null)
    private var fileDetails by mutableStateOf<LocalFileDetails?>(null)
    private var fileBusy by mutableStateOf(false)
    private var fileUnavailable by mutableStateOf(false)
    private var fileJob: Job? = null
    private var fileCancellation: CancellationSignal? = null
    private var pickerReturnedAt: Long? = null
    private var windowFocused = false

    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (fileAccess.enabled && fileAccess.pickerPending) {
            fileAccess = fileAccess.finishPicker()
            pickerReturnedAt = SystemClock.elapsedRealtime()
            fileUri = uri?.takeIf { it.scheme == "content" }
        }
    }

    private fun clearFileInspection() {
        fileJob?.cancel()
        fileCancellation?.cancel()
        fileCancellation = null
        fileJob = null
        fileUri = null
        fileDetails = null
        fileBusy = false
        fileUnavailable = false
    }

    private fun disableFileInspection() {
        fileAccess = fileAccess.disable()
        clearFileInspection()
    }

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
        screenPrivacy = ScreenPrivacy(this, getSharedPreferences("screen_privacy_v1", MODE_PRIVATE),
            restored = ScreenshotMode.UNTIL_LEAVING.takeIf { savedInstanceState?.getBoolean(TEMPORARY_SCREENSHOTS) == true })
        enableEdgeToEdge()
        guidancePreferences = getSharedPreferences("local_guidance_v1", MODE_PRIVATE)
        val stored = guidancePreferences.all
        guidance = GuidanceProgress.restore(stored["setup_step"], stored["tips_dismissed"])
        val info = packageManager.getPackageInfo(packageName, 0)
        val version = getString(R.string.version_label, info.versionName ?: "", info.longVersionCode)
        val environment = getString(R.string.report_environment, version,
            Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
        val diagnostics = LocalDiagnostics(this)
        val fileInspector = LocalFileInspector(contentResolver)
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
                            remainingSeconds = ((remaining + 999L) / 1000L).toInt()
                            delay(minOf(remaining, 1000L))
                        }
                    }
                    val fileScope = rememberCoroutineScope()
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
                            Text("PREVIEW", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            val remoteOn = this@MainActivity.remote.phase != RemoteAccess.Phase.OFF
                            Text(stringResource(if (remoteOn) R.string.remote_top_on else R.string.remote_top_off),
                                style = MaterialTheme.typography.bodyLarge)
                            if (approved || fileAccess.enabled) {
                                OutlinedButton(onClick = {
                                    clear(getString(R.string.all_inspections_stopped))
                                    disableFileInspection()
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.stop_all_inspections))
                                }
                            }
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
                                            remainingSeconds = session.remainingSeconds()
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
                                Text(pluralStringResource(R.plurals.session_remaining, remainingSeconds, remainingSeconds),
                                    style = MaterialTheme.typography.titleMedium)
                                LinearProgressIndicator(progress = { remainingSeconds / 60f },
                                    modifier = Modifier.fillMaxWidth())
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
                            Text(stringResource(R.string.file_heading), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.file_boundary), style = MaterialTheme.typography.bodyMedium)
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .toggleable(value = fileAccess.enabled, role = Role.Switch) { enabled ->
                                    if (enabled) fileAccess = fileAccess.enable() else disableFileInspection()
                                }, verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.file_enable), modifier = Modifier.weight(1f))
                                Switch(checked = fileAccess.enabled, onCheckedChange = null)
                            }
                            if (fileAccess.enabled) {
                                Button(onClick = {
                                    clearFileInspection()
                                    fileAccess = fileAccess.beginPicker()
                                    try { filePicker.launch("*/*") }
                                    catch (_: ActivityNotFoundException) {
                                        fileAccess = fileAccess.finishPicker()
                                        fileUnavailable = true
                                    }
                                }, enabled = !fileAccess.pickerPending && !fileBusy,
                                    modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.file_choose))
                                }
                                if (fileUri != null) {
                                    Text(stringResource(R.string.file_selected))
                                    OutlinedButton(onClick = {
                                        val uri = fileUri ?: return@OutlinedButton
                                        fileAccess = fileAccess.beginInspection()
                                        val token = fileAccess.revision
                                        fileBusy = true
                                        fileDetails = null
                                        fileUnavailable = false
                                        val cancellation = CancellationSignal()
                                        fileCancellation = cancellation
                                        fileJob = fileScope.launch {
                                            val details = withContext(Dispatchers.IO) { fileInspector.inspect(uri, cancellation) }
                                            if (fileAccess.canPublish(token)) {
                                                fileDetails = details
                                                fileUnavailable = details == null
                                                fileBusy = false
                                                fileCancellation = null
                                                fileJob = null
                                            }
                                        }
                                    }, enabled = !fileBusy, modifier = Modifier.fillMaxWidth()) {
                                        Text(stringResource(R.string.file_inspect))
                                    }
                                }
                                if (fileBusy) Text(stringResource(R.string.file_loading))
                                if (fileUnavailable) Text(stringResource(R.string.file_unavailable))
                                fileDetails?.let { details ->
                                    val unknown = stringResource(R.string.file_unknown)
                                    Text(stringResource(R.string.file_name, details.name ?: unknown))
                                    Text(stringResource(R.string.file_type, details.mime ?: unknown))
                                    Text(stringResource(R.string.file_size,
                                        details.size?.let { Formatter.formatFileSize(this@MainActivity, it) } ?: unknown))
                                }
                            }
                            HorizontalDivider()
                            RemoteAccessSection()
                            HorizontalDivider()
                            ScreenPrivacySection(screenPrivacy)
                            HorizontalDivider()
                            Text(stringResource(R.string.about_heading), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.about_limits), style = MaterialTheme.typography.bodyMedium)
                            HorizontalDivider()
                            SupportSection(version, environment, guidance.tipsDismissed,
                                replaySetup = {
                                    clear("Session ended. Setup guide opened.")
                                    disableFileInspection()
                                    replayStep = 0
                                },
                                replayTips = { saveGuidance(guidance.replayTips()) },
                                share = ::shareReport, openProject = { openPage(PROJECT_PAGE) },
                                openSecurity = { openPage(SECURITY_PAGE) })
                        }
                    }
                }
            }
        }
    }

    /** Hands the previewed text to an app the owner picks. True means only that Android accepted the request. */
    private fun shareReport(text: String): Boolean = open(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.report_subject))
            .putExtra(Intent.EXTRA_TEXT, text),
        getString(R.string.report_share)))

    /** Only the two fixed addresses below; nothing about the device or the report is added to it. */
    private fun openPage(page: String): Boolean = open(Intent(Intent.ACTION_VIEW, page.toUri()))

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) { false }

    private fun clear(message: String) {
        session.stop()
        approved = false
        remainingSeconds = 0
        result = emptyMap()
        selected.clear()
        notice = message
        generation++
    }

    override fun onPause() {
        clear("Session ended because the app was paused.")
        pickerReturnedAt = null
        endFileAccess()
        super.onPause()
    }

    override fun onStop() {
        if (!isChangingConfigurations) screenPrivacy.onLeft()
        super.onStop()
    }

    /** Turning the phone is not leaving, so only then does a temporary choice carry over. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(TEMPORARY_SCREENSHOTS,
            isChangingConfigurations && screenPrivacy.mode == ScreenshotMode.UNTIL_LEAVING)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        windowFocused = hasFocus
        if (hasFocus) return
        if (approved) clear("Session ended because the window lost focus.")
        // Android can drop and restore focus within milliseconds of the picker closing.
        // Only then, look again shortly after. Pausing still ends access at once.
        val returned = pickerReturnedAt
        if (returned != null && SystemClock.elapsedRealtime() - returned in 0 until PICKER_SETTLE_MILLIS) {
            window.decorView.postDelayed({ if (!windowFocused) endFileAccess() }, FOCUS_RECHECK_MILLIS)
        } else endFileAccess()
    }

    private fun endFileAccess() {
        fileAccess = fileAccess.onBackground()
        clearFileInspection()
    }

    private fun label(cap: Capability) = when (cap) {
        Capability.BATTERY_STATUS -> "Battery level and charging"
        Capability.STORAGE_SUMMARY -> "Available storage"
        Capability.DEVICE_INFO -> getString(R.string.device_info_scope)
        Capability.BACKGROUND_LIMITS -> getString(R.string.background_scope)
    }

    companion object {
        private const val TEMPORARY_SCREENSHOTS = "temporary_screenshots"
        private const val PICKER_SETTLE_MILLIS = 1_000L
        private const val FOCUS_RECHECK_MILLIS = 500L
        private const val PROJECT_PAGE = "https://github.com/GoreeCloud/mobile-commander"
        private const val SECURITY_PAGE = "$PROJECT_PAGE/security/advisories/new"
    }
}
