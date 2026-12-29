package com.goreecloud.mobilecommander

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

/** Something that waits for the owner's yes or no, read from the exact text that the owner's key signs. */
internal interface Ask {
    val statement: String
    val change: String
    val asked: Instant
    val client: String
    /** What the owner knows it by. */
    val name: String

    /** What the key signs: this request and one answer, for a short time. */
    fun signed(decision: ChangeRequest.Decision, until: String) = "${statement}decision: ${decision.word}\nuntil: $until\n"
}

/** One pull request at one exact version, to be merged into one exact version of the main branch. */
internal class MergeRequest private constructor(
    override val statement: String, override val change: String, override val asked: Instant, override val client: String,
    val repository: String, val pull: Int, val title: String, val branch: String, val public: Boolean,
    val tests: String, val files: String, val guard: Boolean, val unseen: Boolean, val site: Site?) : Ask {

    /** The public website that this merge changes too, and the finished version to look at first. */
    class Site(val address: String, val look: String)

    val project get() = repository.substringAfterLast('/')
    override val name get() = "$project #$pull"

    companion object {
        private const val FIRST = "GoreeCloud merge approval 1"
        /** The same with two more lines, for a project from which a website is built. */
        private const val PUBLISHES = "GoreeCloud merge approval 2"
        private val LINES = listOf("change", "nonce", "asked", "client", "grant", "repository", "pull", "title", "head", "branch", "main",
            "method", "public", "tests", "files", "guard", "unseen")
        private val NAME = Regex("m[1-9][0-9]{0,9}")
        private val COMMIT = Regex("[0-9a-f]{40}")
        private val HASH = Regex("[0-9a-f]{64}")
        private val REPOSITORY = Regex("[A-Za-z0-9._-]{1,100}/[A-Za-z0-9._-]{1,100}")

        fun isMerge(change: String) = NAME.matches(change)

        /** Null unless every line is exactly as expected. An unknown fact must never be signed unseen. */
        fun parse(text: String, wanted: String): MergeRequest? {
            if (text.length > 16_384 || !text.endsWith("\n")) return null
            val lines = text.dropLast(1).split('\n')
            val keys = when (lines[0]) {
                FIRST -> LINES
                PUBLISHES -> LINES + listOf("publishes", "look")
                else -> return null
            }
            if (lines.size != keys.size + 1) return null
            val facts = keys.zip(lines.drop(1)).associate { (key, line) ->
                if (!line.startsWith("$key: ")) return null
                key to line.substring(key.length + 2)
            }
            fun fact(key: String) = facts.getValue(key)
            fun words(key: String) = ChangeRequest.quoted(fact(key))
            fun yes(key: String) = when (fact(key)) { "yes" -> true; "no" -> false; else -> null }
            val asked = try { Instant.parse(fact("asked")) } catch (_: DateTimeParseException) { return null }
            val repository = words("repository")?.takeIf(REPOSITORY::matches) ?: return null
            if (!isMerge(wanted) || fact("change") != wanted || fact("nonce").length < 16 || fact("method") !in listOf("merge", "squash")) return null
            if (!COMMIT.matches(fact("head")) || !COMMIT.matches(fact("main")) || !HASH.matches(fact("tests")) || !HASH.matches(fact("files"))) return null
            if (words("grant") == null) return null
            val site = if (keys === LINES) null else Site(words("publishes")?.takeIf(String::isNotEmpty) ?: return null,
                words("look")?.takeIf(WebRequest::isLook) ?: return null)
            return MergeRequest(text, wanted, asked, words("client") ?: return null, repository,
                fact("pull").toIntOrNull()?.takeIf { it > 0 && "$it" == fact("pull") } ?: return null,
                words("title") ?: return null, words("branch")?.takeIf(String::isNotEmpty) ?: return null, yes("public") ?: return null,
                fact("tests"), fact("files"), yes("guard") ?: return null, yes("unseen") ?: return null, site)
        }
    }
}

/** What GitHub said about one test of exactly this version. */
internal class MergeTest(val name: String, val required: Boolean, val state: State, val seconds: Int?) {
    enum class State { PASSED, SKIPPED, MISSING, RUNNING, FAILED }

    /** Skipping is fine only for a test that the project does not need. */
    val good get() = state == State.PASSED || state == State.SKIPPED && !required

