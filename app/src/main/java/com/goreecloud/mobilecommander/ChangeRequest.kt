package com.goreecloud.mobilecommander

import org.json.JSONException
import org.json.JSONTokener
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * One waiting change, read from the exact text that the owner's key signs. The hub also sends
 * names of its own, but nothing is shown or decided from those.
 */
internal class ChangeRequest private constructor(
    val statement: String, val change: String, val asked: Instant, val client: String,
    val grant: String, val action: Action, val folder: Boolean, val path: String, val to: String?,
    val before: String?, val after: String?, val program: Boolean) {

    enum class Action(val word: String) { EDIT("edit"), CREATE("create"), CREATE_FOLDER("create folder"), MOVE("move"), REMOVE("remove") }

    val name get() = path.substringAfterLast('/')
    val place get() = path.substringBeforeLast('/', "")
    /** Losing something, or adding something that can run, is asked twice. */
    val askTwice get() = action == Action.REMOVE || program

    /** What the key signs: this change and one answer, for a short time. */
    fun signed(decision: Decision, until: String) = "${statement}decision: ${decision.word}\nuntil: $until\n"

    enum class Decision(val word: String) { APPLY("apply"), DISCARD("discard") }

    companion object {
        private const val FIRST = "GoreeCloud Commander approval 1"
        private val LINES = listOf("change", "nonce", "asked", "client", "grant", "action", "item", "path", "to", "before", "after", "program")
        private val HASH = Regex("[0-9a-f]{64}")

        /** Null unless every line is exactly as expected. An unknown fact must never be signed unseen. */
        fun parse(text: String, wanted: String): ChangeRequest? {
            if (text.length > 32_768 || !text.endsWith("\n")) return null
            val lines = text.dropLast(1).split('\n')
            if (lines.size != LINES.size + 1 || lines[0] != FIRST) return null
            val facts = LINES.zip(lines.drop(1)).associate { (key, line) ->
                if (!line.startsWith("$key: ")) return null
                key to line.substring(key.length + 2)
            }
            fun fact(key: String) = facts.getValue(key)
            fun hash(key: String) = fact(key).takeIf { it != "-" }?.also { if (!HASH.matches(it)) return null }
            val asked = try { Instant.parse(fact("asked")) } catch (_: DateTimeParseException) { return null }
            val action = Action.entries.find { it.word == fact("action") } ?: return null
            val before = hash("before")
            val after = hash("after")
            val to = if (fact("to") == "-") null else quoted(fact("to")) ?: return null
            val folder = when (fact("item")) { "folder" -> true; "file" -> false; else -> return null }
            val program = when (fact("program")) { "yes" -> true; "no" -> false; else -> return null }
            val fits = when (action) {
                Action.EDIT -> before != null && after != null && to == null && !folder
                Action.CREATE -> before == null && after != null && to == null && !folder
                Action.CREATE_FOLDER -> before == null && after == null && to == null && folder
                Action.MOVE -> to != null
                Action.REMOVE -> after == null && to == null
            }
            if (!fits || fact("change") != wanted || fact("nonce").length < 16) return null
            return ChangeRequest(text, wanted, asked, quoted(fact("client")) ?: return null,
                quoted(fact("grant")) ?: return null, action, folder,
                quoted(fact("path"))?.takeIf(String::isNotEmpty) ?: return null, to, before, after, program)
        }

        private fun quoted(value: String): String? {
            if (value.length < 2 || value.first() != '"' || value.last() != '"') return null
            return try {
                val reader = JSONTokener(value)
                (reader.nextValue() as? String)?.takeIf { !reader.more() }
            } catch (_: JSONException) { null }
        }
    }
}

internal fun sha256(data: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(data))
internal fun hex(data: ByteArray): String = buildString(data.size * 2) {
    for (b in data) { append("0123456789abcdef"[b.toInt() shr 4 and 15]); append("0123456789abcdef"[b.toInt() and 15]) }
}
internal fun unhex(text: String): ByteArray? {
    if (text.length % 2 != 0) return null
    return ByteArray(text.length / 2) { i ->
        val high = Character.digit(text[2 * i], 16)
        val low = Character.digit(text[2 * i + 1], 16)
        if (high < 0 || low < 0) return null
        (high * 16 + low).toByte()
    }
}

