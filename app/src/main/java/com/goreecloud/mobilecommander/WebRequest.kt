package com.goreecloud.mobilecommander

import org.json.JSONArray
import org.json.JSONException
import java.time.Instant
import java.time.format.DateTimeParseException

/** One change to the owner's domain or website, read from the exact text that the owner's key signs. */
internal sealed interface WebRequest : Ask {
    companion object {
        private val NAME = Regex("w[1-9][0-9]{0,9}")
        private val LOOK = Regex("https://[a-z0-9-]{1,63}(\\.[a-z0-9-]{1,63}){1,4}\\.pages\\.dev")

        fun isWeb(change: String) = NAME.matches(change)
        /** Only the finished version of a website at Cloudflare may be opened from here. */
        fun isLook(address: String) = LOOK.matches(address)

        /** Null unless every line is exactly as expected. An unknown fact must never be signed unseen. */
        fun parse(text: String, wanted: String): WebRequest? {
            if (text.length > 16_384 || !text.endsWith("\n") || !isWeb(wanted)) return null
            val lines = text.dropLast(1).split('\n')
            return when (lines[0]) {
                DnsRequest.FIRST -> DnsRequest.read(Facts.of(lines, DnsRequest.LINES, wanted) ?: return null, text)
                SiteRequest.FIRST -> SiteRequest.read(Facts.of(lines, SiteRequest.LINES, wanted) ?: return null, text)
                else -> null
            }
        }
    }

    /** The lines of a request by name, once all of them are there and in order. */
    class Facts private constructor(private val all: Map<String, String>, val change: String, val asked: Instant, val client: String) {
        fun fact(key: String) = all.getValue(key)
        fun words(key: String) = ChangeRequest.quoted(fact(key))

        companion object {
            private val START = listOf("change", "nonce", "asked", "client", "grant")

            fun of(lines: List<String>, own: List<String>, wanted: String): Facts? {
                val keys = START + own
                if (lines.size != keys.size + 1) return null
                val all = keys.zip(lines.drop(1)).associate { (key, line) ->
                    if (!line.startsWith("$key: ")) return null
                    key to line.substring(key.length + 2)
                }
                val asked = try { Instant.parse(all.getValue("asked")) } catch (_: DateTimeParseException) { return null }
                if (all["change"] != wanted || all.getValue("nonce").length < 16 || ChangeRequest.quoted(all.getValue("grant")) == null) return null
                return Facts(all, wanted, asked, ChangeRequest.quoted(all.getValue("client")) ?: return null)
            }
        }
    }
}

/** One DNS record that would be added, changed or removed. */
internal class DnsRequest private constructor(
    override val statement: String, override val change: String, override val asked: Instant, override val client: String,
    val domain: String, val action: Action, val type: String, override val name: String,
    val before: Setting?, val after: Setting?, val records: Int, val careful: List<Care>) : WebRequest {

    enum class Action { ADD, CHANGE, REMOVE }
    /** Why it asks twice. */
    enum class Care { REMOVE, MAIL, MAIN, MANY, CERTIFICATES, LISTED }
    /** What the name leads to, and for how many seconds others may remember it. */
    class Setting(val value: String, val ttl: Int, val priority: Int?)

    /** Whether the name leads to a server, so that a person would call it an address. */
    val address get() = type == "A" || type == "AAAA"
    /** Whether visitors would reach another server. */
    val leads get() = address && action == Action.CHANGE && before?.value != after?.value

    companion object {
        const val FIRST = "GoreeCloud domain approval 1"
        val LINES = listOf("domain", "action", "type", "name", "before", "before-ttl", "before-priority", "after", "after-ttl", "after-priority",
            "records", "near", "careful")
        private val TYPES = listOf("A", "AAAA", "ALIAS", "CAA", "CNAME", "MX", "SRV", "TXT")
        private val HASH = Regex("[0-9a-f]{64}")
        private val NUMBER = Regex("0|[1-9][0-9]{0,8}")

        private fun number(text: String) = text.takeIf(NUMBER::matches)?.toInt()

        fun read(f: WebRequest.Facts, text: String): DnsRequest? {
            fun setting(side: String): Setting? {
                val priority = f.fact("$side-priority")
                return Setting(f.words(side) ?: return null, number(f.fact("$side-ttl")) ?: return null,
                    if (priority == "-") null else number(priority) ?: return null)
            }
            fun nothing(side: String) = listOf(side, "$side-ttl", "$side-priority").all { f.fact(it) == "-" }
            val action = Action.entries.find { it.name.lowercase() == f.fact("action") } ?: return null
            val before = if (action == Action.ADD) null else setting("before") ?: return null
            val after = if (action == Action.REMOVE) null else setting("after") ?: return null
            if (before == null && !nothing("before") || after == null && !nothing("after")) return null
            val careful = if (f.fact("careful") == "-") emptyList()
                else f.fact("careful").split(',').map { word -> Care.entries.find { it.name.lowercase() == word } ?: return null }
            if ((action == Action.REMOVE) != (Care.REMOVE in careful)) return null
            val domain = f.words("domain")?.takeIf(String::isNotEmpty) ?: return null
            val name = f.words("name") ?: return null
            if (name != domain && !name.endsWith(".$domain") || f.fact("type") !in TYPES || !HASH.matches(f.fact("near"))) return null
            return DnsRequest(text, f.change, f.asked, f.client, domain, action, f.fact("type"), name, before, after,
                number(f.fact("records")) ?: return null, careful)
        }
    }
}

/** An earlier version of a website that would be live again. */
internal class SiteRequest private constructor(
    override val statement: String, override val change: String, override val asked: Instant, override val client: String,
    val site: String, val addresses: List<String>, val live: Version, val back: Version, val look: String) : WebRequest {

    class Version(val id: String, val made: Instant, val title: String, val commit: String?)

    /** Where visitors see it. The address that Cloudflare gave it counts only if it has no other. */
    val address get() = addresses.firstOrNull { !it.endsWith(".pages.dev") } ?: addresses.firstOrNull() ?: site
    override val name get() = address

    companion object {
        const val FIRST = "GoreeCloud website approval 1"
        val LINES = listOf("site", "addresses", "live", "live-made", "live-title", "live-commit", "back", "back-made", "back-title", "back-commit", "look")
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private val COMMIT = Regex("[0-9a-fA-F]{40}")

        fun read(f: WebRequest.Facts, text: String): SiteRequest? {
            fun version(side: String): Version? {
                val made = try { Instant.parse(f.fact("$side-made")) } catch (_: DateTimeParseException) { return null }
                val commit = f.fact("$side-commit")
                if (!ID.matches(f.fact(side)) || commit != "-" && !COMMIT.matches(commit)) return null
                return Version(f.fact(side), made, f.words("$side-title") ?: return null, commit.takeIf { it != "-" })
            }
            val addresses = try {
                JSONArray(f.fact("addresses")).let { all -> (0 until all.length()).map { all.get(it) as? String ?: return null } }
            } catch (_: JSONException) { return null }
            val live = version("live") ?: return null
            val back = version("back") ?: return null
            if (live.id == back.id) return null
            return SiteRequest(text, f.change, f.asked, f.client, f.words("site") ?: return null, addresses, live, back,
                f.words("look")?.takeIf(WebRequest::isLook) ?: return null)
        }
    }
}
