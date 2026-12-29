"""Approve made-up changes to a domain and a website on real Android. Part of the emulator check; `ui` and `hub` come from remote_check.py."""
import time

import stand_in_web as web


def check(ui, hub, unlock):
    def look(title):
        ui.wait("A change waits", seconds=60)
        ui.tap("Look at it")
        ui.wait(title)

    def both(name):
        ui.capture("light-" + name, 2)
        ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
        ui.capture("dark-" + name, 2)
        ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)

    def leave(change):
        (hub.changes / f"{change}.json").unlink()
        ui.tap("Decide later")
        for _ in range(60):
            if not ui.match(ui.nodes(), "A change waits"):
                return
            time.sleep(1)
        raise AssertionError("a request that is gone still waits")

    web.record(hub.changes, "w1", "remove", "MX", "example.com", "mail.example.net", None, "remove,mail,main", priority=10)
    look("Remove this record?")
    both("record-careful")
    ui.require(ui.find("Approve…") and not ui.match(ui.nodes(), "Approve change"), "removing a record that mail needs asks twice")
    leave("w1")

    web.record(hub.changes, "w2", "add", "TXT", "check.example.com", None, "service-verification=" + "0123456789abcdef" * 6)
    look("Add this record?")
    both("record-new")
    leave("w2")

    web.record(hub.changes, "w3", "change", "A", "photos.example.com", "192.0.2.10", "198.51.100.7", now={"ready": False, "moved": True, "problems": []})
    look("It changed")
    both("record-moved")
    ui.require(not ui.match(ui.nodes(), "Approve change"), "a record that is not the same any more cannot be approved")
    ui.tap("Remove this request")
    ui.wait("Turned down")
    ui.require((hub.changes / "discard-w3").read_text() == "deny key"
               and not (hub.changes / "w3.json").exists()
               and not (hub.changes / "apply-w3").exists(),
               "a moved record is removed with the deny-only key, never applied")
    ui.tap("Back to Access")

    web.version(hub.changes, "w4")
    look("Go back to this version?")
    both("website-back")
    ui.tap("Approve going back")
    unlock(ui)
    ui.wait("Older version live")
    ui.capture("light-website-went")
    ui.tap("Back to Access")

    web.record(hub.changes, "w5", "change", "A", "photos.example.com", "192.0.2.10", "198.51.100.7")
    look("Change this address?")
    both("record-change")
    ui.tap("Approve change")
    time.sleep(3)
    ui.require((hub.changes / "w5.json").exists(), "a change to the domain waits for the screen lock")
    unlock(ui)
    ui.wait("Changed")
    ui.require((hub.changes / "apply-w5").read_text() == "approval key", "a change to the domain approved with the screen lock is accepted")
    ui.capture("light-record-changed")
    ui.tap("Back to Access")
    ui.wait("You approved photos.example.com at ", prefix=True)
    ui.passed("the Access page says which name was changed")
