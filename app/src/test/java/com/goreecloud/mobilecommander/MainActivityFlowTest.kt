package com.goreecloud.mobilecommander

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Runs the real activity on simulated Android versions. This is not emulator or device evidence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36, 37], qualifiers = "w411dp-h891dp-xhdpi")
class MainActivityFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun close() { scenario?.close() }

    private fun launch(setupDone: Boolean): ActivityScenario<MainActivity> {
        if (setupDone) context.getSharedPreferences("local_guidance_v1", Context.MODE_PRIVATE)
            .edit().putInt("setup_step", GuidanceProgress.COMPLETE).commit()
        return ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
    }
    private fun press(text: String) { compose.onNodeWithText(text).performScrollTo().performClick() }
    private fun absent(text: String) = compose.onAllNodesWithText(text).assertCountEquals(0)
    private fun shown(text: String) = compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    private fun readBattery() {
        press("Battery level and charging")
        press("Approve local inspection")
        press("Read selected")
        shown("Results")
    }

    @Test fun firstRunTeachesWithoutGrantingAccess() {
        launch(setupDone = false)
        shown("Your device, your control")
        absent("Approve local inspection")
        press("Continue")
        press("Back")
        shown("Your device, your control")
        press("Continue")
        press("Continue")
        press("Open diagnostics")
        compose.onNodeWithText("Approve local inspection").performScrollTo().assertIsNotEnabled()
        absent("Read selected")
        absent("Choose a file")
    }

    @Test fun setupIsRememberedButAccessIsNot() {
        val first = launch(setupDone = true)
        readBattery()
        first.recreate()
        absent("Your device, your control")
        absent("Results")
        absent("Read selected")
        compose.onNodeWithText("Approve local inspection").performScrollTo().assertIsNotEnabled()
    }

    @Test fun backgroundLimitsReportAndroidSettingsWithoutGuessing() {
        launch(setupDone = true)
        shadowOf(context.getSystemService(android.os.PowerManager::class.java)).setIsPowerSaveMode(true)
        press("Background limits")
        press("Approve local inspection")
        press("Read selected")
        val standby = if (android.os.Build.VERSION.SDK_INT >= 33) "No" else "Android does not say"
        shown("Notifications allowed for this app: Yes\nBackground use restricted for this app: No\n" +
            "Battery Saver on: Yes\nUnrestricted battery use for this app: No\nLow Power Standby on: $standby")
    }

    @Test fun stopClearsResults() {
        launch(setupDone = true)
        readBattery()
        press("Stop and clear")
        absent("Results")
        absent("Read selected")
        shown("Session stopped. Results cleared.")
    }

    @Test fun leavingTheAppRevokesAccess() {
        val activity = launch(setupDone = true)
        readBattery()
        activity.moveToState(Lifecycle.State.STARTED)
        activity.moveToState(Lifecycle.State.RESUMED)
        absent("Results")
        absent("Read selected")
    }

    @Test fun losingWindowFocusRevokesAccess() {
        val activity = launch(setupDone = true)
        readBattery()
        activity.onActivity { it.onWindowFocusChanged(false) }
        absent("Results")
        absent("Read selected")
    }

    @Test fun approvalExpiresOnScreen() {
        launch(setupDone = true)
        readBattery()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        compose.mainClock.advanceTimeBy(2_000)
        absent("Results")
        absent("Read selected")
        shown("Session expired. Results cleared.")
    }

    @Test fun fileInspectionIsOffUntilEnabledAndStopAllTurnsItOff() {
        launch(setupDone = true)
        absent("Stop all local inspections")
        press("Allow local file inspection")
        shown("Choose a file")
        press("Stop all local inspections")
        absent("Choose a file")
    }

    /** The order a real phone sent: result, resume, focus, a 20 ms loss of focus, focus. */
    @Test fun briefFocusLossAfterThePickerKeepsTheFile() {
        val activity = returnFromPicker()
        activity.onActivity { it.onWindowFocusChanged(true); it.onWindowFocusChanged(false) }
        advance(20)
        activity.onActivity { it.onWindowFocusChanged(true) }
        advance(2_000)
        shown("One file selected")
        activity.onActivity { it.onWindowFocusChanged(false) }
        absent("Choose a file")
    }

    @Test fun lastingFocusLossAfterThePickerEndsFileAccess() {
        val activity = returnFromPicker()
        activity.onActivity { it.onWindowFocusChanged(false) }
        advance(600)
        absent("Choose a file")
        absent("One file selected")
    }

    @Test fun leavingRightAfterThePickerEndsFileAccessAtOnce() {
        val activity = returnFromPicker()
        activity.moveToState(Lifecycle.State.STARTED)
        activity.moveToState(Lifecycle.State.RESUMED)
        absent("Choose a file")
        absent("One file selected")
    }

    private fun returnFromPicker(): ActivityScenario<MainActivity> {
        val activity = launch(setupDone = true)
        press("Allow local file inspection")
        press("Choose a file")
        activity.onActivity {
            val request = shadowOf(it).nextStartedActivityForResult
            shadowOf(it).receiveResult(request.intent, android.app.Activity.RESULT_OK,
                Intent().setData(android.net.Uri.parse("content://synthetic/file")))
        }
        shown("One file selected")
        return activity
    }

    private fun advance(millis: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    @Test fun reportIsSharedOnlyWhenAskedAndMatchesThePreview() {
        launch(setupDone = true)
        val app = shadowOf(context as android.app.Application)
        press("Report a problem")
        compose.onNodeWithText("Share report").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Summary (required)").performScrollTo().performTextInput("Wrong level")
        compose.onNodeWithText("What happened? (required)").performScrollTo().performTextInput("It said 0%")
        val expected = checkNotNull(ProblemReport("Wrong level", "It said 0%", "").text())
        shown(expected)
        assertNull(app.nextStartedActivity)
        press("Share report")
        val chooser = app.nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals(expected, send.getStringExtra(Intent.EXTRA_TEXT))
        press("Include the app and Android versions")
        press("Share report")
        @Suppress("DEPRECATION") val second =
            app.nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertTrue(second.getStringExtra(Intent.EXTRA_TEXT)!!.contains("API ${android.os.Build.VERSION.SDK_INT}"))
        press("Discard report")
        press("Report a problem")
        absent(expected)
    }

    @Test fun webLinksCarryNoDeviceData() {
        launch(setupDone = true)
        mapOf("Open the project page" to "https://github.com/GoreeCloud/mobile-commander",
            "Report a security weakness privately" to
                "https://github.com/GoreeCloud/mobile-commander/security/advisories/new").forEach { (label, address) ->
            press(label)
            val intent = shadowOf(context as android.app.Application).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(address, intent.dataString)
            assertNull(intent.extras)
        }
    }

    private fun privacyPreferences() = context.getSharedPreferences("screen_privacy_v1", Context.MODE_PRIVATE)
    private fun choose(mode: ScreenshotMode) = press(context.getString(mode.label))
    private fun leaveAndReturn(activity: ActivityScenario<MainActivity>) {
        activity.moveToState(Lifecycle.State.CREATED)
        activity.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test fun screenshotsStartBlocked() {
        val activity = launch(setupDone = true)
        assertTrue(activity.secure())
        absent("Hide the picture in recent apps")
    }

    @Test fun alwaysAllowIsRememberedAndGrantsNothingElse() {
        val activity = launch(setupDone = true)
        choose(ScreenshotMode.ALWAYS)
        assertFalse(activity.secure())
        compose.onNodeWithText("Approve local inspection").performScrollTo().assertIsNotEnabled()
        absent("Choose a file")
        leaveAndReturn(activity)
        assertFalse(activity.secure())
        activity.recreate()
        assertFalse(activity.secure())
        choose(ScreenshotMode.BLOCK)
        assertTrue(activity.secure())
        activity.recreate()
        assertTrue(activity.secure())
    }

    @Test fun temporaryChoiceSurvivesTurningButEndsOnLeaving() {
        val activity = launch(setupDone = true)
        choose(ScreenshotMode.UNTIL_LEAVING)
        assertFalse(activity.secure())
        assertEquals("BLOCK", privacyPreferences().getString("screenshot_mode", null))
        activity.moveToState(Lifecycle.State.STARTED)
        activity.moveToState(Lifecycle.State.RESUMED)
        assertFalse(activity.secure())
        activity.recreate()
        assertFalse(activity.secure())
        leaveAndReturn(activity)
        assertTrue(activity.secure())
        activity.close()
        assertTrue(launch(setupDone = true).secure())
    }

    @Test fun recentAppsPictureHasItsOwnChoiceWhereAndroidSupportsIt() {
        launch(setupDone = true)
        choose(ScreenshotMode.ALWAYS)
        if (android.os.Build.VERSION.SDK_INT < 33) absent("Hide the picture in recent apps")
        else {
            compose.onNodeWithText("Hide the picture in recent apps").performScrollTo().assertIsOn()
            press("Hide the picture in recent apps")
            assertFalse(privacyPreferences().getBoolean("hide_from_recents", true))
        }
    }

    @Test fun earlierAndUnreadableChoicesAreHandled() {
        assertEquals(ScreenshotMode.ALWAYS, ScreenshotMode.restore(mapOf("allow_screenshots" to true)))
        assertEquals(ScreenshotMode.BLOCK, ScreenshotMode.restore(mapOf("allow_screenshots" to false)))
        assertEquals(ScreenshotMode.BLOCK, ScreenshotMode.restore(mapOf("allow_screenshots" to true, "screenshot_mode" to "BLOCK")))
        assertEquals(ScreenshotMode.BLOCK, ScreenshotMode.restore(mapOf("allow_screenshots" to "true")))
        assertEquals(ScreenshotMode.BLOCK, ScreenshotMode.restore(mapOf("screenshot_mode" to 7)))
        assertEquals(ScreenshotMode.BLOCK, ScreenshotMode.restore(mapOf("screenshot_mode" to "UNTIL_LEAVING")))
        privacyPreferences().edit().putBoolean("allow_screenshots", true).commit()
        assertFalse(launch(setupDone = true).secure())
    }

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 }
        return secure
    }

    @Test fun windowIsSecureAndManifestStaysLocal() {
        launch(setupDone = true).onActivity {
            assertNotEquals(0, it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        }
        val info = context.packageManager.getPackageInfo(context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
        val requested = info.requestedPermissions.orEmpty().toSet()
        assertFalse(Manifest.permission.INTERNET in requested)
        assertTrue("unexpected permissions: $requested", requested.all { it.startsWith(context.packageName) })
        assertTrue(info.services.isNullOrEmpty())
        assertTrue(info.receivers.isNullOrEmpty())
    }

    @Test fun packageUsesTheApprovedAdaptiveIcon() {
        val icon = context.getDrawable(context.applicationInfo.icon) as AdaptiveIconDrawable
        assertEquals(0xFF0E4A54.toInt(), (icon.background as ColorDrawable).color)
        assertNotNull(icon.foreground)
        if (android.os.Build.VERSION.SDK_INT >= 33) assertNotNull(icon.monochrome)
    }

    /** A tall screen keeps every control unclipped, so its measured touch area is the real one. */
    @Config(qualifiers = TALL)
    @Test fun controlsAreNamedAndLargeEnoughToTouch() {
        launch(setupDone = true)
        openEverything()
        checkControls()
    }

    @Config(qualifiers = TALL)
    @Test fun controlsHoldUpAtDoubleTextSize() {
        RuntimeEnvironment.setFontScale(2f)
        launch(setupDone = true)
        openEverything()
        checkControls()
    }

    @Test fun setupStaysReachableAtDoubleTextSize() {
        RuntimeEnvironment.setFontScale(2f)
        launch(setupDone = false)
        press("Continue")
        press("Continue")
        press("Open diagnostics")
        shown("Diagnostic access")
    }

    private fun openEverything() {
        press("Allow local file inspection")
        press("Report a problem")
        press("Battery level and charging")
        press("Approve local inspection")
        press("Read selected")
    }

    private fun checkControls() {
        val minimum = 48 * context.resources.displayMetrics.density - 1
        val nodes = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("expected the whole screen, got ${nodes.size} controls", nodes.size >= 12)
        nodes.forEach { node ->
            val label = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            assertFalse("control without a name: ${node.config}", label.isNullOrBlank())
            assertTrue("$label is too short to touch", node.touchBoundsInRoot.height >= minimum)
            assertTrue("$label is too narrow to touch", node.touchBoundsInRoot.width >= minimum)
        }
    }

    companion object { private const val TALL = "w411dp-h6000dp-xhdpi" }
}
