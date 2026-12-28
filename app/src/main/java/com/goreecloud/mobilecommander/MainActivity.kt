package com.goreecloud.mobilecommander

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.edit
import androidx.core.net.toUri
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Every screen after setup. Those with a [parent] are reached from it and have a Back button. */
internal enum class Place(val parent: Place? = null) {
    ACCESS, INSPECT, SETTINGS,
    STAYS_ON(ACCESS), CHANGE(ACCESS), APPROVALS(ACCESS), FILE(INSPECT), SCREENSHOTS(SETTINGS), HUB(SETTINGS), REPORT(SETTINGS)
}

class MainActivity : ComponentActivity() {
    private val session = LocalConsentSession(SystemClock::elapsedRealtime)
    private var place by mutableStateOf(Place.ACCESS)
    private var results by mutableStateOf<Map<Capability, Reading>>(emptyMap())
    private var approved by mutableStateOf(false)
    private var remainingSeconds by mutableIntStateOf(0)
    private var notice by mutableStateOf<Int?>(null)
    private var generation by mutableIntStateOf(0)
    private var selected by mutableStateOf<Set<Capability>>(emptySet())
    private lateinit var guidancePreferences: SharedPreferences
    private lateinit var screenPrivacy: ScreenPrivacy
    private var guidance by mutableStateOf(GuidanceProgress.restore(null, null))
    private var replayStep by mutableStateOf<Int?>(null)
    private var notificationsAllowed by mutableStateOf(false)
    private var fileAccess by mutableStateOf(LocalFileAccess.initial())
    private var fileUri by mutableStateOf<Uri?>(null)
    private var fileChoice by mutableIntStateOf(0) // counts choices, so the same file can be checked twice
    private var fileDetails by mutableStateOf<LocalFileDetails?>(null)
    private var fileBusy by mutableStateOf(false)
    private var noPicker by mutableStateOf(false)
    private var fileCancellation: CancellationSignal? = null
    private var pickerReturnedAt: Long? = null
    private var windowFocused = false

    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (fileAccess.enabled && fileAccess.pickerPending) {
            fileAccess = fileAccess.finishPicker()
            pickerReturnedAt = SystemClock.elapsedRealtime()
            fileUri = uri?.takeIf { it.scheme == "content" }
            fileChoice++
        }
    }

    /** Leaving a screen ends whatever it was allowed to read. */
    private fun open(next: Place) {
        if (next == place) return
        if (place == Place.INSPECT) clear(null)
        if (place == Place.FILE) endFileAccess()
        place = next
    }

    /** The notification about a waiting change opens its page. That page only shows; it decides nothing by itself. */
    private fun openFrom(intent: Intent?) {
        if (intent?.action == OPEN_CHANGE && remote.approvals.setup == Approvals.Setup.CONFIRMED) open(Place.CHANGE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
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
        savedInstanceState?.getString(PLACE)?.let { name -> place = Place.entries.find { it.name == name } ?: Place.ACCESS }
        if (savedInstanceState == null) openFrom(intent)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false // each page draws its own calm edge there
        guidancePreferences = getSharedPreferences("local_guidance_v1", MODE_PRIVATE)
        val stored = guidancePreferences.all
        guidance = GuidanceProgress.restore(stored["setup_step"], stored["tips_dismissed"])
        val info = packageManager.getPackageInfo(packageName, 0)
        val version = getString(R.string.version_label, info.versionName ?: "", info.longVersionCode)
        val environment = getString(R.string.report_environment, version, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
        val diagnostics = LocalDiagnostics(this)
        val inspector = LocalFileInspector(contentResolver)
        setContent {
            CommanderTheme {
                Surface(Modifier.fillMaxSize()) {
                    LaunchedEffect(generation) {
                        while (approved) {
                            val remaining = session.remainingMillis()
                            if (remaining == 0L) {
                                clear(R.string.inspect_expired)
                                break
                            }
                            remainingSeconds = ((remaining + 999L) / 1000L).toInt()
                            delay(minOf(remaining, 1000L))
                        }
                    }
                    LaunchedEffect(fileChoice) { inspectChosenFile(inspector) }
                    val guideStep = replayStep ?: guidance.step
                    if (guideStep < GuidanceProgress.COMPLETE) {
                        BackHandler(replayStep != null || guideStep > 0) { if (replayStep == 0) replayStep = null else backGuide() }
                        key(guideStep) {
                            SetupGuide(guideStep, replayStep != null, ::advanceGuide, ::backGuide, exit = { replayStep = null })
                        }
                    } else {
                        // From another main screen, Back returns to the first one, as people expect on Android.
                        BackHandler(place != Place.ACCESS) { open(place.parent ?: Place.ACCESS) }
                        Box(Modifier.fillMaxSize()) {
                            CompositionLocalProvider(LocalBar provides (place.parent == null)) {
                                key(place, results.isEmpty()) { Screen(diagnostics, version, environment) }
                            }
                            if (place.parent == null) FloatingBar(place, ::open, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Screen(diagnostics: LocalDiagnostics, version: String, environment: String) {
        val back = { open(place.parent ?: Place.ACCESS) }
        when (place) {
            Place.ACCESS -> AccessScreen(::open)
            Place.STAYS_ON -> StaysOnScreen(back)
            Place.CHANGE -> ChangeScreen(back)
            Place.APPROVALS -> ApprovalSetupScreen(back)
            Place.INSPECT -> if (results.isEmpty()) InspectScreen(selected, { capability, on ->
                    selected = if (on) selected + capability else selected - capability
                    notice = null
                }, notice?.let { getString(it) }, tip = !guidance.tipsDismissed, hideTip = { saveGuidance(guidance.dismissTips()) },
                    read = { readSelected(diagnostics) }, openFile = { open(Place.FILE) })
                else ResultsScreen(results, remainingSeconds, { clear(R.string.inspect_cleared) }) { readSelected(diagnostics) }
            Place.FILE -> FileScreen(FilePage(fileUri != null, fileBusy, fileDetails, noPicker), ::chooseFile, back)
            Place.SETTINGS -> SettingsScreen(screenPrivacy, version, notificationsAllowed, ::open, replaySetup = {
                    saveGuidance(guidance.replayTips())
                    replayStep = 0
                }, openProject = { openPage(PROJECT_PAGE) }, openSecurity = { openPage(SECURITY_PAGE) })
            Place.SCREENSHOTS -> ScreenshotsScreen(screenPrivacy, back)
            Place.HUB -> HubScreen(back)
            Place.REPORT -> ReportScreen(environment, ::shareReport, back)
        }
    }

    /** One tap on the button is the approval for exactly the ticked details, for at most 60 seconds. */
    private fun readSelected(diagnostics: LocalDiagnostics) {
        if (selected.isEmpty()) return
        if (!approved) {
            if (!session.approve(selected)) return clear(R.string.inspect_failed)
            approved = true
            generation++
        }
        val next = linkedMapOf<Capability, Reading>()
        Capability.values().filter { it in selected }.forEach { capability ->
            session.read(capability) {
                try { diagnostics.measure(it) } catch (_: RuntimeException) { Reading.Failed }
            }?.let { next[capability] = it }
        }
        remainingSeconds = session.remainingSeconds()
        if (next.size != selected.size || remainingSeconds == 0) clear(R.string.inspect_expired) else results = next
    }

    private fun clear(message: Int?) {
        session.stop()
        approved = false
        remainingSeconds = 0
        results = emptyMap()
        selected = emptySet()
        notice = message
        generation++
    }

    // ---- One file, by its name, size and type only ----

    private fun chooseFile() {
        clearFile()
        fileAccess = fileAccess.enable().beginPicker()
        try { filePicker.launch("*/*") }
        catch (_: ActivityNotFoundException) {
            fileAccess = fileAccess.finishPicker()
            noPicker = true
        }
    }

    private suspend fun inspectChosenFile(inspector: LocalFileInspector) {
        val uri = fileUri ?: return
        fileAccess = fileAccess.beginInspection()
        val revision = fileAccess.revision
        val cancellation = CancellationSignal()
        fileCancellation = cancellation
        fileBusy = true
        val details = withContext(Dispatchers.IO) { inspector.inspect(uri, cancellation) }
        if (fileAccess.canPublish(revision)) {
            fileDetails = details
            fileBusy = false
            fileCancellation = null
        }
    }

    private fun clearFile() {
        fileCancellation?.cancel()
        fileCancellation = null
        fileUri = null
        fileDetails = null
        fileBusy = false
        noPicker = false
    }

    private fun endFileAccess() {
        fileAccess = fileAccess.onBackground()
        clearFile()
    }

    // ---- Leaving ----

    override fun onStart() {
        super.onStart()
        remote.approvals.runs.front(true)
    }

    override fun onResume() {
        super.onResume()
        notificationsAllowed = RemoteAccessService.canNotify(this)
    }

    override fun onPause() {
        if (approved) clear(R.string.inspect_left)
        pickerReturnedAt = null
        endFileAccess()
        super.onPause()
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            screenPrivacy.onLeft()
            remote.approvals.runs.front(false)
        }
        super.onStop()
    }

    /** Turning the phone is not leaving, so only then does a temporary choice carry over. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(PLACE, place.name)
        outState.putBoolean(TEMPORARY_SCREENSHOTS,
            isChangingConfigurations && screenPrivacy.mode == ScreenshotMode.UNTIL_LEAVING)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        windowFocused = hasFocus
        if (hasFocus) return
        if (approved) clear(R.string.inspect_left)
        // Android can drop and restore focus within milliseconds of the picker closing.
        // Only then, look again shortly after. Pausing still ends access at once.
        val returned = pickerReturnedAt
        if (returned != null && SystemClock.elapsedRealtime() - returned in 0 until PICKER_SETTLE_MILLIS) {
            window.decorView.postDelayed({ if (!windowFocused) endFileAccess() }, FOCUS_RECHECK_MILLIS)
        } else endFileAccess()
    }

    // ---- Opening other apps ----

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

    companion object {
        const val OPEN_CHANGE = "com.goreecloud.mobilecommander.OPEN_CHANGE"
        private const val PLACE = "place"
        private const val TEMPORARY_SCREENSHOTS = "temporary_screenshots"
        private const val PICKER_SETTLE_MILLIS = 1_000L
        private const val FOCUS_RECHECK_MILLIS = 500L
        private const val PROJECT_PAGE = "https://github.com/GoreeCloud/mobile-commander"
        private const val SECURITY_PAGE = "$PROJECT_PAGE/security/advisories/new"
    }
}
