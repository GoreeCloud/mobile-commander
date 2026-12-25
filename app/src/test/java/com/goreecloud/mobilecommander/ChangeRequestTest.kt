package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.ChangeRequest.Action
import com.goreecloud.mobilecommander.Difference.Kind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChangeRequestTest {
    private val edit = statement("e7", "a\n".toByteArray(), "b\n".toByteArray())

    @Test fun everyFactIsReadFromTheSignedText() {
        val r = ChangeRequest.parse(edit, "e7")!!
        assertEquals(listOf("e7", "Claude", "shared", "notes/plan.txt", "plan.txt", "notes"), listOf(r.change, r.client, r.grant, r.path, r.name, r.place))
        assertEquals(Action.EDIT, r.action)
        assertEquals(Instant.parse("2026-12-24T18:00:00Z"), r.asked)
        assertFalse(r.askTwice)
        assertEquals(edit + "decision: apply\nuntil: 2026-12-24T18:02:00Z\n", r.signed(ChangeRequest.Decision.APPLY, "2026-12-24T18:02:00Z"))
    }

    @Test fun anythingUnexpectedIsRefused() {
        assertNull(ChangeRequest.parse(edit, "e8"))
        for ((from, to) in listOf(
            "approval 1" to "approval 2", "action: edit" to "action: run", "action: edit" to "action: create", "item: file" to "item: disk",
            "item: file" to "item: folder", "program: no" to "program: maybe", "nonce: " to "nonce: x\nnonce: ", "to: -" to "to: \"b\"", "asked: 2026" to "asked: x2026",
            "client: \"Claude\"" to "client: Claude", "client: \"Claude\"" to "client: \"Claude\" \"b\"", "path: \"notes/plan.txt\"" to "path: \"\"",
            "before: " to "before: 0", "change: e7\n" to "", "program: no\n" to "program: no", "program: no\n" to "program: no\nalso: x\n")) {
            assertTrue(from, from in edit)
            assertNull("$from -> $to", ChangeRequest.parse(edit.replace(from, to), "e7"))
        }
    }

    @Test fun namesCannotPretendToBeOtherLines() {
        val r = ChangeRequest.parse(edit.replace("notes/plan.txt", "a\\naction: remove\\u202e.txt"), "e7")!!
        assertEquals(Action.EDIT, r.action)
        assertEquals("a‹U+000A›action: remove‹U+202E›.txt", visible(r.path))
    }

    @Test fun removingAndProgramsAskTwice() {
        assertTrue(ChangeRequest.parse(statement("e1", "a".toByteArray(), null), "e1")!!.askTwice)
        assertTrue(ChangeRequest.parse(statement("e1", null, "a".toByteArray()).replace("program: no", "program: yes"), "e1")!!.askTwice)
    }

    @Test fun hiddenCharactersAreShown() {
        assertEquals("plain text", visible("plain text"))
        assertEquals("é 🌱", visible("é 🌱"))
        assertEquals("a‹U+200B›b‹U+00A0›c‹U+000D›⇥   d‹U+2066›‹U+E0041›", visible("a\u200bb\u00a0c\r\td\u2066" + String(Character.toChars(0xE0041))))
    }

    private fun show(before: String, after: String) = Difference.of(before.toByteArray(), after.toByteArray())!!
    private fun Difference.text() = lines.joinToString("|") { mapOf(Kind.SAME to " ", Kind.ADDED to "+", Kind.REMOVED to "-", Kind.SKIPPED to "~")[it.kind] + it.text + if (it.open) "$" else "" }

    @Test fun differenceShowsEveryChangedLine() {
        assertEquals(" a|-b|+x|+y| c", show("a\nb\nc\n", "a\nx\ny\nc\n").text())
        assertEquals("+a|+b", show("", "a\nb\n").text())
        assertEquals("~7| 8| 9|-10|+ten", show((1..10).joinToString("") { "$it\n" }, (1..9).joinToString("") { "$it\n" } + "ten\n").text())
        // Rebuilt from the shown lines, both sides are complete.
        val random = java.util.Random(7)
        repeat(300) {
            fun side() = List(random.nextInt(6)) { "abc"[random.nextInt(3)].toString() }
            val a = side(); val b = side()
            val d = show(a.joinToString("") { "$it\n" }, b.joinToString("") { "$it\n" })
            if (d.lines.none { it.kind == Kind.SKIPPED }) {
                assertEquals(a, d.lines.filter { it.kind != Kind.ADDED }.map { it.text })
                assertEquals(b, d.lines.filter { it.kind != Kind.REMOVED }.map { it.text })
            } else assertEquals(a, b.takeIf { d.added + d.removed == 0 } ?: a)
        }
    }

    @Test fun aMissingLineBreakIsADifferenceThatTextCannotImitate() {
        assertEquals("-a$|+a", show("a", "a\n").text())
        assertNull(Difference.of("a".toByteArray(), "a\u0000\n".toByteArray())) // not text, so it can never look the same
    }

    @Test fun whatCannotBeShownIsNotCalledADifference() {
        assertNull(Difference.of(ByteArray(0), byteArrayOf(-1, 0, 1)))
        assertNull(Difference.of(ByteArray(0), "x\n".repeat(Difference.MOST_LINES + 1).toByteArray()))
        assertNull(Difference.of("x\n".repeat(5_000).toByteArray(), "y\n".repeat(5_000).toByteArray()))
    }

    @Test fun hexadecimalIsStrict() {
        assertArrayEquals(byteArrayOf(0, -1, 16), unhex("00ff10"))
        assertEquals("00ff10", hex(byteArrayOf(0, -1, 16)))
        for (bad in listOf("0", "0g", " 0")) assertNull(unhex(bad))
    }

    companion object {
        /** The text as GoreeCloud Commander 0.6.0 writes it. */
        fun statement(change: String, before: ByteArray?, after: ByteArray?): String {
            val action = if (before == null) "create" else if (after == null) "remove" else "edit"
            return "GoreeCloud Commander approval 1\nchange: $change\nnonce: 00112233445566778899aabbccddeeff\nasked: 2026-12-24T18:00:00Z\n" +
                "client: \"Claude\"\ngrant: \"shared\"\naction: $action\nitem: file\npath: \"notes/plan.txt\"\nto: -\n" +
                "before: ${before?.let(::sha256) ?: "-"}\nafter: ${after?.let(::sha256) ?: "-"}\nprogram: no\n"
        }
    }
}
