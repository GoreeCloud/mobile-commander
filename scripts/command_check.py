"""Approve, follow and stop made-up commands on real Android. Part of the emulator check; `r` is remote_check.py."""
import time

import stand_in_commands as commands

PUSH = ["/usr/bin/git", "push", "origin", "feat/clearer-notes"]


def check(ui, hub, r):
    decided = lambda change, how: (hub.changes / f"{how}-{change}").exists()

    def dark(name, title=None):
        ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
        if title:
            r.shade(ui, title)
            ui.snap("dark-" + name)
        else:
            ui.capture("dark-" + name, 2)
        ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)

    # In the app.
    commands.propose(hub.changes, "r1", PUSH)
    ui.wait("A change waits", seconds=60)
    ui.tap("Look at it")
    ui.wait("Run this?")
    ui.require(ui.find("git push origin feat/clearer-notes"), "the page shows the exact command")
    ui.capture("light-command", 2)
    dark("command")
    ui.adb("shell", "settings", "put", "system", "font_scale", "2.0"); time.sleep(3)
    ui.capture("light-large-command", 3)
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.0"); time.sleep(3)
    ui.wait("Run this?")
    ui.tap("Approve")
    time.sleep(3)
    ui.require((hub.changes / "r1.json").exists(), "a command waits for the screen lock")
    r.unlock(ui)
    ui.wait("Running")
    ui.require((hub.changes / "apply-r1").read_text() == "approval key", "a command approved with the screen lock is accepted")
    ui.capture("light-command-running")
    ui.key("KEYCODE_HOME")
    r.told(ui, "Running", "light-command-left-running")
    ui.require(r.button(r.shade(ui, "Running", "Stop it"), ui, "Stop it"), "leaving the app keeps Stop it within reach")
    ui.key("KEYCODE_HOME")
    ui.start()
    ui.wait("Running")
    commands.end(hub.changes, "r1", ending="To github.com:GoreeCloud/commander\n * [new branch] feat/clearer-notes\n")
    ui.wait("It worked", seconds=60)
    ui.capture("light-command-worked", 2)
    dark("command-worked")
    ui.tap("Back to Access")
    ui.wait("You approved Send commits to GitHub at ", prefix=True)

    # What needs care.
    commands.propose(hub.changes, "r2", ["/usr/bin/bash", "-c", "make clean\nmake"], "Run a program", "do anything your account can do on this device", care=True)
    ui.wait("A change waits", seconds=60)
    ui.tap("Look at it")
    ui.wait("Run this?")
    ui.capture("light-command-careful", 2)
    ui.require(ui.find("Approve\u2026") and not ui.match(ui.nodes(), "Approve"), "a command that needs care asks twice")
    ui.tap("Don\u2019t allow")
    ui.wait("Turned down")
    ui.tap("Back to Access")

    # From the popup.
    ask = "Claude wants to run a command"
    ui.key("KEYCODE_HOME")
    commands.propose(hub.changes, "r3", PUSH)
    r.told(ui, ask, "light-command-popup")
    items = r.shade(ui, ask)
    ui.snap("light-command-popup-open")
    ui.require(all(r.button(items, ui, text) for text in ("git push origin feat/clearer-notes", "Deny", "Approve")), "the popup shows the exact command")
    dark("command-popup-open", ask)
    r.press(ui, r.shade(ui, ask), "Approve")
    time.sleep(3)
    ui.snap("light-command-popup-approve")
    r.unlock(ui)
    ui.require(r.until(lambda: decided("r3", "apply")), "a command is approved from the popup with the screen lock")
    r.told(ui, "Running", "light-command-popup-running")
    items = r.shade(ui, "Running", "Stop it")
    ui.snap("light-command-popup-running-open")
    r.press(ui, items, "Stop it")
    ui.require(r.until(lambda: decided("r3", "discard")), "Stop it needs one tap")
    ui.require((hub.changes / "discard-r3").read_text() == "deny key", "it is signed with the key that can only turn down")
    r.told(ui, "Stopped", "light-command-popup-stopped")
    commands.propose(hub.changes, "r4", PUSH)
    r.told(ui, ask)
    r.press(ui, r.shade(ui, ask), "Approve")
    r.unlock(ui)
    ui.require(r.until(lambda: decided("r4", "apply")), "another one is approved")
    commands.end(hub.changes, "r4", code=1, ending="! [rejected] feat/clearer-notes\n(fetch first)\nerror: failed to push some refs\n")
    r.told(ui, "It didn\u2019t work", "light-command-popup-failed")
    r.press(ui, r.shade(ui, "It didn\u2019t work", None), "It didn\u2019t work")
    ui.wait("What it said at the end")
    ui.require(ui.match(ui.nodes(), "It didn\u2019t work"), "its popup opens the result")
    ui.capture("light-command-failed", 2)
    ui.tap("Back to Access")
    for old in hub.changes.glob("r*.end"):
        old.unlink()