    companion object {
        /** Null unless every entry is understood. */
        fun list(from: JSONArray): List<MergeTest>? = try {
            (0 until from.length()).map { i ->
                val test = from.getJSONObject(i)
                MergeTest(test.getString("name"), test.getBoolean("required"),
                    State.entries.find { it.name.lowercase() == test.getString("state") } ?: return null,
                    if (test.isNull("seconds")) null else test.getInt("seconds"))
            }
        } catch (_: JSONException) { null }

        fun list(data: ByteArray): List<MergeTest>? = try { list(JSONObject(data.decodeToString()).getJSONArray("tests")) } catch (_: JSONException) { null }
    }
}

/** One changed file. [lines] is null when they cannot be shown here. */
internal class MergeFile(val path: String, val was: String?, val kind: String, val added: Int, val removed: Int, val guard: Boolean, val lines: Difference?) {
    val name get() = path.substringAfterLast('/')
    val place get() = path.substringBeforeLast('/', "")
    /** A file that only got another name hides nothing. */
    val unseen get() = lines == null && !(kind == "renamed" && added + removed == 0)

    /** Files that belong together, in the order in which they are worth reading. */
    val group get() = when {
        guard -> Group.GUARD
        name.substringAfterLast('.', "").lowercase() in listOf("md", "txt") -> Group.NOTES
        path.lowercase().split('/', '.', '_', '-').any { it == "test" || it == "tests" } || TEST.containsMatchIn(name) -> Group.TESTS
        else -> Group.CODE
    }
    enum class Group { GUARD, CODE, TESTS, NOTES }

    companion object {
        private val TEST = Regex("[a-z0-9]Tests?\\.")

        /** Null unless every entry is understood. */
        fun list(data: ByteArray): List<MergeFile>? = try {
            val files = JSONObject(data.decodeToString()).getJSONArray("files")
            (0 until files.length()).map { i ->
                val file = files.getJSONObject(i)
                val added = file.getInt("added")
                val removed = file.getInt("removed")
                MergeFile(file.getString("path"), if (file.isNull("was")) null else file.getString("was"), file.getString("kind"), added, removed,
                    file.getBoolean("guard"), if (file.isNull("lines")) null else patch(file.getString("lines"), added, removed))
            }
        } catch (_: JSONException) { null }

        private val HUNK = Regex("@@ -(\\d{1,7})(?:,(\\d{1,7}))? \\+(\\d{1,7})(?:,(\\d{1,7}))? @@.*")

        /**
         * The changed lines as GitHub writes them. Null if they are too many, or if they do not add up to what
         * their own headings and the file's totals say, because then something is missing.
         */
        fun patch(text: String, added: Int, removed: Int): Difference? {
            val out = mutableListOf<Difference.Line>()
            var oldLeft = 0
            var newLeft = 0
            var next = 1 // the first line of the new file that has not been shown or counted yet
            for (line in text.split('\n')) {
                if (oldLeft == 0 && newLeft == 0 && !line.startsWith("\\")) {
                    val parts = HUNK.matchEntire(line)?.groupValues ?: return null
                    oldLeft = parts[2].ifEmpty { "1" }.toInt()
                    newLeft = parts[4].ifEmpty { "1" }.toInt()
                    // A place where nothing is left in the new file is named by the line before it.
                    val start = parts[3].toInt() + if (newLeft == 0) 1 else 0
                    if (start < next || oldLeft + newLeft == 0) return null
                    if (start > next) out += Difference.Line(Difference.Kind.SKIPPED, "${start - next}")
                    next = start + newLeft
                    continue
                }
                val rest = line.drop(1)
                if ('\u0000' in rest) return null
                when (line.firstOrNull()) {
                    ' ' -> { out += Difference.Line(Difference.Kind.SAME, rest); oldLeft--; newLeft-- }
                    '+' -> { out += Difference.Line(Difference.Kind.ADDED, rest); newLeft-- }
                    '-' -> { out += Difference.Line(Difference.Kind.REMOVED, rest); oldLeft-- }
                    '\\' -> { // "No newline at end of file", about the line before it
                        val last = out.lastOrNull()?.takeIf { it.kind != Difference.Kind.SKIPPED && !it.open } ?: return null
                        out[out.size - 1] = last.opened()
                    }
                    else -> return null
                }
                if (oldLeft < 0 || newLeft < 0 || out.size > Difference.MOST_LINES) return null
            }
            val plus = out.count { it.kind == Difference.Kind.ADDED }
            val minus = out.count { it.kind == Difference.Kind.REMOVED }
            return if (oldLeft != 0 || newLeft != 0 || plus != added || minus != removed) null else Difference(out, plus, minus)
        }
    }
}
