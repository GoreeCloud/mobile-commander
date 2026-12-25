package com.goreecloud.mobilecommander

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Duration
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Runs the real activity on simulated Android versions. This is not emulator or device evidence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36, 37], qualifiers = "w411dp-h891dp-xhdpi")
class MainActivityFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var scenario: ActivityScenario<MainActivity>? = null

    private val keys = FakeKeys()

    private val approvalKeys = FakeApprovalKeys()

    @Before fun fakeKeys() {
        context.remote.keys = keys
        context.remote.approvals.keys = approvalKeys
    }

    @After fun close() {
        context.remote.unpair()
        scenario?.close()
    }

    /** Android's key storage does not exist here. The real one is checked on emulators and a phone. */
    private class FakeKeys : RemoteKeys {
        var public: ByteArray? = null
        val questions = LinkedBlockingQueue<HubConnection.Message>()
        @Volatile var confirmed = false
        @Volatile var offered: String? = null
        val desk = FakeDesk()
        override fun approvals(hub: RemoteHub): ApprovalHub = desk
        val answers = LinkedBlockingQueue<String>()
        @Volatile var connections = 0
        @Volatile var failure: IOException? = null
        override fun create() = "phone".toByteArray().also { public = it }
        override fun publicKey() = public
        override fun delete() { public = null }
        override fun connect(hub: RemoteHub): HubConnection {
            connections++
            return object : HubConnection {
                override fun hello() { failure?.let { throw it } }
                override fun next(known: String?) = questions.poll(50, TimeUnit.MILLISECONDS)
                override fun offer(key: String) = confirmed.also { offered = key }
                override fun answer(id: String, status: String, text: String) { answers += "$id $status $text" }
                override fun close() = Unit
            }
        }
    }

    /** Signs with a real key, but asks nobody for a fingerprint. */
    private class FakeApprovalKeys : ApprovalKeys {
        var pair: java.security.KeyPair? = null
        var noLock = false
        var result: ApprovalKeys.Result? = null
        var asked = 0
        override fun create(): ByteArray {
            if (noLock) error("no screen lock")
            return KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().also { pair = it }.public.encoded
        }
        override fun publicKey() = pair?.public?.encoded
        override fun delete() { pair = null }
        override fun sign(activity: Activity, title: String, text: () -> String, done: (ApprovalKeys.Result) -> Unit) {
            asked++
            done(result ?: text().let { words -> ApprovalKeys.Result.Signed(words,
                Signature.getInstance("SHA256withECDSA").run { initSign(pair!!.private); update(words.toByteArray()); sign() }) })
        }
    }

    private class FakeDesk : ApprovalHub {
        val waiting = mutableListOf<String>()
        val statements = mutableMapOf<String, String>()
        val parts = mutableMapOf<String, ByteArray>()
        val decisions = mutableListOf<List<String>>()
        @Volatile var failure: IOException? = null
        fun add(change: String, before: String?, after: String?, statement: (String) -> String = { it }) {
            before?.let { parts["$change before"] = it.toByteArray() }
            after?.let { parts["$change after"] = it.toByteArray() }
            statements[change] = statement(ChangeRequestTest.statement(change, before?.toByteArray(), after?.toByteArray()))
            waiting.add(0, change)
        }
        override fun changes(): ApprovalHub.Waiting { failure?.let { throw it }; return ApprovalHub.Waiting("Home Server", waiting.toList()) }
        override fun statement(change: String) = statements.getValue(change)
        override fun contents(change: String, part: String, most: Int) = parts["$change $part"]
        override fun decide(change: String, decision: ChangeRequest.Decision, until: String, signature: String) {
            failure?.let { throw it }
            decisions += listOf(change, decision.word, until, signature)
            waiting.remove(change)
        }
    }

    private fun setUpApprovals(): ServiceController<RemoteAccessService> {
        keys.confirmed = true
        launch(setupDone = true)
        // Android grants the second one when the app is installed.
        shadowOf(context as Application).grantPermissions("android.permission.POST_NOTIFICATIONS", "android.permission.HIDE_OVERLAY_WINDOWS")
        pair()
        press("Approve changes")
        press("Set up approvals")
        press("Back", described = true)
        press("Turn on")
        return startedService()
    }

    @Test fun approvalsAloneAreEnoughToTurnOnAndNeedTheHubsYes() {
        keys.confirmed = false
        launch(setupDone = true)
        shadowOf(context as Application).grantPermissions("android.permission.POST_NOTIFICATIONS")
        pair()
        compose.onNodeWithText("Turn on").performScrollTo().assertIsNotEnabled()
        press("Approve changes")
        approvalKeys.noLock = true
        press("Set up approvals")
        shown("Android could not make the key. Set a screen lock on this phone, then try again.")
        approvalKeys.noLock = false
        press("Set up approvals")
        shown(codeOnScreen(checkCode(approvalKeys.publicKey()!!)))
        press("Back", described = true)
        shown("Compare codes")
        press("Turn on")
        val service = startedService()
        eventually("Connected")
        assertEquals(hex(approvalKeys.publicKey()!!), keys.offered)
        keys.confirmed = true
        eventually("On")
        press("Approve changes")
        press("Stop approving on this phone")
        assertNull(approvalKeys.pair)
        service.destroy()
    }

    @Test fun aWaitingChangeIsShownSignedAndSent() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\ntwo\n", "one\n2\n")
        keys.desk.add("e8", null, "new\n")
        keys.questions += HubConnection.Changes("a1", 2)
        eventually("2 changes wait")
        val notice = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.map { it.extras.getString(Notification.EXTRA_TITLE) }
        assertTrue(notice.toString(), "2 changes wait" in notice)
        press("Look at it")
        eventually("Allow this edit?")
        shown("plan.txt")
        shown("shared / notes")
        shown("- two")
        shown("+ 2")
        shown("1 more change waits after this one.")
        scenario!!.recreate()
        shown("Allow this edit?")
        assertEquals(0, approvalKeys.asked)
        press("Approve")
        eventually("Done")
        val (change, decision, until, signature) = keys.desk.decisions.single()
        assertEquals("e7" to "apply", change to decision)
        assertTrue(Duration.between(Instant.now(), Instant.parse(until)).seconds in 60..120)
        val signed = keys.desk.statements["e7"] + "decision: apply\nuntil: $until\n"
        assertTrue(Signature.getInstance("SHA256withECDSA").run { initVerify(approvalKeys.pair!!.public); update(signed.toByteArray()); verify(unhex(signature)!!) })
        assertEquals(Approvals.Outcome.APPROVED, context.remote.approvals.last?.outcome)
        press("Next change")
        eventually("Allow this new file?")
        press("Don’t allow")
        eventually("Turned down")
        scenario!!.recreate()
        shown("Turned down")
        assertEquals("discard", keys.desk.decisions.last()[1])
        press("Back to Access")
        lastDecision("You turned down plan.txt at ")
        // Opening the page again is not a redraw, so it asks the hub.
        keys.desk.add("e9", null, "new\n")
        keys.questions += HubConnection.Changes("a2", 1)
        eventually("A change waits")
        press("Look at it")
        eventually("Allow this new file?")
        press("Decide later")
        context.remote.unpair()
        assertNull(context.remote.approvals.last)
        service.destroy()
    }

    @Test fun nothingIsSentWithoutTheFingerprintOrForAnAlteredChange() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\n", "two\n")
        keys.questions += HubConnection.Changes("a1", 1)
        eventually("A change waits")
        press("Look at it")
        eventually("Allow this edit?")
        approvalKeys.result = ApprovalKeys.Result.Cancelled
        press("Approve")
        shown("Allow this edit?")
        assertTrue(keys.desk.decisions.isEmpty())
        press("Decide later")
        keys.desk.parts["e7 after"] = "evil\n".toByteArray()
        press("Look at it")
        eventually("Don’t trust this")
        absent("Approve")
        press("Back to Access")
        keys.desk.parts["e7 after"] = "two\n".toByteArray()
        keys.desk.statements["e7"] = keys.desk.statements.getValue("e7") + "extra: 1\n"
        press("Look at it")
        eventually("Don’t trust this")
        absent("Approve")
        service.destroy()
    }

    @Test fun removingAsksTwiceAndALostAnswerIsNotCalledDone() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\n", null)
        keys.questions += HubConnection.Changes("a1", 1)
        eventually("A change waits")
        press("Look at it")
        eventually("Allow this removal?")
        shown("This removes the file.")
        absent("Yes, I am sure")
        press("Approve…")
        assertEquals(0, approvalKeys.asked)
        keys.desk.failure = IOException("lost")
        press("Yes, I am sure")
        eventually("Not sure it arrived")
        scenario!!.recreate()
        shown("Not sure it arrived")
        assertEquals(Approvals.Outcome.UNSURE, context.remote.approvals.last?.outcome)
        keys.desk.failure = ApprovalHub.Away()
        press("Try again")
        eventually("Can’t get the change")
        keys.desk.failure = ApprovalHub.Refused("The file changed meanwhile.")
        press("Try again")
        eventually("The file changed meanwhile.")
        // Looking again is not a decision, so what was said about the last one stays.
        press("Back to Access")
        lastDecision("Your answer about plan.txt at ")
        service.destroy()
    }

    @Test fun unpairingAlsoDeletesTheApprovalKey() {
        setUpApprovals().destroy()
        assertNotNull(approvalKeys.pair)
        context.remote.unpair()
        assertNull(approvalKeys.pair)
        assertEquals(Approvals.Setup.OFF, RemoteChoices(context).approvals)
    }

    private fun pair() {
        enterCode(RemoteAgentTest.CODE)
        press("Pair with this hub")
        shown("Off")
    }

    private fun enterCode(text: String) {
        compose.onNodeWithContentDescription("Enter the pairing code here").performScrollTo().performTextInput(text)
    }

    private fun lastDecision(start: String) {
        compose.onNodeWithText(start, substring = true).performScrollTo().assertIsDisplayed()
    }

    /** The work happens on another thread, so look again for a few seconds. */
    private fun eventually(text: String) {
        val end = System.nanoTime() + 5_000_000_000
        while (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() && System.nanoTime() < end) {
            Thread.sleep(20)
            ShadowLooper.idleMainLooper()
        }
        shown(text)
    }

    private fun androidBlocks(blocked: Boolean) {
        val callbacks = shadowOf(context.getSystemService(ConnectivityManager::class.java)).networkCallbacks
        assertEquals(1, callbacks.size)
        callbacks.single().onBlockedStatusChanged(ShadowNetwork.newInstance(1), blocked)
    }

    private fun startedService(): ServiceController<RemoteAccessService> {
        val intent = checkNotNull(shadowOf(context as Application).nextStartedService)
        assertEquals(RemoteAccessService::class.java.name, intent.component?.className)
        return Robolectric.buildService(RemoteAccessService::class.java, intent).create().startCommand(0, 1)
    }

    private fun turnOn(): ServiceController<RemoteAccessService> {
        shadowOf(context as Application).grantPermissions("android.permission.POST_NOTIFICATIONS")
        pair()
        press("Battery")
        press("Turn on")
        return startedService()
    }

    @Test fun remoteAccessNeedsPairingAndAChoiceAndStaysOff() {
        launch(setupDone = true)
        shown("Pair your hub")
        absent("Turn on")
        enterCode("hello")
        press("Pair with this hub")
        shown("This isn’t a pairing code. Copy the whole code from your hub.")
        compose.onNodeWithContentDescription("Enter the pairing code here").performTextClearance()
        pair()
        shown("Nothing leaves this phone. Choose what your hub may read, then turn it on.")
        compose.onNodeWithText("Turn on").performScrollTo().assertIsNotEnabled()
        assertNull(shadowOf(context as Application).nextStartedService)
        assertEquals(0, keys.connections)
    }

    @Test fun pastingReadsTheClipboardOnlyOnThatTap() {
        context.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("code", RemoteAgentTest.CODE))
        launch(setupDone = true)
        assertNull(RemoteChoices(context).hub)
        press("Paste and pair")
        shown("Off")
        assertEquals("127.0.0.1:8455", RemoteChoices(context).hub?.address)
    }

    @Test fun remoteAccessIsVisibleAnswersAndStopsFromTheNotification() {
        launch(setupDone = true)
        val service = turnOn()
        eventually("Your hub can read one thing.")
        val notification = shadowOf(service.get()).lastForegroundNotification
        assertEquals("Remote access is on", notification.extras.getString(Notification.EXTRA_TITLE))
        assertNotEquals(0, notification.flags and Notification.FLAG_ONGOING_EVENT)
        keys.questions += HubConnection.Question("1", "battery")
        keys.questions += HubConnection.Question("2", "storage")
        assertTrue(keys.answers.poll(5, TimeUnit.SECONDS)!!.startsWith("1 ok "))
        assertEquals("2 denied ", keys.answers.poll(5, TimeUnit.SECONDS))
        val stop = shadowOf(notification.actions.single().actionIntent).savedIntent
        ShadowLooper.idleMainLooper()
        compose.onNodeWithText("Your hub can read one thing. The last was battery, at ", substring = true).assertIsDisplayed()
        service.withIntent(stop).startCommand(0, 2)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        shown("Nothing leaves this phone.")
        keys.questions += HubConnection.Question("3", "battery")
        assertNull(keys.answers.poll(300, TimeUnit.MILLISECONDS))
        service.destroy()
    }

    @Test fun remoteAccessEndsByItselfAfterAnHour() {
        launch(setupDone = true)
        val service = turnOn()
        // Sleeping counts toward the owner's hour but must not end access as if the service had died.
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(RemoteAccessService.LIMIT_MILLIS - 1_000))
        ShadowLooper.idleMainLooper()
        shown("Turn off")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        ShadowLooper.idleMainLooper()
        shown("Remote access turned itself off after one hour.")
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    @Test fun remoteAccessRefusesToRunWithoutItsNotification() {
        launch(setupDone = true)
        pair()
        press("Battery")
        shadowOf(context as Application).grantPermissions("android.permission.POST_NOTIFICATIONS")
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        press("Turn on")
        shown("Open notification settings")
        assertNull(shadowOf(context as Application).nextStartedService)
    }

    @Test fun remoteAccessStoppedBeforeItBeginsNeverConnects() {
        launch(setupDone = true)
        shadowOf(context as Application).grantPermissions("android.permission.POST_NOTIFICATIONS")
        pair()
        press("Battery")
        press("Turn on")
        press("Turn off")
        val service = startedService()
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertEquals(0, keys.connections)
        service.destroy()
    }

    @Test fun unpairingDeletesTheKeyAndChoices() {
        launch(setupDone = true)
        pair()
        press("Battery")
        go("Settings", "Your hub")
        compose.onNodeWithText(codeOnScreen(RemoteAgentTest.EXPECTED)).assertIsDisplayed()
        press("Unpair this hub")
        press("Keep it")
        assertNotNull(keys.public)
        press("Unpair this hub")
        press("Unpair and delete the key")
        shown("Not paired")
        go("Access")
        shown("Pair your hub")
        assertNull(keys.public)
        assertTrue(RemoteChoices(context).allowed.isEmpty())
    }

    private fun codeOnScreen(code: String) = code.split('-').chunked(2).joinToString("\n") { it.joinToString("  ") }

    @Test fun choicesCountAtOnceWhileRemoteAccessIsOn() {
        launch(setupDone = true)
        val service = turnOn()
        eventually("Connected")
        press("Storage space")
        shown("Your hub can read two things.")
        press("Battery")
        keys.questions += HubConnection.Question("1", "battery")
        keys.questions += HubConnection.Question("2", "storage")
        assertEquals("1 denied ", keys.answers.poll(5, TimeUnit.SECONDS))
        assertTrue(keys.answers.poll(5, TimeUnit.SECONDS)!!.startsWith("2 ok "))
        ShadowLooper.idleMainLooper()
        press("Storage space")
        compose.onNodeWithText("Your hub can’t read anything right now. The last was storage space, at ", substring = true).assertIsDisplayed()
        keys.questions += HubConnection.Question("3", "storage")
        assertEquals("3 denied ", keys.answers.poll(5, TimeUnit.SECONDS))
        service.destroy()
    }

    @Test fun changingHowLongItStaysOnCountsFromThatMoment() {
        launch(setupDone = true)
        val service = turnOn()
        go("Stays on")
        press("Until I turn it off")
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(3 * RemoteAccessService.LIMIT_MILLIS))
        ShadowLooper.idleMainLooper()
        press("One hour")
        press("Back", described = true)
        shown("Turn off")
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(RemoteAccessService.LIMIT_MILLIS + 1_000))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        ShadowLooper.idleMainLooper()
        shown("Remote access turned itself off after one hour.")
        service.destroy()
    }

    @Test fun waitingShowsTheCodeToCompare() {
        keys.failure = HubConnection.NotApproved()
        launch(setupDone = true)
        val service = turnOn()
        eventually("Compare codes")
        shown(codeOnScreen(RemoteAgentTest.EXPECTED))
        absent("Battery")
        press("Stop waiting")
        shown("Off")
        service.destroy()
    }

    /** What my phone did on December 24: the setting was off, and the app blamed the private network. */
    @Test fun aBlockByAndroidIsNamedWithTheSettingThatFixesIt() {
        keys.failure = IOException()
        launch(setupDone = true)
        val service = turnOn()
        eventually("Can’t reach your hub")
        androidBlocks(true)
        shown("Blocked by Android")
        shown("Turn on Allow network access")
        assertEquals("Blocked by Android", notificationText(service))
        press("Open app info")
        val settings = shadowOf(context as Application).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.action)
        assertEquals("package:${context.packageName}", settings.dataString)
        keys.failure = null
        androidBlocks(false)
        eventually("Connected")
        absent("Blocked by Android")
        service.destroy()
    }

    @Test fun aWorkingConnectionIsNeverCalledBlocked() {
        launch(setupDone = true)
        val service = turnOn()
        eventually("Connected")
        androidBlocks(true)
        shown("Connected")
        absent("Blocked by Android")
        press("Turn off")
        assertFalse(context.remote.blocked)
        assertTrue(shadowOf(context.getSystemService(ConnectivityManager::class.java)).networkCallbacks.isEmpty())
        service.destroy()
    }

    private fun notificationText(service: ServiceController<RemoteAccessService>): String? {
        ShadowLooper.idleMainLooper()
        return shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.last()
            .extras.getString(Notification.EXTRA_TEXT)
    }

    @Test fun damagedRemoteChoicesAllowNothing() {
        context.getSharedPreferences("remote_access_v1", Context.MODE_PRIVATE).edit()
            .putInt("hub", 3).putString("allowed", "BATTERY_STATUS").putString("unlimited", "true").commit()
        val choices = RemoteChoices(context)
        assertNull(choices.hub)
        assertTrue(choices.allowed.isEmpty())
        assertFalse(choices.unlimited)
    }

    private fun launch(setupDone: Boolean): ActivityScenario<MainActivity> {
        if (setupDone) context.getSharedPreferences("local_guidance_v1", Context.MODE_PRIVATE)
            .edit().putInt("setup_step", GuidanceProgress.COMPLETE).commit()
        return ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
    }
    private fun press(text: String, described: Boolean = false) {
        val name = if (described) hasContentDescription(text) else hasText(text)
        compose.onNode(name and hasClickAction()).performScrollTo().performClick()
    }
    private fun go(vararg places: String) = places.forEach { press(it) }
    private fun absent(text: String) = compose.onAllNodesWithText(text).assertCountEquals(0)
    private fun shown(text: String) = compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    private fun readBattery() {
        go("Inspect", "Battery", "Read 1 detail")
        shown("Results clear in")
    }
    private fun nothingIsReadable() {
        absent("Results clear in")
        absent("Read again")
    }

    @Test fun firstRunTeachesWithoutGrantingAccess() {
        launch(setupDone = false)
        shown("Your phone answers")
        absent("Inspect")
        press("Continue")
        press("Back")
        shown("Your phone answers")
        press("Continue")
        press("Continue")
        press("Start")
        absent("Turn on")
        go("Inspect")
        compose.onNodeWithText("Choose what to read").performScrollTo().assertIsNotEnabled()
        nothingIsReadable()
    }

    @Test fun setupIsRememberedButAccessIsNot() {
        val first = launch(setupDone = true)
        readBattery()
        first.recreate()
        absent("Your phone answers")
        nothingIsReadable()
        compose.onNodeWithText("Choose what to read").performScrollTo().assertIsNotEnabled()
    }

    @Test fun tipsCanBeHiddenAndComeBackWithTheGuide() {
        launch(setupDone = true)
        val tip = "Tip: tick a detail, then tap Read. Leaving this screen clears the results."
        go("Inspect")
        shown(tip)
        press("Got it")
        absent(tip)
        go("Settings", "Setup guide and tips")
        shown("Your phone answers")
        press("Close the guide")
        go("Inspect")
        shown(tip)
    }

    @Test fun backgroundLimitsReportAndroidSettingsWithoutGuessing() {
        launch(setupDone = true)
        shadowOf(context.getSystemService(android.os.PowerManager::class.java)).setIsPowerSaveMode(true)
        val standby = if (android.os.Build.VERSION.SDK_INT >= 33) "No" else "Android does not say"
        assertEquals("Notifications allowed for this app: Yes\nBackground use restricted for this app: No\n" +
            "Battery Saver on: Yes\nUnrestricted battery use for this app: No\nLow Power Standby on: $standby",
            LocalDiagnostics(context).collect(com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability.BACKGROUND_LIMITS))
        go("Inspect", "Background limits", "Read 1 detail")
        listOf("Notifications allowed for this app", "Background use restricted for this app", "Battery Saver on",
            "Unrestricted battery use for this app", "Low Power Standby on").forEach { shown(it) }
        compose.onAllNodesWithText("Yes").assertCountEquals(2)
    }

    @Test fun oneTapReadsOnlyWhatWasTicked() {
        launch(setupDone = true)
        go("Inspect", "Battery", "Device details", "Read 2 details")
        shown("Battery")
        shown("Processors")
        absent("Storage space")
        absent("Background limits")
    }

    @Test fun stopClearsResults() {
        launch(setupDone = true)
        readBattery()
        press("Clear now")
        nothingIsReadable()
        shown("Results cleared.")
    }

    @Test fun openingAnotherScreenClearsResults() {
        launch(setupDone = true)
        readBattery()
        go("Settings", "Inspect")
        nothingIsReadable()
        compose.onNodeWithText("Choose what to read").performScrollTo().assertIsNotEnabled()
    }

    @Test fun leavingTheAppRevokesAccess() {
        val activity = launch(setupDone = true)
        readBattery()
        activity.moveToState(Lifecycle.State.STARTED)
        activity.moveToState(Lifecycle.State.RESUMED)
        nothingIsReadable()
    }

    @Test fun losingWindowFocusRevokesAccess() {
        val activity = launch(setupDone = true)
        readBattery()
        activity.onActivity { it.onWindowFocusChanged(false) }
        nothingIsReadable()
    }

    @Test fun approvalExpiresOnScreen() {
        launch(setupDone = true)
        readBattery()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        compose.mainClock.advanceTimeBy(2_000)
        nothingIsReadable()
        shown("60 seconds passed. Results cleared.")
    }

    @Test fun leavingTheFileScreenForgetsTheFile() {
        returnFromPicker()
        press("Back", described = true)
        go("Check a file’s name, size and type")
        shown("Choose a file")
        absent("Chosen file")
    }

    /** Android opens the picker again for the same file. The second check must also show an answer. */
    @Test fun theSameFileCanBeCheckedTwice() {
        val activity = returnFromPicker()
        eventually("No details for this file")
        press("Choose another file")
        pickFile(activity)
        eventually("No details for this file")
    }

    /** The order a real phone sent: result, resume, focus, a 20 ms loss of focus, focus. */
    @Test fun briefFocusLossAfterThePickerKeepsTheFile() {
        val activity = returnFromPicker()
        activity.onActivity { it.onWindowFocusChanged(true); it.onWindowFocusChanged(false) }
        advance(20)
        activity.onActivity { it.onWindowFocusChanged(true) }
        advance(2_000)
        shown("Chosen file")
        activity.onActivity { it.onWindowFocusChanged(false) }
        absent("Chosen file")
    }

    @Test fun lastingFocusLossAfterThePickerEndsFileAccess() {
        val activity = returnFromPicker()
        activity.onActivity { it.onWindowFocusChanged(false) }
        advance(600)
        absent("Chosen file")
        shown("Choose a file")
    }

    @Test fun leavingRightAfterThePickerEndsFileAccessAtOnce() {
        val activity = returnFromPicker()
        activity.moveToState(Lifecycle.State.STARTED)
        activity.moveToState(Lifecycle.State.RESUMED)
        absent("Chosen file")
        shown("Choose a file")
    }

    private fun returnFromPicker(): ActivityScenario<MainActivity> {
        val activity = launch(setupDone = true)
        go("Inspect", "Check a file’s name, size and type", "Choose a file")
        pickFile(activity)
        shown("Chosen file")
        return activity
    }

    private fun pickFile(activity: ActivityScenario<MainActivity>) {
        activity.onActivity {
            val request = shadowOf(it).nextStartedActivityForResult
            shadowOf(it).receiveResult(request.intent, android.app.Activity.RESULT_OK,
                Intent().setData(android.net.Uri.parse("content://synthetic/file")))
        }
    }

    private fun advance(millis: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        compose.waitForIdle()
    }

    @Test fun reportIsSharedOnlyWhenAskedAndMatchesThePreview() {
        launch(setupDone = true)
        val app = shadowOf(context as android.app.Application)
        go("Settings", "Report a problem")
        compose.onNodeWithText("Share report").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Summary").performScrollTo().performTextInput("Wrong level")
        compose.onNodeWithText("What happened?").performScrollTo().performTextInput("It said 0%")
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
        press("Back", described = true)
        press("Report a problem")
        absent(expected)
    }

    @Test fun webLinksCarryNoDeviceData() {
        launch(setupDone = true)
        go("Settings")
        mapOf("Project page" to "https://github.com/GoreeCloud/mobile-commander",
            "Report a security weakness" to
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
        go("Settings", "Screenshots")
        choose(ScreenshotMode.ALWAYS)
        assertFalse(activity.secure())
        assertEquals(RemoteAccess.Phase.OFF, context.remote.phase)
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
        go("Settings", "Screenshots")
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
        go("Settings", "Screenshots")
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

    @Test fun windowIsSecureAndTheManifestAsksForNothingElse() {
        launch(setupDone = true).onActivity {
            assertNotEquals(0, it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        }
        val info = context.packageManager.getPackageInfo(context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
        val requested = info.requestedPermissions.orEmpty()
            .filterNot { it.startsWith(context.packageName) }.toSet()
        assertEquals(setOf(Manifest.permission.INTERNET, Manifest.permission.ACCESS_NETWORK_STATE, Manifest.permission.FOREGROUND_SERVICE,
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_BIOMETRIC", "android.permission.HIDE_OVERLAY_WINDOWS"), requested)
        val service = info.services!!.single()
        assertEquals(RemoteAccessService::class.java.name, service.name)
        assertFalse(service.exported)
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
        checkEveryScreen()
    }

    @Config(qualifiers = TALL)
    @Test fun controlsHoldUpAtDoubleTextSize() {
        RuntimeEnvironment.setFontScale(2f)
        launch(setupDone = true)
        checkEveryScreen()
    }

    @Test fun setupStaysReachableAtDoubleTextSize() {
        RuntimeEnvironment.setFontScale(2f)
        launch(setupDone = false)
        press("Continue")
        press("Continue")
        press("Start")
        shown("Pair your hub")
    }

    private fun checkEveryScreen() {
        checkControls(4) // three places and the pairing field; the button names itself by what is entered
        pair()
        checkControls(10)
        go("Approve changes"); checkControls(2); press("Back", described = true)
        go("Stays on"); checkControls(3); press("Back", described = true)
        go("Inspect"); checkControls(10)
        go("Battery", "Storage space", "Device details", "Background limits", "Read 4 details"); checkControls(5)
        press("Clear now")
        go("Check a file’s name, size and type"); checkControls(2); press("Back", described = true)
        go("Settings"); checkControls(10)
        go("Screenshots", "Always allow"); checkControls(4); press("Back", described = true)
        go("Your hub", "Unpair this hub"); checkControls(3); press("Back", described = true)
        go("Report a problem"); checkControls(6)
    }

    private fun checkControls(expected: Int) {
        val minimum = 48 * context.resources.displayMetrics.density - 1
        val nodes = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("expected $expected controls or more, got ${nodes.size}", nodes.size >= expected)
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
