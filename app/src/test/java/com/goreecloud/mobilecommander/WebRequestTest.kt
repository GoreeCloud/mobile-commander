package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.DnsRequest.Action
import com.goreecloud.mobilecommander.DnsRequest.Care
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebRequestTest {
    private fun dns(text: String) = WebRequest.parse(text, "w3") as DnsRequest?
    private fun site(text: String) = WebRequest.parse(text, "w3") as SiteRequest?

    @Test fun everyFactOfARecordIsReadFromTheSignedText() {
        val r = dns(record("w3"))!!
        assertEquals(listOf("w3", "Claude", "example.com", Action.CHANGE, "A", "photos.example.com", 51, emptyList<Care>(), true, Instant.parse("2026-12-27T09:12:00Z")),
            listOf(r.change, r.client, r.domain, r.action, r.type, r.name, r.records, r.careful, r.address, r.asked))
        assertEquals(listOf("192.0.2.10", 600, null), r.before!!.run { listOf(value, ttl, priority) })
        assertEquals(listOf("198.51.100.7", 600, null), r.after!!.run { listOf(value, ttl, priority) })
        assertEquals(record("w3") + "decision: apply\nuntil: 2026-12-27T09:14:00Z\n", r.signed(ChangeRequest.Decision.APPLY, "2026-12-27T09:14:00Z"))
        val added = dns(record("w3", "add", "TXT", "example.com", null, "say=\\\"hi\\\"", careful = "mail"))!!
        assertEquals(listOf(null, "say=\"hi\"", listOf(Care.MAIL), false), listOf(added.before, added.after!!.value, added.careful, added.address))
        val gone = dns(record("w3", "remove", "MX", "example.com", "mail.example.net", null, careful = "remove,mail,main", priority = "10"))!!
        assertEquals(listOf(10, null, listOf(Care.REMOVE, Care.MAIL, Care.MAIN)), listOf(gone.before!!.priority, gone.after, gone.careful))
    }

    @Test fun everyFactOfAVersionIsReadFromTheSignedText() {
        val r = site(version("w3"))!!
        assertEquals(listOf("garden", "www.example.com", "www.example.com", "Newer", "Older", null, "https://bbbbbbbb.garden.pages.dev"),
            listOf(r.site, r.address, r.name, r.live.title, r.back.title, r.back.commit, r.look))
        assertEquals("a".repeat(40), r.live.commit)
        assertEquals(Instant.parse("2026-11-02T08:15:00Z"), r.back.made)
        assertEquals("garden.pages.dev", site(version("w3").replace("\"garden.pages.dev\",\"www.example.com\"", "\"garden.pages.dev\""))!!.address)
        assertEquals("garden", site(version("w3").replace("\"garden.pages.dev\",\"www.example.com\"", ""))!!.address)
    }

    @Test fun anythingUnexpectedInARecordIsRefused() {
        val good = record("w3")
        assertNull(WebRequest.parse(good, "w4"))
        assertNull(dns(good.dropLast(1)))
        assertNull(dns(good + "also: x\n"))
        assertNull(dns(good + "x".repeat(17_000) + "\n"))
        for ((from, to) in listOf(
            "domain approval 1" to "domain approval 2", "domain approval 1" to "website approval 1", "nonce: 0011" to "nonce: 00\nx: ", "nonce: 00112233445566778899aabbccddeeff" to "nonce: 00",
            "asked: 2026" to "asked: x2026", "client: \"" to "client: ", "grant: \"home\"" to "grant: home", "domain: \"example.com\"" to "domain: \"\"", "domain: \"example.com\"" to "domain: \"example.org\"",
            "action: change" to "action: swap", "action: change" to "action: add", "action: change" to "action: remove", "type: A" to "type: NS", "type: A" to "type: a",
            "name: \"photos.example.com\"" to "name: \"photosexample.com\"", "before: \"192.0.2.10\"" to "before: -", "before: \"192.0.2.10\"" to "before: 192.0.2.10",
            "before-ttl: 600" to "before-ttl: -", "before-ttl: 600" to "before-ttl: 0600", "before-priority: -" to "before-priority: x", "after: \"198.51.100.7\"" to "after: -",
            "after-ttl: 600" to "after-ttl: -6", "after-priority: -" to "after-priority: ", "records: 51" to "records: many", "near: 0" to "near: x", "near: 0" to "near: 00",
            "careful: -" to "careful: ", "careful: -" to "careful: no", "careful: -" to "careful: mail,", "careful: -" to "careful: remove")) {
            assertTrue(from, from in good)
            assertNull("$from -> $to", dns(good.replace(from, to)))
        }
        // Removing something is always careful, and nothing may be left over from the other side.
        val gone = record("w3", "remove", "A", "a.example.com", "192.0.2.10", null, careful = "remove")
        assertNotNull(dns(gone))
        assertNull(dns(gone.replace("careful: remove", "careful: -")))
        assertNull(dns(gone.replace("after: -", "after: \"192.0.2.11\"")))
        assertNull(dns(gone.replace("after-ttl: -", "after-ttl: 600")))
    }

    @Test fun anythingUnexpectedInAVersionIsRefused() {
        val good = version("w3")
        for ((from, to) in listOf(
            "website approval 1" to "website approval 2", "website approval 1" to "domain approval 1", "site: \"garden\"" to "site: garden", "addresses: [" to "addresses: ", "\"www.example.com\"]" to "7]",
            "live: aaaaaaaa-" to "live: aaaaaaa-", "live: aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa" to "live: bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", "live-made: " to "live-made: x", "live-title: \"" to "live-title: ",
            "live-commit: aa" to "live-commit: a", "back-made: " to "back-made: x", "back-title: \"" to "back-title: ", "back-commit: -" to "back-commit: none",
            "look: \"https:" to "look: \"http:", ".garden.pages.dev\"\n" to ".garden.pages.dev.example.org\"\n", "look: \"https://" to "look: \"https://me@", ".garden.pages.dev\"\n" to ".garden.pages.dev/x\"\n",
            "look: \"https://bbbbbbbb.garden.pages.dev\"" to "look: \"https://example.org/.pages.dev\"")) {
            assertTrue(from, from in good)
            assertNull("$from -> $to", site(good.replace(from, to)))
        }
    }

    @Test fun noKindOfRequestCanStandInForAnother() {
        for (text in listOf(record("w3"), version("w3"))) {
            assertNull(ChangeRequest.parse(text, "w3"))
            assertNull(MergeRequest.parse(text, "w3"))
            assertNull(CommandRequest.parse(text, "w3"))
            assertNull(WebRequest.parse(text.replace("change: w3", "change: m3"), "m3"))
        }
        assertNull(WebRequest.parse(ChangeRequestTest.statement("w3", null, "a".toByteArray()), "w3"))
        assertEquals(listOf(true, false, false, false, false, false), listOf("w1", "e1", "m1", "r1", "w0", "w01").map(WebRequest::isWeb))
    }

    companion object {
        /** Written the way gc-web writes it. */
        fun record(change: String, action: String = "change", type: String = "A", name: String = "photos.example.com", before: String? = "192.0.2.10",
                   after: String? = "198.51.100.7", careful: String = "-", ttl: Int = 600, priority: String = "-"): String {
            fun side(key: String, value: String?) = if (value == null) "$key: -\n$key-ttl: -\n$key-priority: -\n" else "$key: \"$value\"\n$key-ttl: $ttl\n$key-priority: $priority\n"
            return "GoreeCloud domain approval 1\nchange: $change\nnonce: 00112233445566778899aabbccddeeff\nasked: 2026-12-27T09:12:00Z\nclient: \"Claude\"\ngrant: \"home\"\n" +
                "domain: \"example.com\"\naction: $action\ntype: $type\nname: \"$name\"\n${side("before", before)}${side("after", after)}records: 51\nnear: ${"0".repeat(64)}\ncareful: $careful\n"
        }

        fun version(change: String) = "GoreeCloud website approval 1\nchange: $change\nnonce: 00112233445566778899aabbccddeeff\nasked: 2026-12-27T09:12:00Z\nclient: \"Claude\"\ngrant: \"site\"\n" +
            "site: \"garden\"\naddresses: [\"garden.pages.dev\",\"www.example.com\"]\nlive: aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa\nlive-made: 2026-11-14T23:33:01Z\nlive-title: \"Newer\"\n" +
            "live-commit: ${"a".repeat(40)}\nback: bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb\nback-made: 2026-11-02T08:15:00Z\nback-title: \"Older\"\nback-commit: -\nlook: \"https://bbbbbbbb.garden.pages.dev\"\n"
    }
}
