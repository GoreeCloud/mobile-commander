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
        var deny: java.security.KeyPair? = null
        /** While true, Android's prompt stays open until [answer] is called. */
        var open = false
        var answer: () -> Unit = {}
        var title = ""
        var detail: String? = null
        val signed = mutableListOf<String>()
        override fun sign(activity: Activity, title: String, detail: String?, text: () -> String, done: (ApprovalKeys.Result) -> Unit) {
            asked++
            this.title = title
            this.detail = detail
            answer = { done(result ?: text().let { signed += it; ApprovalKeys.Result.Signed(it, by(pair!!, it)) }) }
            if (!open) answer()
        }
        override fun createDeny(): ByteArray =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().also { deny = it }.public.encoded
        override fun denyKey() = deny?.public?.encoded
        override fun deleteDeny() { deny = null }
        var denyBroken = false
        override fun signDeny(text: String) = deny?.takeIf { !denyBroken }?.let { by(it, text) }
        private fun by(pair: java.security.KeyPair, text: String) =
            Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(text.toByteArray()); sign() }
    }

    private class FakeDesk : ApprovalHub {
        val waiting = mutableListOf<String>()
        val statements = mutableMapOf<String, String>()
        val parts = mutableMapOf<String, ByteArray>()
        val decisions = mutableListOf<List<String>>()
        @Volatile var failure: IOException? = null
        var denyKeys = true
        fun add(change: String, before: String?, after: String?, statement: (String) -> String = { it }) {
            before?.let { parts["$change before"] = it.toByteArray() }
            after?.let { parts["$change after"] = it.toByteArray() }
            statements[change] = statement(ChangeRequestTest.statement(change, before?.toByteArray(), after?.toByteArray()))
            waiting.add(0, change)
        }
        override fun changes(): ApprovalHub.Waiting { failure?.let { throw it }; return ApprovalHub.Waiting("Home Server", waiting.toList(), denyKeys, running = running.toList()) }
        override fun statement(change: String) = ApprovalHub.Statement(statements.getValue(change), denyKeys)
        override fun contents(change: String, part: String, most: Int) = parts["$change $part"]
        fun addMerge(change: String, tests: ByteArray = MergeRequestTest.tests(), files: ByteArray = MergeRequestTest.files(), guard: Boolean = false, unseen: Boolean = false) {
            parts["$change tests"] = tests
            parts["$change files"] = files
            statements[change] = MergeRequestTest.statement(change, tests, files, guard, unseen)
            waiting.add(0, change)
            now = ApprovalHub.Now(true, false, MergeTest.list(tests)!!, emptyList())
        }
        val running = mutableListOf<String>()
        fun addCommand(change: String, statement: String = CommandRequestTest.statement(change)) {
            statements[change] = statement
            waiting.add(0, change)
        }
        fun addWeb(change: String, statement: String) {
            statements[change] = statement
            waiting.add(0, change)
            now = ApprovalHub.Now(true, false, emptyList(), emptyList())
        }
        @Volatile var outcome: CommandOutcome? = CommandOutcome("running", null, null, null, "", false)
        override fun outcome(change: String) = outcome ?: throw ApprovalHub.Away()
        lateinit var now: ApprovalHub.Now
        var asTested: Boolean? = true
        var refuse: String? = null
        override fun now(change: String) = now
        override fun decide(change: String, decision: ChangeRequest.Decision, until: String, signature: String, deny: DenyKey?): Boolean? {
            failure?.let { throw it }
            decisions += listOfNotNull(change, decision.word, until, signature, deny?.key, deny?.vouched)
            waiting.remove(change)
            refuse?.let { throw ApprovalHub.Refused(it) }
            return asTested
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
        popup("Claude wants to edit a file")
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
        assertNull(note(ApprovalPopup.CHANGE))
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

    // ---- Merging pull requests ----

    /** Approvals are on, and the page with what waits is open. */
    private fun look(title: String): ServiceController<RemoteAccessService> {
        val service = setUpApprovals()
        eventually("Connected")
        waits(1)
        popup("Something waits for you")
        eventually("A change waits")
        press("Look at it")
        eventually(title)
        return service
    }

    @Test fun aMergeIsShownWithItsTestsAndFilesAndSignedExactly() {
        keys.desk.addMerge("m3")
        val service = look("Merge this?")
        shown("Say \"no\" clearly")
        shown("mobile-commander, pull request 12")
        shown("Claude asks to add this to the main version. Anyone can see it there.")
        // Nothing about a merge can be approved from the popup, and the popup does not say what it is.
        assertTrue(buttons(note(ApprovalPopup.CHANGE)!!).isEmpty())
        press("Tests")
        shown("All 2 passed")
        shown("8 min")
        shown("Checks the rules and the hub")
        scenario!!.recreate()
        shown("8 min")
        press("Back", described = true)
        press("What changes")
        shown("1 line added, 1 removed")
        press("hub.go")
        shown("- two")
        shown("+ 2")
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        shown("The program, 1 file")
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        shown("Merge this?")
        assertEquals(0, approvalKeys.asked)
        press("Approve merge")
        eventually("The main version is now exactly what the tests checked.")
        assertEquals("Merge mobile-commander #12", approvalKeys.title)
        val (change, decision, until, signature) = keys.desk.decisions.single()
        assertEquals("m3" to "apply", change to decision)
        assertTrue(checked(approvalKeys.pair!!, keys.desk.statements["m3"] + "decision: apply\nuntil: $until\n", signature))
        assertNull(note(ApprovalPopup.CHANGE))
        press("Back to Access")
        lastDecision("You approved mobile-commander #12 at ")
        service.destroy()
    }

    @Test fun aMergeThatChangesTheTestsOrHidesSomethingAsksTwice() {
        // The request says neither, but its files do.
        keys.desk.addMerge("m3", files = MergeRequestTest.files(MergeRequestTest.file("ci/run.yml", "@@ -1 +1 @@\n-a\n+b", guard = true), MergeRequestTest.file("app/icon.png", null)))
        val service = look("Merge this?")
        shown("This changes the tests that protect the project. Look at what is marked before you decide.")
        shown("Part of this can’t be shown here. Look at it on GitHub before you decide.")
        press("icon.png")
        shown("Its lines can’t be shown here, because it is not text or too long. Look at it on GitHub.")
        press("Back", described = true)
        press("run.yml")
        shown("This file decides how the project is tested.")
        shown("+ b")
        press("Back", described = true)
        absent("Approve merge")
        press("Approve…")
        assertEquals(0, approvalKeys.asked)
        keys.desk.asTested = false
        press("Yes, I am sure")
        eventually("But the main version is not exactly what the tests checked. Look at it on GitHub.")
        service.destroy()
    }

    @Test fun aMergeThatIsNotReadyCanOnlyBeTurnedDown() {
        keys.desk.addMerge("m3")
        keys.desk.now = ApprovalHub.Now(false, false, MergeTest.list(MergeRequestTest.tests("android" to "failed", "core-policy" to "running"))!!,
            listOf("The test android failed.", "The test core-policy is still running.", "It is still a draft."))
        val service = look("Not ready yet")
        shown("Failed")
        shown("Running")
        shown("It is still a draft.")
        absent("The test android failed.")
        absent("Approve merge")
        // Even if the hub calls it ready, a failed test keeps it from being approved.
        press("Decide later")
        keys.desk.now = ApprovalHub.Now(true, false, keys.desk.now.tests, emptyList())
        press("Look at it")
        eventually("Not ready yet")
        absent("Approve merge")
        // Nor do passed tests help if GitHub would refuse it for another reason.
        press("Decide later")
        keys.desk.now = ApprovalHub.Now(false, false, MergeTest.list(MergeRequestTest.tests())!!, listOf("It is still a draft."))
        press("Look at it")
        eventually("Not ready yet")
        shown("It is still a draft.")
        absent("Approve merge")
        press("Don’t allow")
        eventually("Turned down")
        shown("Nothing was merged: mobile-commander #12 stays as it is.")
        assertEquals("discard", keys.desk.decisions.single()[1])
        service.destroy()
    }

    @Test fun aMergeThatMovedOnCannotBeApprovedAndCanBeRemoved() {
        keys.desk.addMerge("m3")
        keys.desk.now = ApprovalHub.Now(false, true, keys.desk.now.tests, emptyList())
        val service = look("It changed")
        absent("Approve merge")
        press("Remove this request")
        eventually("Turned down")
        assertEquals("discard", keys.desk.decisions.single()[1])
        service.destroy()
    }

    @Test fun aMergeThatDidNotHappenIsNeverCalledDone() {
        val service = setUpApprovals()
        eventually("Connected")
        for ((reason, title, outcome) in listOf(
            Triple("It changed after you looked, so nothing was merged.", "It changed", Approvals.Outcome.REFUSED),
            Triple("Nothing was merged. It is still a draft.", "Nothing was merged", Approvals.Outcome.REFUSED),
            Triple("GitHub did not say whether it was merged. Look there before you ask again.", "Look on GitHub", Approvals.Outcome.UNSURE))) {
            keys.desk.addMerge("m3")
            keys.desk.refuse = reason
            waits(1)
            eventually("A change waits")
            press("Look at it")
            eventually("Merge this?")
            press("Approve merge")
            eventually(title)
            shown(reason)
            assertEquals(outcome, context.remote.approvals.last?.outcome)
            press("Back to Access")
        }
        service.destroy()
    }

    @Test fun alteredTestsOrFilesOfAMergeAreNotTrusted() {
        keys.desk.addMerge("m3")
        keys.desk.parts["m3 files"] = MergeRequestTest.files(MergeRequestTest.file("hub/hub.go", "@@ -1 +1 @@\n-two\n+3"))
        val service = look("Don’t trust this")
        absent("Approve merge")
        press("Back to Access")
        keys.desk.parts["m3 files"] = MergeRequestTest.files()
        keys.desk.parts["m3 tests"] = MergeRequestTest.tests("android" to "passed")
        press("Look at it")
        eventually("Don’t trust this")
        service.destroy()
    }

    @Test fun aMergeThatPublishesAWebsiteSaysSoAndShowsItFirst() {
        keys.desk.addMerge("m3")
        keys.desk.statements["m3"] = keys.desk.statements.getValue("m3").replace("merge approval 1", "merge approval 2") +
            "publishes: \"www.example.com\"\nlook: \"https://0a1b2c3d.garden.pages.dev\"\n"
        val service = look("Merge this?")
        shown("This also publishes it on www.example.com.")
        press("Look at it first")
        opened("https://0a1b2c3d.garden.pages.dev")
        absent("Approve merge")
        press("Approve and publish")
        eventually("The main version is now exactly what the tests checked. The website follows in a few minutes.")
        service.destroy()
    }

    // ---- The domain and the website ----

    private fun opened(address: String) = shadowOf(context as Application).nextStartedActivity.let {
        assertEquals(Intent.ACTION_VIEW to address, it.action to it.dataString)
    }

    @Test fun aRecordIsShownAsItIsAndWillBeAndSignedExactly() {
        keys.desk.addWeb("w3", WebRequestTest.record("w3"))
        val service = look("Change this address?")
        // The popup neither says what it is nor offers to approve it.
        assertTrue(buttons(note(ApprovalPopup.CHANGE)!!).isEmpty())
        shown("Claude asks to send photos.example.com to another server.")
        shown("Address, type A, at Porkbun")
        shown("-\u00a0192.0.2.10")
        shown("+\u00a0198.51.100.7")
        shown("Takes effect within 10 minutes. All 51 records are saved first, so this can be put back.")
        absent("Approve…")
        assertEquals(0, approvalKeys.asked)
        press("Approve change")
        eventually("photos.example.com now leads to the new server.")
        shown("New address")
        shown("Works everywhere by")
        assertEquals("Change photos.example.com", approvalKeys.title)
        val (change, decision, until, signature) = keys.desk.decisions.single()
        assertEquals("w3" to "apply", change to decision)
        assertTrue(checked(approvalKeys.pair!!, keys.desk.statements["w3"] + "decision: apply\nuntil: $until\n", signature))
        assertNull(note(ApprovalPopup.CHANGE))
        press("Back to Access")
        lastDecision("You approved photos.example.com at ")
        service.destroy()
    }

    @Test fun aNewTimeIsShownBesideTheAddress() {
        keys.desk.addWeb("w3", WebRequestTest.record("w3").replace("after: \"198.51.100.7\"\nafter-ttl: 600", "after: \"192.0.2.10\"\nafter-ttl: 3600"))
        val service = look("Change this record?")
        shown("Claude asks to change something in example.com.") // it does not lead to another server
        shown("-\u00a0remembered for 600 seconds")
        shown("+\u00a0remembered for 3600 seconds")
        press("Approve change")
        eventually("photos.example.com now has the new record.")
        service.destroy()
    }

    @Test fun aNewRecordShowsAllOfItsText() {
        keys.desk.addWeb("w3", WebRequestTest.record("w3", "add", "TXT", "check.example.com", null, "code=\\u202e1", ttl = 3600))
        val service = look("Add this record?")
        shown("Claude asks to add something to example.com.")
        shown("Text, type TXT, at Porkbun")
        shown("Others can remember it for 60 minutes. The text can come from another service. This phone shows all of it. All 51 records are saved first, so this can be put back.")
        compose.onNodeWithText("\u202e", substring = true).assertDoesNotExist() // it would turn the text round
        press("Approve record")
        eventually("Added")
        absent("Works everywhere by")
        service.destroy()
    }

    @Test fun aRecordThatMailNeedsIsRemovedOnlyAfterAskingTwice() {
        keys.desk.addWeb("w3", WebRequestTest.record("w3", "remove", "MX", "example.com", "mail.example.net", null, careful = "remove,mail,main", priority = "10"))
        val service = look("Remove this record?")
        shown("-\u00a0mail.example.net, priority 10")
        shown("Mail finds you through this record. Without it, mail can stop arriving.")
        absent("This is the main name of your domain.") // one warning says enough
        absent("Approve change")
        press("Approve…")
        assertEquals(0, approvalKeys.asked)
        press("Yes, I am sure")
        eventually("Removed")
        shown("example.com no longer has this record.")
        service.destroy()
    }

    @Test fun anOlderWebsiteCanBeLookedAtAndApproved() {
        keys.desk.addWeb("w3", WebRequestTest.version("w3"))
        val service = look("Go back to this version?")
        shown("Claude asks to change your public website.")
        shown("www.example.com")
        shown("garden, at Cloudflare Pages")
        shown("Newer")
        shown("Older")
        press("Look at the older version")
        opened("https://bbbbbbbb.garden.pages.dev")
        press("Approve going back")
        eventually("Older version live")
        assertEquals("Go back to an older website", approvalKeys.title)
        press("Back to Access")
        lastDecision("You approved www.example.com at ")
        service.destroy()
    }

    @Test fun aWebChangeThatIsNotReadyOrMovedOnCannotBeApproved() {
        keys.desk.addWeb("w3", WebRequestTest.record("w3"))
        keys.desk.now = ApprovalHub.Now(false, false, emptyList(), listOf("Porkbun says that this would not work."))
        val service = look("Not ready yet")
        shown("Porkbun says that this would not work.")
        absent("Approve change")
        press("Decide later")
        keys.desk.now = ApprovalHub.Now(true, true, emptyList(), emptyList())
        press("Look at it")
        eventually("It changed")
        shown("photos.example.com")
        absent("Approve change")
        press("Remove this request")
        eventually("Turned down")
        shown("Nothing was changed: photos.example.com stays as it is.")
        assertEquals("discard", keys.desk.decisions.single()[1])
        service.destroy()
    }

    @Test fun aWebChangeThatDidNotHappenIsNeverCalledDone() {
        val service = setUpApprovals()
        eventually("Connected")
        for ((reason, title, outcome) in listOf(
            Triple("Nothing was changed. It changed after you looked.", "It changed", Approvals.Outcome.REFUSED),
            Triple("Nothing was changed. Porkbun refused it.", "Nothing was changed", Approvals.Outcome.REFUSED),
            Triple("Nobody said whether it was changed. Look there before you ask again.", "Look at it yourself", Approvals.Outcome.UNSURE))) {
            keys.desk.addWeb("w3", WebRequestTest.record("w3"))
            keys.desk.refuse = reason
            waits(1)
            eventually("A change waits")
            press("Look at it")
            eventually("Change this address?")
            press("Approve change")
            eventually(title)
            shown(if (title == "It changed") "Someone changed this after you looked, so nothing was done." else reason)
            if (title == "It changed") shown("Your approval counted only for the records you saw. Claude has to ask again.")
            assertEquals(outcome, context.remote.approvals.last?.outcome)
            press("Back to Access")
        }
        // Said to be done, but it does not show, or it is something else.
        keys.desk.refuse = null
        for ((checked, says) in listOf(null to "Porkbun said yes, but does not show it yet.", false to "But what is there now is not exactly what you approved. Look at it yourself.")) {
            keys.desk.addWeb("w3", WebRequestTest.record("w3"))
            keys.desk.asTested = checked
            waits(1)
            eventually("A change waits")
            press("Look at it")
            eventually("Change this address?")
            press("Approve change")
            eventually(says)
            absent("photos.example.com now leads to the new server.")
            press("Back to Access")
        }
        service.destroy()
    }

    @Test fun aWebChangeWithAnUnknownLineIsNotTrusted() {
        keys.desk.addWeb("w3", WebRequestTest.record("w3") + "also: x\n")
        val service = look("Don’t trust this")
        absent("Approve change")
        service.destroy()
    }

    // ---- Commands ----

    /** Lets the time pass after which the phone asks again how a command goes. */
    private fun later(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done() && System.nanoTime() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS) }
        assertTrue(done())
    }
    private fun there(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun running(change: String): Notification? =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(change, ApprovalPopup.RUN)

    @Test fun aCommandIsShownSignedFollowedAndReported() {
        keys.desk.addCommand("r3")
        val service = setUpApprovals()
        eventually("Connected")
        waits(1)
        eventually("A change waits")
        press("Look at it")
        eventually("Run this?")
        shown("Claude asks to run one command on your Home Server.")
        shown("Send commits to GitHub")
        shown("git push origin feat/clearer-notes")
        shown("GoreeCloud / commander")
        shown("use the internet and your GitHub sign-in")
        shown("Commander can’t undo this")
        shown("Claude’s reason, not checked")
        shown("The tests passed.")
        press("Approve")
        eventually("Running")
        assertEquals("Run this command", approvalKeys.title)
        val (change, decision, until, signature) = keys.desk.decisions.single()
        assertEquals("r3" to "apply", change to decision)
        assertTrue(checked(approvalKeys.pair!!, keys.desk.statements["r3"] + "decision: apply\nuntil: $until\n", signature))
        assertEquals(Approvals.Outcome.APPROVED, context.remote.approvals.last?.outcome)
        keys.desk.outcome = CommandOutcome("finished", 0, 4, null, "To github.com\n * [new branch] \u202ex\n", false)
        later { there("It worked") }
        shown("Send commits to GitHub, finished in 4 seconds.")
        shown("To github.com\n * [new branch] ‹U+202E›x")
        shown("Claude gets this text too.")
        assertNull(running("r3"))
        press("Back to Access")
        lastDecision("You approved Send commits to GitHub at ")
        service.destroy()
    }

    @Test fun aCommandThatNeedsCareAsksTwiceAndCanBeTurnedDown() {
        keys.desk.addCommand("r3", CommandRequestTest.statement("r3", listOf("/usr/bin/bash", "-c", "one\ntwo"), care = true))
        val service = setUpApprovals()
        eventually("Connected")
        waits(1)
        val note = popup("Claude wants to run a command")
        assertEquals(listOf("Deny", "Look first"), buttons(note))
        assertTrue("It needs a closer look first." in words(note))
        assertFalse(words(note).any { "bash" in it })
        press("Look at it")
        eventually("Run this?")
        shown("bash -c 'one↵\ntwo'")
        shown("Read every word before you decide. This can do more than usual.")
        absent("Approve")
        press("Approve…")
        assertEquals(0, approvalKeys.asked)
        shown("Yes, I am sure")
        press("Don’t allow")
        eventually("Turned down")
        shown("Send commits to GitHub was not run.")
        assertEquals("discard", keys.desk.decisions.single()[1])
        service.destroy()
    }

    @Test fun aCommandIsApprovedStoppedAndReportedFromThePopup() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.addCommand("r3")
        waits(1)
        val note = popup("Claude wants to run a command")
        assertEquals("Send commits to GitHub, on your Home Server", note.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(listOf("Deny", "Approve"), buttons(note))
        assertTrue(words(note).toString(), words(note).containsAll(listOf("git push origin feat/clearer-notes",
            "In GoreeCloud / commander. It can use the internet and your GitHub sign-in. Commander can’t undo this.")))
        assertFalse("GitHub" in note.publicVersion!!.extras.toString())
        approvalKeys.open = true
        val sheet = sheet(note, "Approve")
        shown("Run this?")
        shown("git push origin feat/clearer-notes")
        assertEquals("Run this command" to "Send commits to GitHub", approvalKeys.title to approvalKeys.detail)
        assertTrue(keys.desk.decisions.isEmpty())
        approvalKeys.answer()
        assertTrue(sheet.get().isFinishing)
        later { title(running("r3")) == "Running" }
        assertNull(note(ApprovalPopup.CHANGE))
        // The first no takes the screen lock once, as for every other request.
        approvalKeys.open = false
        val asked = approvalKeys.asked
        sheet(running("r3")!!, "Stop it")
        later { title(running("r3")) == "Stopping" }
        assertEquals(asked + 1, approvalKeys.asked)
        assertTrue(buttons(running("r3")!!).isEmpty())
        val stop = keys.desk.decisions.last()
        assertEquals(listOf("r3", "discard"), stop.take(2))
        assertTrue(checked(approvalKeys.deny!!, keys.desk.statements["r3"] + "decision: discard\nuntil: ${stop[2]}\n", stop[3]))
        keys.desk.outcome = CommandOutcome("stopped", null, 7, null, "ready\n", false)
        later { title(note(ApprovalPopup.RESULT)) == "Stopped" }
        assertEquals("Send commits to GitHub was ended after 7 seconds. What it did until then stays.", note(ApprovalPopup.RESULT)!!.extras.getString(Notification.EXTRA_TEXT))
        assertNull(running("r3"))
        // A tap on that popup opens the result, once.
        scenario!!.onActivity { it.startActivity(Intent(it, MainActivity::class.java).setAction(MainActivity.OPEN_CHANGE)) }
        assertEquals("ready\n", context.remote.approvals.runs.unseen!!.outcome.ending)
        service.destroy()
        assertNull(context.remote.approvals.runs.unseen)
    }

    @Test fun aCommandThatFailedOrGotLostIsNeverCalledDone() {
        val service = setUpApprovals()
        eventually("Connected")
        for ((n, outcome, title, detail) in listOf(
            listOf(1, CommandOutcome("finished", 1, 3, null, "no\n", true), "It didn’t work", "Send commits to GitHub stopped with error 1."),
            listOf(2, CommandOutcome("failed", null, null, "It could not be started.", "", false), "It didn’t work", "Send commits to GitHub. It could not be started."),
            listOf(3, CommandOutcome("time_limit", null, 1, null, "", false), "It took too long", "Send commits to GitHub was ended after 1 second. What it did until then stays."),
            listOf(4, null, "Not sure how it went", "The computer that runs Send commits to GitHub does not answer any more. Look there before you ask for it again."))) {
            keys.desk.outcome = CommandOutcome("running", null, null, null, "", false)
            keys.desk.addCommand("r$n")
            waits(1)
            eventually("A change waits")
            press("Look at it")
            eventually("Run this?")
            press("Approve")
            eventually("Running")
            keys.desk.outcome = outcome as CommandOutcome?
            later { there(title as String) }
            shown(detail as String)
            shown("Nothing is tried again without you.")
            press("Back to Access")
        }
        service.destroy()
    }

    @Test fun aRunningCommandCanBeStoppedOnItsPage() {
        keys.desk.addCommand("r3")
        val service = setUpApprovals()
        eventually("Connected")
        waits(1)
        eventually("A change waits")
        press("Look at it")
        eventually("Run this?")
        press("Approve")
        eventually("Running")
        press("Stop it")
        eventually("Stopping")
        assertEquals("discard", keys.desk.decisions.last()[1])
        // Leaving and coming back finds it again.
        keys.desk.running += "r3"
        absent("Stop it")
        service.destroy()
    }

    // ---- The popup ----

    private fun note(id: Int): Notification? = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(id)
    private fun title(note: Notification?) = note?.extras?.getString(Notification.EXTRA_TITLE)

    /** Waits for the popup, and returns it. */
    private fun popup(title: String, id: Int = ApprovalPopup.CHANGE): Notification {
        val end = System.nanoTime() + 5_000_000_000
        while (title(note(id)) != title && System.nanoTime() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper() }
        assertEquals(title, title(note(id)))
        return note(id)!!
    }

    private fun buttons(note: Notification) = note.actions.orEmpty().map { it.title.toString() }

    /** Every word in the opened popup, drawn the way Android would. */
    private fun words(note: Notification): List<String> {
        val found = mutableListOf<String>()
        fun walk(view: android.view.View) {
            if (view is android.widget.TextView) found += view.text.toString()
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(note.bigContentView.apply(context, android.widget.FrameLayout(context)))
        return found
    }

    private fun intent(note: Notification, button: String) = shadowOf(note.actions.single { it.title == button }.actionIntent)

    /** Taps a button that opens the sheet over the app in use. */
    private fun sheet(note: Notification, button: String): org.robolectric.android.controller.ActivityController<DecideActivity> {
        val pending = intent(note, button)
        assertTrue(pending.isActivityIntent)
        assertEquals(DecideActivity::class.java.name, pending.savedIntent.component?.className)
        return Robolectric.buildActivity(DecideActivity::class.java, pending.savedIntent).setup().also {
            ShadowLooper.idleMainLooper()
            // Android gives the window in front the focus, and the prompt waits for that.
            if (!it.get().isFinishing) it.windowFocusChanged(true)
            ShadowLooper.idleMainLooper()
        }
    }

    private fun waits(count: Int) { keys.questions += HubConnection.Changes("a1", count) }

    private fun checked(by: java.security.KeyPair, text: String, signature: String) =
        Signature.getInstance("SHA256withECDSA").run { initVerify(by.public); update(text.toByteArray()); verify(unhex(signature)!!) }

    @Test fun thePopupShowsTheExactLinesAndApprovingTakesTheFingerprint() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\ntwo\n", "one\n2\n")
        waits(1)
        val note = popup("Claude wants to edit a file")
        assertEquals("plan.txt on Home Server", note.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(listOf("Deny", "Approve"), buttons(note))
        assertTrue(words(note).toString(), words(note).containsAll(listOf("- two", "+ 2", "This phone checked that these are the exact lines.")))
        assertEquals(Notification.VISIBILITY_PRIVATE, note.visibility)
        assertEquals("Something waits for you", title(note.publicVersion))
        assertNotEquals(0, note.flags and Notification.FLAG_LOCAL_ONLY)
        approvalKeys.open = true
        val sheet = sheet(note, "Approve")
        shown("Allow this edit?")
        shown("+ 2")
        assertEquals("Approve this edit" to "plan.txt", approvalKeys.title to approvalKeys.detail)
        assertTrue(keys.desk.decisions.isEmpty())
        approvalKeys.answer()
        assertTrue(sheet.get().isFinishing)
        assertEquals("plan.txt is changed. An undo copy is kept on Home Server.", popup("Done", ApprovalPopup.RESULT).extras.getString(Notification.EXTRA_TEXT))
        val (change, decision, until, signature) = keys.desk.decisions.single()
        assertEquals("e7" to "apply", change to decision)
        assertEquals(4, keys.desk.decisions.single().size)
        assertTrue(checked(approvalKeys.pair!!, keys.desk.statements["e7"] + "decision: apply\nuntil: $until\n", signature))
        assertNull(note(ApprovalPopup.CHANGE))
        service.destroy()
    }

    @Test fun denyTakesTheFingerprintOnceAndThenOneTap() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\n", "two\n")
        keys.desk.add("e8", "one\n", "2\n")
        keys.desk.add("e9", null, "new\n")
        waits(3)
        val first = popup("Claude wants to edit a file")
        assertEquals("1 of 3", first.extras.getString(Notification.EXTRA_SUB_TEXT))
        val before = approvalKeys.asked
        sheet(first, "Deny")
        popup("Nothing changed", ApprovalPopup.RESULT)
        assertEquals(before + 1, approvalKeys.asked)
        val key = hex(approvalKeys.denyKey()!!)
        // The fingerprint signed the key and nothing about the change.
        assertEquals("GoreeCloud Commander deny key 1\nkey: $key\n", approvalKeys.signed.last())
        val second = popup("Claude wants to edit a file")
        assertEquals("1 of 2", second.extras.getString(Notification.EXTRA_SUB_TEXT))
        assertTrue(intent(second, "Deny").isServiceIntent)
        assertTrue(intent(second, "Approve").isActivityIntent)
        service.withIntent(intent(second, "Deny").savedIntent).startCommand(0, 2)
        popup("Claude wants to add a file")
        assertEquals(Approvals.Outcome.TURNED_DOWN, context.remote.approvals.last?.outcome)
        assertEquals(before + 1, approvalKeys.asked)
        assertEquals(listOf("e7", "e8"), keys.desk.decisions.map { it[0] })
        for (sent in keys.desk.decisions) {
            assertEquals(listOf("discard", key), listOf(sent[1], sent[4]))
            assertTrue(checked(approvalKeys.deny!!, keys.desk.statements[sent[0]] + "decision: discard\nuntil: ${sent[2]}\n", sent[3]))
            assertTrue(checked(approvalKeys.pair!!, DenyKey.vouch(key), sent[5]))
        }
        press("Approve changes")
        press("Deny with one tap")
        assertNull(approvalKeys.deny)
        assertNull(RemoteChoices(context).denyVouched)
        service.destroy()
    }

    @Test fun withoutTheFingerprintThePopupDecidesNothing() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\n", "two\n")
        waits(1)
        val note = popup("Claude wants to edit a file")
        approvalKeys.result = ApprovalKeys.Result.Cancelled
        for (button in listOf("Approve", "Deny")) assertTrue(sheet(note, button).get().isFinishing)
        ShadowLooper.idleMainLooper()
        assertTrue(keys.desk.decisions.isEmpty())
        assertNull(approvalKeys.deny)
        assertNull(RemoteChoices(context).denyVouched)
        assertEquals("Claude wants to edit a file", title(note(ApprovalPopup.CHANGE)))
        // An older Commander does not know the second key, so its Deny always takes the fingerprint.
        approvalKeys.result = null
        keys.desk.denyKeys = false
        waits(1)
        val end = System.nanoTime() + 1_000_000_000
        while (System.nanoTime() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper() }
        sheet(popup("Claude wants to edit a file"), "Deny")
        popup("Nothing changed", ApprovalPopup.RESULT)
        assertEquals(4, keys.desk.decisions.single().size)
        assertNull(approvalKeys.deny)
        service.destroy()
    }

    @Test fun aLockedPhoneShowsOnlyThatSomethingWaits() {
        val service = setUpApprovals()
        eventually("Connected")
        val guard = shadowOf(context.getSystemService(android.app.KeyguardManager::class.java))
        guard.setKeyguardLocked(true)
        keys.desk.add("e7", "one\n", "two\n")
        waits(1)
        val locked = popup("Something waits for you")
        assertTrue(buttons(locked).isEmpty())
        assertEquals("Unlock your phone to see what it is.", locked.extras.getString(Notification.EXTRA_TEXT))
        assertFalse("plan" in locked.extras.toString() + locked.publicVersion?.extras)
        guard.setKeyguardLocked(false)
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        val open = popup("Claude wants to edit a file")
        guard.setKeyguardLocked(true)
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        popup("Something waits for you")
        // A tap on the earlier popup counts for nothing while the phone is locked.
        assertTrue(sheet(open, "Approve").get().isFinishing)
        assertTrue(keys.desk.decisions.isEmpty())
        service.destroy()
        assertNull(note(ApprovalPopup.CHANGE))
    }

    @Test fun anOldPopupCannotAnswerTheNextChange() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\n", "two\n")
        waits(1)
        val old = popup("Claude wants to edit a file")
        sheet(old, "Deny")
        popup("Nothing changed", ApprovalPopup.RESULT)
        keys.desk.add("e8", null, "new\n")
        waits(1)
        val next = popup("Claude wants to add a file")
        val asked = approvalKeys.asked
        assertTrue(sheet(old, "Approve").get().isFinishing)
        assertNotEquals(intent(old, "Approve").savedIntent.getStringExtra(ApprovalPopup.TOKEN), intent(next, "Approve").savedIntent.getStringExtra(ApprovalPopup.TOKEN))
        val late = Intent(context, RemoteAccessService::class.java).setAction(ApprovalPopup.DENY)
        service.withIntent(late.putExtra(ApprovalPopup.TOKEN, intent(old, "Approve").savedIntent.getStringExtra(ApprovalPopup.TOKEN))).startCommand(0, 2)
        service.withIntent(Intent(late).putExtra(ApprovalPopup.TOKEN, null as String?)).startCommand(0, 3)
        ShadowLooper.idleMainLooper()
        assertEquals(asked, approvalKeys.asked)
        assertEquals(listOf("e7"), keys.desk.decisions.map { it[0] })
        service.destroy()
    }

    @Test fun whatNeedsCareIsNeverApprovedFromThePopup() {
        val service = setUpApprovals()
        eventually("Connected")
        val long = (1..30).joinToString("") { "line $it\n" }
        fun check(title: String, line: String) {
            waits(1)
            val note = popup(title)
            assertEquals(listOf("Deny", "Look first"), buttons(note))
            assertTrue(words(note).toString(), line in words(note))
            assertEquals(MainActivity.OPEN_CHANGE, intent(note, "Look first").savedIntent.action)
            keys.desk.waiting.clear()
            waits(0)
            val end = System.nanoTime() + 5_000_000_000
            while (note(ApprovalPopup.CHANGE) != null && System.nanoTime() < end) { Thread.sleep(20); ShadowLooper.idleMainLooper() }
            assertNull(note(ApprovalPopup.CHANGE))
        }
        keys.desk.add("e1", "one\n", null)
        check("Claude wants to remove a file", "Look at it before you allow a removal.")
        keys.desk.add("e2", null, "run\n") { it.replace("program: no", "program: yes") }
        check("Claude wants to add a file", "It can be run as a program, so look at it first.")
        keys.desk.add("e3", "one\n", "a\u0000b\n")
        check("Claude wants to edit a file", "It is not text, so look at it first.")
        keys.desk.add("e4", null, long)
        check("Claude wants to add a file", "It is too long to show here, so look at it first.")
        // Five short lines fit, but not in large text, where Android would cut off the buttons.
        keys.desk.add("e6", null, (1..5).joinToString("") { "line $it\n" })
        waits(1)
        assertEquals(listOf("Deny", "Approve"), buttons(popup("Claude wants to add a file")))
        RuntimeEnvironment.setFontScale(2f)
        context.sendBroadcast(Intent(Intent.ACTION_CONFIGURATION_CHANGED))
        ShadowLooper.idleMainLooper()
        val large = note(ApprovalPopup.CHANGE)!!
        assertEquals(listOf("Deny", "Look first"), buttons(large))
        assertTrue(words(large).toString(), "It is too long to show here, so look at it first." in words(large))
        RuntimeEnvironment.setFontScale(1f)
        keys.desk.waiting.clear()
        // Contents that do not match the signed text are never shown, and get no buttons.
        keys.desk.add("e5", "one\n", "two\n")
        keys.desk.parts["e5 after"] = "evil\n".toByteArray()
        waits(1)
        assertTrue(buttons(popup("Something waits for you")).isEmpty())
        service.destroy()
    }

    @Test fun aLostAnswerFromThePopupIsCalledUnsureAndDenyStillWorksWithoutTheSecondKey() {
        val service = setUpApprovals()
        eventually("Connected")
        keys.desk.add("e7", "one\n", "two\n")
        waits(1)
        val note = popup("Claude wants to edit a file")
        keys.desk.failure = IOException("lost")
        sheet(note, "Approve")
        popup("Not sure it arrived", ApprovalPopup.RESULT)
        assertEquals(Approvals.Outcome.UNSURE, context.remote.approvals.last?.outcome)
        popup("Something waits for you")
        keys.desk.failure = null
        approvalKeys.denyBroken = true
        waits(1)
        sheet(popup("Claude wants to edit a file"), "Deny")
        popup("Nothing changed", ApprovalPopup.RESULT)
        assertEquals(4, keys.desk.decisions.single().size)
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
