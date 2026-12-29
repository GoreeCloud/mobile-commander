package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.Difference.Kind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MergeRequestTest {
    private val good = statement("m3", tests(), files())

    @Test fun everyFactIsReadFromTheSignedText() {
        val r = MergeRequest.parse(good, "m3")!!
        assertEquals(listOf("m3", "Claude", "GoreeCloud/mobile-commander", "mobile-commander", 12, "mobile-commander #12", "Say \"no\" clearly", "main"),
            listOf(r.change, r.client, r.repository, r.project, r.pull, r.name, r.title, r.branch))
        assertEquals(listOf(true, false, false, sha256(tests()), sha256(files())), listOf(r.public, r.guard, r.unseen, r.tests, r.files))
        assertEquals(good + "decision: discard\nuntil: 2026-12-25T09:14:00Z\n", r.signed(ChangeRequest.Decision.DISCARD, "2026-12-25T09:14:00Z"))
        assertNotNull(MergeRequest.parse(good.replace("method: merge", "method: squash"), "m3"))
    }

    @Test fun anythingUnexpectedIsRefused() {
        assertNull(MergeRequest.parse(good, "m4"))
        assertNull(MergeRequest.parse(good.replace("change: m3", "change: e3"), "e3"))
        assertNull(MergeRequest.parse(good.dropLast(1), "m3"))
        assertNull(MergeRequest.parse(good + "also: x\n", "m3"))
        for ((from, to) in listOf(
            "merge approval 1" to "merge approval 2", "change: m3\n" to "", "nonce: " to "nonce: x\nnonce: ", "nonce: 0011" to "nonce: 00\nx: ", "asked: 2026" to "asked: x2026",
            "client: \"Claude\"" to "client: Claude", "grant: \"mobile\"" to "grant: mobile", "pull: 12" to "pull: 012", "pull: 12" to "pull: 0", "pull: 12" to "pull: -12",
            "mobile-commander\"" to "mobile-commander/x\"", "GoreeCloud/" to "", "GoreeCloud/" to "Goree Cloud/", "title: \"" to "title: x\"",
            "head: a" to "head: A", "head: a" to "head: ", "main: b" to "main: bb", "branch: \"main\"" to "branch: \"\"", "method: merge" to "method: rebase",
            "public: yes" to "public: maybe", "guard: no" to "guard: ", "unseen: no" to "unseen: No", "tests: " to "tests: 0", "files: " to "files: 0")) {
            assertTrue(from, from in good)
            assertNull("$from -> $to", MergeRequest.parse(good.replace(from, to), "m3"))
        }
    }

    @Test fun aTitleCannotPretendToBeAnotherLine() {
        val r = MergeRequest.parse(good.replace("Say ", "a\\nguard: no\\u202e "), "m3")!!
        assertEquals("a‹U+000A›guard: no‹U+202E› \"no\" clearly", visible(r.title))
    }

    @Test fun aFileRequestAndAMergeCannotStandInForEachOther() {
        assertNull(MergeRequest.parse(ChangeRequestTest.statement("e7", null, "a".toByteArray()), "e7"))
        assertNull(ChangeRequest.parse(good, "m3"))
        assertEquals(listOf(true, false, false, false, false), listOf("m1", "e1", "m0", "m01", "m").map(MergeRequest::isMerge))
    }

    @Test fun onlyAPassedTestOrOneThatIsNotNeededIsGood() {
        val list = MergeTest.list(tests("a" to "passed", "b" to "skipped", "c" to "missing", "d" to "running", "e" to "failed"))!!
        assertEquals(listOf(true, false, false, false, false), list.map { it.good }) // all of these are needed
        assertTrue(MergeTest("x", false, MergeTest.State.SKIPPED, null).good)
        assertFalse(MergeTest("x", false, MergeTest.State.FAILED, null).good)
        assertEquals(480, MergeTest.list(tests())!![0].seconds)
        assertNull(MergeTest.list(tests("a" to "PASSED")))
        assertNull(MergeTest.list(tests("a" to "fine")))
        assertNull(MergeTest.list("{}".toByteArray()))
        assertNull(MergeTest.list("no".toByteArray()))
    }

    @Test fun filesAreReadAndGrouped() {
        val list = MergeFile.list(files(
            file("app/src/Approvals.kt", "@@ -1,2 +1,2 @@\n a\n-b\n+c"), file("hub/hub_test.go", null, added = 3), file("app/ThingTest.kt", null, removed = 1),
            file("docs/A.md", null, kind = "renamed", was = "docs/B.md"), file(".github/workflows/x.yml", "@@ -0,0 +1 @@\n+on", guard = true), file("latest/greatest.kt", null)))!!
        assertEquals(listOf("CODE", "TESTS", "TESTS", "NOTES", "GUARD", "CODE"), list.map { it.group.name })
        assertEquals(listOf(false, true, true, false, false, true), list.map { it.unseen })
        assertEquals("Approvals.kt" to "app/src", list[0].name to list[0].place)
        assertEquals("docs/B.md", list[3].was)
        assertNull(MergeFile.list("{\"files\":[{\"path\":\"a\"}]}".toByteArray()))
    }

    @Test fun aWebsiteThatAMergePublishesIsPartOfTheSignedText() {
        val plain = statement("m3", tests(), files())
        assertNull(MergeRequest.parse(plain, "m3")!!.site)
        val good = plain.replace("approval 1", "approval 2") + "publishes: \"www.example.com\"\nlook: \"https://0a1b2c3d.garden.pages.dev\"\n"
        val site = MergeRequest.parse(good, "m3")!!.site!!
        assertEquals("www.example.com" to "https://0a1b2c3d.garden.pages.dev", site.address to site.look)
        for ((from, to) in listOf("approval 2" to "approval 1", "approval 2" to "approval 3", "publishes: \"www.example.com\"\n" to "", "\"www.example.com\"" to "\"\"", "https://" to "http://",
            ".pages.dev" to ".example.org", "publishes" to "publish")) assertNull("$from -> $to", MergeRequest.parse(good.replace(from, to), "m3"))
        assertNull(MergeRequest.parse(plain.replace("approval 1", "approval 2"), "m3"))
    }

    private fun show(patch: String, added: Int, removed: Int) = MergeFile.patch(patch, added, removed)?.run {
        lines.joinToString("|") { mapOf(Kind.SAME to " ", Kind.ADDED to "+", Kind.REMOVED to "-", Kind.SKIPPED to "~")[it.kind] + it.text + if (it.open) "$" else "" }
    }

    @Test fun changedLinesAreShownWithWhatLiesBetween() {
        assertEquals("~9| a|-b|+c|~7| d|+e", show("@@ -10,2 +10,2 @@ fun x() {\n a\n-b\n+c\n@@ -19 +19,2 @@\n d\n+e", 2, 1))
        assertEquals("+a|+b$", show("@@ -0,0 +1,2 @@\n+a\n+b\n\\ No newline at end of file", 2, 0))
        assertEquals("-a$|+a", show("@@ -1 +1 @@\n-a\n\\ No newline at end of file\n+a", 1, 1))
        assertEquals("-a|-b", show("@@ -1,2 +0,0 @@\n-a\n-b", 0, 2))
        assertEquals("~4|-x| y", show("@@ -5,2 +5 @@\n-x\n y", 0, 1))
        assertEquals("~4|-x", show("@@ -5 +4,0 @@\n-x", 0, 1))
        // A line that looks like a heading or a sign is only text.
        assertEquals("+@@ -1 +1 @@|-- a|++ b", show("@@ -1 +1,2 @@\n+@@ -1 +1 @@\n-- a\n++ b", 2, 1))
    }

    @Test fun missingOrExtraLinesAreNeverShownAsTheWholeFile() {
        val patch = "@@ -1,2 +1,2 @@\n a\n-b\n+c"
        assertNotNull(show(patch, 1, 1))
        assertNull("the file's own totals say more", show(patch, 2, 1))
        assertNull(show(patch, 1, 2))
        assertNull("a line is missing", show("@@ -1,3 +1,3 @@\n a\n-b\n+c", 1, 1))
        assertNull("a line too many", show("$patch\n d", 1, 1))
        assertNull(show("a\n$patch", 1, 1))
        assertNull(show("", 0, 0))
        assertNull(show("$patch\n", 1, 1))
        assertNull("out of order", show("@@ -9 +9 @@\n-a\n+b\n@@ -1 +1 @@\n-a\n+b", 2, 2))
        assertNull(show("@@ -1 +1 @@\n\\ No newline at end of file\n-a\n+b", 1, 1))
        assertNull(show("@@ -1 +1 @@\n-a\u0000\n+b", 1, 1))
        val many = Difference.MOST_LINES + 1
        assertNull("too long", show("@@ -0,0 +1,$many @@\n" + List(many) { "+a" }.joinToString("\n"), many, 0))
    }

    companion object {
        fun tests(vararg states: Pair<String, String> = arrayOf("android" to "passed", "core-policy" to "passed")): ByteArray =
            JSONObject().put("tests", JSONArray(states.mapIndexed { n, (name, state) ->
                JSONObject().put("name", name).put("required", true).put("state", state).put("seconds", if (n == 0) 480 else JSONObject.NULL) })).toString().toByteArray()

        fun file(path: String, lines: String?, kind: String = "modified", was: String? = null, guard: Boolean = false,
                 added: Int = lines?.lines()?.count { it.startsWith("+") } ?: 0, removed: Int = lines?.lines()?.count { it.startsWith("-") } ?: 0): JSONObject =
            JSONObject().put("path", path).put("was", was ?: JSONObject.NULL).put("kind", kind).put("added", added).put("removed", removed)
                .put("guard", guard).put("lines", lines ?: JSONObject.NULL)

        fun files(vararg files: JSONObject = arrayOf(file("hub/hub.go", "@@ -1,2 +1,2 @@\n one\n-two\n+2"))): ByteArray =
            JSONObject().put("files", JSONArray(files.toList())).toString().toByteArray()

        fun statement(change: String, tests: ByteArray, files: ByteArray, guard: Boolean = false, unseen: Boolean = false) =
            "GoreeCloud merge approval 1\nchange: $change\nnonce: 00112233445566778899aabbccddeeff\nasked: 2026-12-25T09:12:00Z\nclient: \"Claude\"\n" +
                "grant: \"mobile\"\nrepository: \"GoreeCloud/mobile-commander\"\npull: 12\ntitle: \"Say \\\"no\\\" clearly\"\nhead: ${"a".repeat(40)}\n" +
                "branch: \"main\"\nmain: ${"b".repeat(40)}\nmethod: merge\npublic: yes\ntests: ${sha256(tests)}\nfiles: ${sha256(files)}\n" +
                "guard: ${if (guard) "yes" else "no"}\nunseen: ${if (unseen) "yes" else "no"}\n"
    }
}