/** Characters that cannot be seen, or that reorder text, are shown as their number. */
internal fun visible(text: String): String {
    if (text.all { it in ' '..'~' }) return text
    return buildString {
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            val hidden = when (Character.getType(c).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
                Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
                Character.SPACE_SEPARATOR -> c != ' '.code
                else -> c == 0x115F || c == 0x1160 || c == 0x3164 || c == 0xFFA0 // blank letters
            }
            if (c == '\t'.code) append("⇥   ") else if (hidden) append("‹U+%04X›".format(c)) else appendCodePoint(c)
        }
    }
}

/** The phone makes the difference itself, from contents whose checksums it has checked. */
internal class Difference(val lines: List<Line>, val added: Int, val removed: Int) {
    enum class Kind { SAME, ADDED, REMOVED, SKIPPED }
    /** For [Kind.SKIPPED], [text] is how many unchanged lines are left out. [open] means that no line break follows. */
    class Line(val kind: Kind, private val raw: String) {
        val text get() = raw.removeSuffix(OPEN)
        val open get() = raw.endsWith(OPEN)
    }

    companion object {
        private const val AROUND = 2
        private const val MOST_CELLS = 4_000_000L
        const val MOST_LINES = 2_000

        /** Null when the contents are not text, or the difference is too long to look through. */
        fun of(before: ByteArray, after: ByteArray): Difference? {
            val old = lines(before) ?: return null
            val new = lines(after) ?: return null
            var start = 0
            while (start < old.size && start < new.size && old[start] == new[start]) start++
            var end = 0
            while (end < old.size - start && end < new.size - start && old[old.size - 1 - end] == new[new.size - 1 - end]) end++
            val a = old.subList(start, old.size - end)
            val b = new.subList(start, new.size - end)
            if ((a.size + 1L) * (b.size + 1L) > MOST_CELLS) return null
            val length = Array(a.size + 1) { IntArray(b.size + 1) }
            for (i in a.indices.reversed()) for (j in b.indices.reversed())
                length[i][j] = if (a[i] == b[j]) length[i + 1][j + 1] + 1 else maxOf(length[i + 1][j], length[i][j + 1])
            val all = mutableListOf<Line>()
            old.subList(0, start).forEach { all += Line(Kind.SAME, it) }
            var i = 0
            var j = 0
            while (i < a.size || j < b.size) when {
                i < a.size && j < b.size && a[i] == b[j] -> { all += Line(Kind.SAME, a[i]); i++; j++ }
                i < a.size && (j == b.size || length[i + 1][j] >= length[i][j + 1]) -> all += Line(Kind.REMOVED, a[i++])
                else -> all += Line(Kind.ADDED, b[j++])
            }
            old.subList(old.size - end, old.size).forEach { all += Line(Kind.SAME, it) }
            val short = shorten(all)
            if (short.size > MOST_LINES) return null
            return Difference(short, all.count { it.kind == Kind.ADDED }, all.count { it.kind == Kind.REMOVED })
        }

        private fun shorten(all: List<Line>): List<Line> {
            val keep = BooleanArray(all.size)
            all.forEachIndexed { i, line ->
                if (line.kind != Kind.SAME) for (k in maxOf(0, i - AROUND)..minOf(all.size - 1, i + AROUND)) keep[k] = true
            }
            val out = mutableListOf<Line>()
            var i = 0
            while (i < all.size) {
                if (keep[i]) { out += all[i++]; continue }
                val from = i
                while (i < all.size && !keep[i]) i++
                out += Line(Kind.SKIPPED, "${i - from}")
            }
            return out
        }

        fun isText(data: ByteArray) = lines(data) != null

        /** A missing line break at the end is a difference too. It is marked with a character that no text here can hold. */
        private fun lines(data: ByteArray): List<String>? {
            if (data.isEmpty()) return emptyList()
            val text = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString()
            } catch (_: CharacterCodingException) { return null }
            if ('\u0000' in text) return null
            val parts = text.split('\n')
            return if (parts.last().isEmpty()) parts.dropLast(1) else parts.dropLast(1) + (parts.last() + OPEN)
        }

        private const val OPEN = "\u0000"
    }
}
