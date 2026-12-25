package com.goreecloud.mobilecommander

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CommandRequestTest {
    private val good = statement("r3")

    @Test fun everyFactIsReadFromTheSignedText() {
        val r = CommandRequest.parse(good, "r3")!!
        assertEquals(listOf("r3", "Claude", "Home Server", "Send commits to GitHub", "GoreeCloud / commander", "use the internet and your GitHub sign-in",
            "Commander can’t undo this", null, 600, "The tests passed.", false),
            listOf(r.change, r.client, r.device, r.title, r.place, r.can, r.undo, r.affects, r.seconds, r.reason, r.care))
        assertEquals("git push origin feat/clearer-notes", r.line)
        assertEquals(good + "decision: apply\nuntil: 2026-12-25T09:14:00Z\n", r.signed(ChangeRequest.Decision.APPLY, "2026-12-25T09:14:00Z"))
        assertEquals("Notify", CommandRequest.parse(good.replace("affects: -", "affects: \"Notify\""), "r3")!!.affects)
        assertTrue(CommandRequest.parse(good.replace("care: no", "care: yes"), "r3")!!.care)
    }

    @Test fun anythingUnexpectedIsRefused() {
        assertNull(CommandRequest.parse(good, "r4"))
        assertNull(CommandRequest.parse(good.replace("change: r3", "change: e3"), "e3"))
        assertNull(CommandRequest.parse(good.dropLast(1), "r3"))
        assertNull(CommandRequest.parse(good + "also: x\n", "r3"))
        for ((from, to) in listOf(
            "command approval 1" to "command approval 2", "command approval 1" to "merge approval 1", "change: r3\n" to "", "nonce: " to "nonce: x\nnonce: ", "nonce: 0011" to "nonce: 00\nx: ",
            "asked: 2026" to "asked: x2026", "client: \"Claude\"" to "client: Claude", "grant: \"commander\"" to "grant: \"\"", "device: \"" to "device: x\"",
            "title: \"Send commits to GitHub\"" to "title: \" \"", "command: [" to "command: ", "command: [\"/usr" to "command: [\"usr", "[\"/usr/bin/git\"," to "[/usr/bin/git,",
            "\"push\",\"origin\"" to "\"push\", \"origin\"", "\"push\",\"origin\"" to "\"push\",[\"origin\"]", "\"push\",\"origin\"" to "\"push\",7", "\"push\",\"origin\"" to "\"push\",origin",
            "clearer-notes\"]" to "clearer-notes\"] ", "clearer-notes\"]" to "clearer-notes\"]]", "clearer-notes\"]" to "clearer-notes\",\"\\u202e\"]", "folder: \"/" to "folder: \"", "place: \"" to "place: ",
            "can: \"" to "can: x\"", "undo: \"" to "undo: x\"", "affects: -" to "affects: ", "affects: -" to "affects: no", "seconds: 600" to "seconds: 0600",
            "seconds: 600" to "seconds: 0", "seconds: 600" to "seconds: -1", "reason: \"" to "reason: ", "care: no" to "care: No", "care: no" to "care: ")) {
            assertTrue(from, from in good)
            assertNull("$from -> $to", CommandRequest.parse(good.replace(from, to), "r3"))
        }
    }

    @Test fun theLineShowsWhereEachWordBeginsAndEnds() {
        fun line(vararg words: String) = CommandRequest.parse(statement("r3", words.toList()), "r3")!!.line
        assertEquals("/home/me/bin/git -c 'a b' '' --x=1", line("/home/me/bin/git", "-c", "a b", "", "--x=1"))
        assertEquals("printf 'it'\\''s' '\$HOME' '*' '\"q\"' 'a\\b' 'é'", line("/usr/bin/printf", "it's", "\$HOME", "*", "\"q\"", "a\\b", "é"))
        assertEquals("bash -c 'one↵\n⇥   two'", line("/usr/bin/bash", "-c", "one\n\ttwo"))
        assertEquals("'x y/z' a", line("/usr/bin/x y/z", "a")) // a program with a blank in its name is one word
    }

    @Test fun noKindOfRequestCanStandInForAnother() {
        assertNull(ChangeRequest.parse(good, "r3"))
        assertNull(MergeRequest.parse(good, "r3"))
        assertNull(CommandRequest.parse(ChangeRequestTest.statement("e7", null, "a".toByteArray()), "e7"))
        assertNull(CommandRequest.parse(MergeRequestTest.statement("m3", MergeRequestTest.tests(), MergeRequestTest.files()), "m3"))
        assertEquals(listOf(true, false, false, false, false), listOf("r1", "e1", "m1", "r0", "r01").map(CommandRequest::isCommand))
    }

    @Test fun thePopupApprovesOnlyWhatFitsAndNeedsNoCare() {
        fun fits(text: String, about: String = "In A. It can do this. Commander can’t undo this.", scale: Float = 1f, width: Int = 411) =
            ApprovalPopup.fits(CommandRequest.parse(text, "r3")!!, about, scale, width)
        assertTrue(fits(good))
        assertFalse(fits(good.replace("care: no", "care: yes")))
        assertFalse(fits(good, scale = 2f))
        assertFalse(fits(good, about = "x".repeat(400)))
        assertFalse(fits(statement("r3", listOf("/usr/bin/echo") + List(40) { "word$it" })))
        assertFalse(fits(good, width = 130))
    }

    companion object {
        /** Written the way gc-run writes it. */
        fun statement(change: String, command: List<String> = listOf("/usr/bin/git", "push", "origin", "feat/clearer-notes"), care: Boolean = false) =
            "GoreeCloud command approval 1\nchange: $change\nnonce: 00112233445566778899aabbccddeeff\nasked: 2026-12-25T09:12:00Z\nclient: \"Claude\"\n" +
                "grant: \"commander\"\ndevice: \"Home Server\"\ntitle: \"Send commits to GitHub\"\ncommand: ${command.joinToString(",", "[", "]") { word ->
                    "\"" + word.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t") + "\"" }}\n" +
                "folder: \"/home/me/commander\"\nplace: \"GoreeCloud / commander\"\ncan: \"use the internet and your GitHub sign-in\"\n" +
                "undo: \"Commander can’t undo this\"\naffects: -\nseconds: 600\nreason: \"The tests passed.\"\ncare: ${if (care) "yes" else "no"}\n"
    }
}
