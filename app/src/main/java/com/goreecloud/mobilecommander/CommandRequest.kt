package com.goreecloud.mobilecommander

import org.json.JSONArray
import org.json.JSONException
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * One exact command that would run outside Commander's sandbox. Everything but [reason] comes from the
 * owner's own list on that computer, or was checked there.
 */
internal class CommandRequest private constructor(
    override val statement: String, override val change: String, override val asked: Instant, override val client: String,
    val device: String, val title: String, val command: List<String>, val place: String, val can: String, val undo: String,
    val affects: String?, val seconds: Int, val reason: String, val care: Boolean) : Ask {

    override val name get() = title

    /** The command as it would be typed, with every word that is not plain in quotes. */
    val line get() = command.withIndex().joinToString(" ") { (n, word) -> quoted(if (n == 0) word.removePrefix("/usr/bin/") else word) }

    companion object {
        private const val FIRST = "GoreeCloud command approval 1"
        private val LINES = listOf("change", "nonce", "asked", "client", "grant", "device", "title", "command", "folder", "place", "can", "undo",
            "affects", "seconds", "reason", "care")
        private val NAME = Regex("r[1-9][0-9]{0,9}")
        private val PLAIN = Regex("[A-Za-z0-9_@%+=:,./~-]+")

        fun isCommand(change: String) = NAME.matches(change)

        private fun quoted(word: String) = if (PLAIN.matches(word)) word
            else "'" + word.replace("'", "'\\''").split('\n').joinToString("↵\n", transform = ::visible) + "'"

        /** Null unless every line is exactly as expected. An unknown fact must never be signed unseen. */
        fun parse(text: String, wanted: String): CommandRequest? {
            if (text.length > 65_536 || !text.endsWith("\n")) return null
            val lines = text.dropLast(1).split('\n')
            if (lines.size != LINES.size + 1 || lines[0] != FIRST) return null
            val facts = LINES.zip(lines.drop(1)).associate { (key, line) ->
                if (!line.startsWith("$key: ")) return null
                key to line.substring(key.length + 2)
            }
            fun fact(key: String) = facts.getValue(key)
            fun words(key: String) = ChangeRequest.quoted(fact(key))?.takeIf(String::isNotBlank)
            val asked = try { Instant.parse(fact("asked")) } catch (_: DateTimeParseException) { return null }
            if (!isCommand(wanted) || fact("change") != wanted || fact("nonce").length < 16) return null
            val command = list(fact("command"))?.takeIf { it.isNotEmpty() && it[0].startsWith("/") } ?: return null
            if (words("grant") == null || words("folder")?.startsWith("/") != true) return null
            return CommandRequest(text, wanted, asked, words("client") ?: return null, words("device") ?: return null, words("title") ?: return null,
                command, words("place") ?: return null, words("can") ?: return null, words("undo") ?: return null,
                if (fact("affects") == "-") null else words("affects") ?: return null,
                fact("seconds").toIntOrNull()?.takeIf { it > 0 && "$it" == fact("seconds") } ?: return null,
                words("reason") ?: return null, when (fact("care")) { "yes" -> true; "no" -> false; else -> return null })
        }

        /** Only words, and written exactly as the computer writes them, so nothing beside them goes unnoticed. */
        private fun list(value: String): List<String>? = try {
            val all = JSONArray(value)
            (0 until all.length()).map { all.get(it) as? String ?: return null }.takeIf { it.joinToString(",", "[", "]", transform = ::written) == value }
        } catch (_: JSONException) { null }

        private fun written(word: String) = buildString {
            append('"')
            for (c in word) when (c) { '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\t' -> append("\\t"); else -> append(c) }
            append('"')
        }
    }
}

/** How a command went. The computer's word, not signed. */
internal class CommandOutcome(val state: String, val exitCode: Int?, val seconds: Int?, val note: String?, val ending: String, val cut: Boolean) {
    val underWay get() = state == "starting" || state == "running"
    val worked get() = state == "finished" && exitCode == 0
}
