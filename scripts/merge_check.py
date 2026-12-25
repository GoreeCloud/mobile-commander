"""Approve a made-up merge on real Android. Part of the emulator check; `ui` and `hub` come from remote_check.py."""
import time

import stand_in_merges as merges


def check(ui, hub, unlock):
    def look(change, title, *more, **facts):
        merges.propose(hub.changes, change, title, *more, **facts)
        ui.wait("A change waits", seconds=60)
        ui.tap("Look at it")

    def leave(change):
        (hub.changes / f"{change}.json").unlink()
        ui.tap("Decide later")
        for _ in range(60):
            if not ui.match(ui.nodes(), "A change waits"):
                return
            time.sleep(1)
        raise AssertionError("a merge request that is gone still waits")

    def dark(name):
        ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
        ui.capture("dark-" + name, 2)
        ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)

    look("m1", "Run the emulator tests at night", merges.CAREFUL)
    ui.wait("Merge this?")
    ui.capture("light-merge-careful", 2)
    dark("merge-careful")
    ui.require(ui.find("Approve…") and not ui.match(ui.nodes(), "Approve merge"), "a merge that changes the tests asks twice")
    leave("m1")

    title = "Make a turned-down change unmistakable and look less often"
    look("m2", title, merges.PLAIN, now=[merges.test("android", True, "failed", 480), merges.test("emulator (36)", False, "running"),
                                         merges.test("core-policy", True, "passed", 41)], problems=["The test android failed."])
    ui.wait("Not ready yet")
    ui.capture("light-merge-not-ready", 2)
    dark("merge-not-ready")
    ui.require(not any(ui.match(ui.nodes(), text) for text in ("Approve merge", "Approve…")), "a merge whose test failed cannot be approved")
    leave("m2")

    look("m3", title, merges.PLAIN)
    ui.wait("Merge this?")
    ui.capture("light-merge", 2)
    dark("merge")
    ui.tap("Tests")
    ui.wait("All 3 passed")
    ui.capture("light-merge-tests")
    ui.go("Back")
    ui.tap("What changes")
    ui.wait("3 files")
    ui.capture("light-merge-files")
    ui.tap("hub.go")
    ui.wait("2 lines added, 1 removed")
    ui.capture("light-merge-file")
    ui.key("KEYCODE_BACK")
    ui.key("KEYCODE_BACK")
    ui.wait("Merge this?")
    ui.passed("Android's Back button leads through the pages of a merge")
    ui.tap("Approve merge")
    time.sleep(3)
    ui.require((hub.changes / "m3.json").exists(), "a merge waits for the screen lock")
    unlock(ui)
    ui.wait("Merged")
    ui.require((hub.changes / "apply-m3").read_text() == "approval key", "a merge approved with the screen lock is accepted")
    ui.capture("light-merged")
    ui.tap("Back to Access")
    ui.wait("You approved mobile-commander #12 at ", prefix=True)
    ui.passed("the Access page says which merge was approved")
