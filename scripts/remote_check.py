"""Pair the app with a real hub and check what remote access can and cannot do.

Used by the emulator check. `ui` supplies the screen helpers for one device. The hub is a
throwaway one on this computer, reached through adb, and is deleted afterwards.
"""
import json, os, pathlib, re, shutil, subprocess, sys, tempfile, time

import command_check, merge_check, stand_in_commander, stand_in_commands, stand_in_merges, stand_in_web, web_check

ADDRESS = "127.0.0.1:8455"
CODE = re.compile(r"(?:[A-Z2-7]{5}-){4}[A-Z2-7]{5}")


class Hub:
    def __init__(self, program):
        self.program, self.folder, self.process = program, tempfile.mkdtemp(prefix="commander-hub-"), None
        self.log = pathlib.Path(self.folder) / "log"
        self.run("create", ADDRESS)
        self.changes = pathlib.Path(self.folder) / "changes"
        self.changes.mkdir()
        conf = pathlib.Path(self.folder) / "commander.json"
        conf.write_text(json.dumps({name: [sys.executable, str(pathlib.Path(program.__file__).resolve()), str(self.changes)]
                                    for name, program in (("command", stand_in_commander), ("merges", stand_in_merges), ("commands", stand_in_commands), ("web", stand_in_web))}))
        conf.chmod(0o600)

    def run(self, command, *args, text=None):
        """Returns (worked, what it said)."""
        r = subprocess.run([self.program, command, self.folder, *args], input=text, capture_output=True, text=True, timeout=60)
        return r.returncode == 0, (r.stdout + r.stderr).strip()

    def start(self):
        self.process = subprocess.Popen([self.program, "serve", self.folder], stderr=self.log.open("a"))
        time.sleep(1)
        if self.process.poll() is not None:
            raise AssertionError("the hub did not start: " + self.log.read_text())

    def stop(self):
        if self.process:
            self.process.terminate()
            self.process.wait(10)
            self.process = None

    def mesh(self, tool, **arguments):
        meta = {"io.modelcontextprotocol/protocolVersion": "2026-07-28", "io.modelcontextprotocol/clientCapabilities": {}}
        request = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"_meta": meta, "name": tool, "arguments": arguments}}
        result = json.loads(self.run("mcp", text=json.dumps(request) + "\n")[1])["result"]
        return not result["isError"], result["content"][0]["text"]

    def delete(self):
        self.stop()
        shutil.rmtree(self.folder)


def type_code(ui, code):
    """A person pastes this. Typed keys can get lost on a busy emulator, so check them and start over if needed."""
    for size in (40, 20, 10):
        ui.tap("Enter the pairing code here")
        for at in range(0, len(code), size):
            ui.adb("shell", "input", "text", "'" + code[at:at + size] + "'")
            time.sleep(0.4)
        time.sleep(2)
        if any(n.get("text") == code for n in ui.nodes()):
            return
        ui.adb("shell", "am", "force-stop", ui.PKG)
        ui.start()
    raise AssertionError("the pairing code could not be typed")


def turn_on(ui):
    ui.tap("Turn on")
    for _ in range(3):
        items = ui.nodes()
        allow = ui.match(items, "Allow") or ui.match(items, "ALLOW")
        if not allow:
            break
        ui.adb("shell", "input", "tap", str(allow[1]), str(allow[2]))
        time.sleep(1)


def blocked(ui, hub):
    """Make Android itself block the app's network, as a setting on a phone can, and take it back."""
    uid = re.search(r"uid:(\d+)", ui.adb("shell", "pm", "list", "packages", "-U", ui.PKG)).group(1)
    chain = ("shell", "cmd", "connectivity")
    ui.adb(*chain, "set-chain3-enabled", "true", ok=False)
    ui.adb(*chain, "set-package-networking-enabled", "false", ui.PKG, ok=False)
    hub.stop()  # the emulator's USB route is not covered by Android's rule, so make the call fail as well
    time.sleep(2)
    seen = False
    for _ in range(50):
        if ui.match(ui.nodes(), "Blocked by Android"):
            seen = True
            break
        time.sleep(1)
    if seen:
        ui.require(ui.find("Turn on Allow network access"), "a block by Android is named with its fix")
        ui.capture("light-blocked")
        ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
        ui.capture("dark-blocked")
        ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)
    else:
        print("NOT TESTED: this Android has no command that blocks one app", uid, flush=True)
        ui.capture("light-unreachable")
    hub.start()
    ui.adb(*chain, "set-package-networking-enabled", "true", ui.PKG, ok=False)
    ui.adb(*chain, "set-chain3-enabled", "false", ok=False)
    ui.wait("Connected", seconds=90)
    ui.require(hub.run("read", "phone", "battery")[0], "it reconnects by itself afterwards")


PIN = "2580"


def unlock(ui):
    """Answer Android's own prompt with the screen lock."""
    time.sleep(3)
    ui.adb("shell", "input", "text", PIN)
    ui.key("KEYCODE_ENTER")
    for _ in range(4):  # a busy emulator can lose the key, and then the dots of the typed PIN stay
        if not any(n.get("text") and set(n.get("text")) == {"\u2022"} for n in ui.nodes()):
            return
        ui.key("KEYCODE_ENTER")


def notifications(ui):
    return ui.adb("shell", "dumpsys", "notification", "--noredact")


def told(ui, title, picture=None):
    """Wait for a notification. The popup itself is on the screen for a few seconds only, so take its picture at once."""
    for _ in range(180):
        if f"android.title=String ({title})" in notifications(ui).split("mArchive=")[0]:  # the rest is Android's history
            time.sleep(0.7)
            if picture:
                ui.snap(picture)
            return
        time.sleep(0.4)
    raise AssertionError("no notification: " + title)


def button(items, ui, label):
    """Some Android versions write the buttons of a notification in capitals."""
    return ui.match(items, label) or ui.match(items, label.upper())


def shade(ui, title, need="Deny"):
    """Open Android's list of notifications with this one pulled open, as a person does. It has the button [need]."""
    at = None
    for again in range(8):
        if not at:
            if again:
                ui.adb("shell", "cmd", "statusbar", "collapse")
                ui.key("KEYCODE_HOME")
            ui.adb("shell", "cmd", "statusbar", "expand-notifications")
            time.sleep(2)
        items = ui.nodes()
        at = ui.match(items, title)
        if not at:
            # After a cancelled prompt, Android 11 shows this list but takes the page behind it for the front window.
            items = ui.nodes(everything=True)
            at = ui.match(items, title)
        arrows = [ui.area(n) for n in items if n.get("content-desc") == "Expand" and ui.area(n)]
        mine = min(arrows, key=lambda hit: abs(hit[2] - at[2]), default=None) if at else None
        if at and need is None:
            return items
        if at and button(items, ui, need) and not (mine and abs(mine[2] - at[2]) < ui.HEIGHT * 0.05):
            return items
        if mine:
            ui.adb("shell", "input", "tap", str(mine[1]), str(mine[2]))
        time.sleep(1.5)
    raise AssertionError("the popup could not be pulled open")


def press(ui, items, label):
    _, x, y = button(items, ui, label)
    ui.adb("shell", "input", "tap", str(x), str(y))


def until(true, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        if true():
            return True
        time.sleep(0.5)
    return False


def popup(ui, hub, decided):
    """Approve and Deny without opening the app, on real Android."""
    new, edit = "Claude wants to add a file", "Claude wants to edit a file"
    ui.key("KEYCODE_HOME")
    stand_in_commander.propose(hub.changes, "e8", "Notes/backup-times.md", b"# Backup times\n- Photos: every Sunday\nKept for 90 days\n",
                               b"# Backup times\n- Photos: every night\n- Documents: every night\nKept for 90 days\n")
    told(ui, edit, "light-popup")
    items = shade(ui, edit)
    ui.snap("light-popup-open")
    ui.require(all(button(items, ui, text) for text in ("- - Photos: every Sunday", "+ - Photos: every night", "+ - Documents: every night", "Approve")),
               "the popup shows the exact lines with Deny and Approve")
    ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
    shade(ui, edit)
    ui.snap("dark-popup-open")
    ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(2)
    ui.adb("shell", "settings", "put", "system", "font_scale", "2.0"); time.sleep(3)
    shade(ui, edit)
    ui.require(button(ui.nodes(), ui, "Look first"), "large text keeps the buttons, and what no longer fits needs a look")
    ui.snap("light-large-popup-open")
    ui.adb("shell", "settings", "put", "system", "font_scale", "1.0"); time.sleep(3)
    press(ui, shade(ui, edit), "Approve")
    time.sleep(3)
    ui.snap("light-popup-approve")
    for _ in range(3):  # on Android 11 the first Back only closes the keyboard
        if ui.PKG + "/.DecideActivity" in ui.resumed() or "ConfirmDevice" in ui.resumed():
            ui.key("KEYCODE_BACK")
    ui.require((hub.changes / "e8.json").exists(), "without the screen lock the popup approves nothing")
    press(ui, shade(ui, edit), "Approve")
    unlock(ui)
    ui.require(until(lambda: decided("e8", "apply")), "a change is approved from the popup with the screen lock")
    told(ui, "Done", "light-popup-done")
    ui.require(ui.PKG not in ui.resumed(), "the app never opened")

    stand_in_commander.propose(hub.changes, "e9", "Notes/new.md", None, b"hello\n")
    told(ui, new)
    press(ui, shade(ui, new), "Deny")
    time.sleep(3)
    ui.require((hub.changes / "e9.json").exists() and not decided("e9", "discard"),
               "the first Deny cannot sign before the screen lock")
    unlock(ui)
    ui.require(until(lambda: decided("e9", "discard")), "the first Deny takes the screen lock")
    stand_in_commander.propose(hub.changes, "e10", "Notes/new.md", None, b"hello\n")
    told(ui, new)
    time.sleep(6)
    press(ui, shade(ui, new), "Deny")
    ui.require(until(lambda: decided("e10", "discard")), "after that, Deny works with one tap")
    ui.require((hub.changes / "discard-e10").read_text() == "deny key", "it is signed with the key that can only turn down")
    told(ui, "Nothing changed", "light-popup-denied")
    ui.adb("shell", "cmd", "statusbar", "collapse")

    ui.key("KEYCODE_SLEEP")
    time.sleep(10)
    stand_in_commander.propose(hub.changes, "e11", "Notes/hidden-name.md", None, b"hidden words\n")
    told(ui, "Something waits for you")
    ui.require("hidden-name" not in notifications(ui), "a locked phone shows only that something waits")
    ui.key("KEYCODE_WAKEUP")
    ui.snap("light-popup-locked")
    ui.adb("shell", "wm", "dismiss-keyguard")
    unlock(ui)
    told(ui, new, "light-popup-unlocked")
    ui.require("hidden-name.md" in notifications(ui), "unlocking brings the details")
    press(ui, shade(ui, new), "Deny")
    ui.require(until(lambda: decided("e11", "discard")), "it can then be answered")
    ui.adb("shell", "cmd", "statusbar", "collapse")

    stand_in_commander.propose(hub.changes, "e12", "Notes/old.md", b"old\n", None)
    remove = "Claude wants to remove a file"
    told(ui, remove, "light-popup-careful")
    items = shade(ui, remove)
    ui.require(button(items, ui, "Look first") and not button(items, ui, "Approve"), "a removal cannot be approved from the popup")
    ui.snap("light-popup-careful-open")
    press(ui, items, "Look first")
    ui.wait("Allow this removal?")
    ui.tap("Don\u2019t allow")
    ui.wait("Turned down")
    ui.require((hub.changes / "discard-e12").read_text() == "deny key", "the page turns down with one tap as well")


def approvals(ui, hub):
    """The real key storage and the real prompt, which the simulated tests cannot cover."""
    decided = lambda change, how: (hub.changes / f"{how}-{change}").exists()
    ui.tap("Approve changes")
    ui.tap("Set up approvals")
    ui.wait("Android could not make the key.", prefix=True)
    ui.passed("approvals need a screen lock")
    ui.adb("shell", "locksettings", "set-pin", PIN)
    ui.tap("Set up approvals")
    ui.wait("Approval code")
    code = next(m.group() for m in (CODE.fullmatch("-".join(n.get("text", "").split())) for n in ui.nodes()) if m)
    ui.capture("light-approvals")
    for _ in range(60):
        offers = hub.run("offers", )[1]
        if offers:
            break
        time.sleep(1)
    ui.require(offers == "phone: " + code, "the hub shows the same approval code")
    stand_in_commander.propose(hub.changes, "e7", "Notes/backup-times.md", b"# Backup times\n- Photos: every Sunday\nKept for 90 days\n",
                               b"# Backup times\n- Photos: every night\n- Documents: every night\nKept for 90 days\n")
    ui.require(not hub.run("approver", "phone", "AAAAA-AAAAA-AAAAA-AAAAA-AAAAA")[0], "a wrong approval code is refused")
    ok, key = hub.run("approver", "phone", code)
    ui.require(ok and key.startswith("3059"), "the right approval code is confirmed")
    (hub.changes / "key").write_text(key)
    ui.key("KEYCODE_HOME")
    told(ui, "Claude wants to edit a file")
    press(ui, shade(ui, "Claude wants to edit a file"), "Claude wants to edit a file")
    ui.wait("Allow this edit?")
    ui.passed("the notification opens the change")
    ui.capture("light-change", 2)
    ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
    ui.capture("dark-change", 2)
    ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)
    ui.wait("Allow this edit?")
    ui.tap("Approve")
    time.sleep(3)
    ui.require(not ui.match(ui.nodes(), "Approve"), "Android asks for the screen lock")
    for _ in range(3):  # on Android 11 the first Back only closes the keyboard
        ui.key("KEYCODE_BACK")
        if ui.match(ui.nodes(), "Approve"):
            break
    ui.require(ui.match(ui.nodes(), "Approve") and (hub.changes / "e7.json").exists(), "without the screen lock nothing is approved")
    ui.tap("Approve")
    unlock(ui)
    ui.wait("Done")
    ui.require(decided("e7", "apply"), "a change approved with the screen lock is accepted")
    ui.capture("light-change-done")
    ui.tap("Back to Access")
    ui.wait("You approved backup-times.md at ", prefix=True)
    ui.passed("the Access page says what was approved")
    merge_check.check(ui, hub, unlock)
    # The popup test must be the first denial: it proves the real screen-lock prompt
    # and then sets up the deny-only key that the later web and command tests use.
    popup(ui, hub, decided)
    ui.capture("light-change-refused")
    ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
    ui.require(ui.match(ui.nodes(), "Turned down"), "the result stays when Android redraws the page")
    ui.capture("dark-change-refused")
    ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)
    ui.tap("Back to Access")
    ui.wait("You turned down old.md at ", prefix=True)
    ui.capture("light-last-decision")
    web_check.check(ui, hub, unlock)
    command_check.check(ui, hub, sys.modules[__name__])
    stand_in_commander.propose(hub.changes, "e13", "Notes/new.md", None, b"hello\n")
    ui.wait("A change waits", seconds=60)
    ui.capture("light-change-waits")
    ui.tap("Approve changes")
    ui.capture("light-approvals-on")
    ui.go("Back")
    ui.adb("shell", "locksettings", "clear", "--old", PIN)
    ui.tap("Look at it")
    ui.wait("Allow this new file?")
    ui.tap("Approve")
    ui.wait("Set up approvals again")
    ui.require((hub.changes / "e13.json").exists(), "removing the screen lock ends the key")
    (hub.changes / "e13.json").unlink()
    hub.run("no-approver", "phone")
    ui.tap("Back to Access")
    ui.wait("Connected", seconds=60)


def service_running(ui):
    return "RemoteAccessService" in ui.adb("shell", "dumpsys", "activity", "services", ui.PKG)


def check(ui, program):
    hub, other = Hub(program), None
    try:
        ui.adb("reverse", "tcp:8455", "tcp:8455")
        hub.start()
        ui.require(not service_running(ui), "remote access is off before pairing")
        type_code(ui, hub.run("code")[1])
        ui.hide_keyboard()
        ui.tap("Pair with this hub")
        ui.wait("Off")
        ui.require(not service_running(ui) and hub.run("waiting")[1] == "", "pairing alone starts nothing")
        ui.go("Settings"); ui.tap("Screenshots"); ui.tap("Always allow"); ui.go("Back")  # so the pictures below can be checked
        ui.go("Access"); ui.tap("Battery")
        ui.capture("light-off")
        turn_on(ui)
        ui.wait("Compare codes")
        ui.capture("light-waiting")
        shown = [CODE.fullmatch("-".join(n.get("text", "").split())) for n in ui.nodes()]
        code = next(m.group() for m in shown if m)
        ui.require(hub.run("waiting")[1] == code, "the hub shows the same check code as the phone")
        ui.require(not hub.run("read", "phone", "battery")[0], "an unapproved phone cannot be read")
        ui.require(not hub.run("allow", "AAAAA-AAAAA-AAAAA-AAAAA-AAAAA", "phone")[0], "a wrong check code is refused")
        ui.require(hub.run("allow", code, "phone")[0], "the right check code is approved")
        time.sleep(7)
        ui.wait("Connected")
        ok, text = hub.run("read", "phone", "battery")
        ui.require(ok and re.match(r"\d+% · ", text), "the hub reads the battery")
        ok, text = hub.run("read", "phone", "storage")
        ui.require(not ok and "refused" in text, "a detail the owner did not allow is refused")
        ok, text = hub.mesh("phone_read", phone="phone", read="battery")
        ui.require(ok and "%" in text, "the Mesh tool reads the battery")
        ui.wait("Your hub can read one thing. The last was battery, at ", prefix=True)
        ui.passed("the app shows the last read")
        ui.tap("Storage space")
        ok, text = hub.run("read", "phone", "storage")
        ui.require(ok and "available of" in text, "a detail can be allowed while remote access is on")
        ui.tap("Storage space")
        ok, text = hub.run("read", "phone", "storage")
        ui.require(not ok and "refused" in text, "taking it back counts at once")
        ui.capture("light-connected")
        ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
        ui.capture("dark-connected")
        ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)
        approvals(ui, hub)
        blocked(ui, hub)

        ui.key("KEYCODE_HOME")
        ui.require(hub.run("read", "phone", "battery")[0], "it works while the app is in the background")
        ui.adb("shell", "dumpsys", "battery", "unplug")
        ui.key("KEYCODE_SLEEP")
        ui.adb("shell", "dumpsys", "deviceidle", "force-idle")
        time.sleep(50)
        ok, text = hub.run("read", "phone", "battery")
        ui.adb("shell", "dumpsys", "deviceidle", "unforce")
        ui.adb("shell", "dumpsys", "battery", "reset")
        ui.key("KEYCODE_WAKEUP")
        ui.adb("shell", "wm", "dismiss-keyguard")
        ui.require(ok, "it works while Android is saving power with the screen off")

        ui.adb("shell", "cmd", "statusbar", "expand-notifications")
        time.sleep(2)
        off = ui.match(ui.nodes(), "Turn off remote access")
        if not off:
            title = ui.match(ui.nodes(), "Remote access is on")
            ui.adb("shell", "input", "swipe", str(title[1]), str(title[2]), str(title[1]), str(title[2] + 500), "400")
            time.sleep(1)
            off = ui.match(ui.nodes(), "Turn off remote access")
        (ui.OUT / "notification.png").write_bytes(ui.adb("exec-out", "screencap", "-p", binary=True))
        ui.adb("shell", "input", "tap", str(off[1]), str(off[2]))
        time.sleep(2)
        ui.adb("shell", "cmd", "statusbar", "collapse")
        ui.require(not service_running(ui), "the notification turns it off")
        ok, text = hub.run("read", "phone", "battery")
        ui.require(not ok and "not connected" in text, "nothing can be read once it is off")

        ui.start()
        turn_on(ui)
        time.sleep(3)
        ui.wait("Connected")
        hub.run("remove", "phone")
        ui.require(not hub.run("read", "phone", "battery")[0], "a removed phone cannot be read")
        hub.stop()
        other = Hub(program)
        other.start()
        ui.wait("Remote access turned itself off because the hub could not prove it is yours.", seconds=90)
        ui.capture("light-wrong-hub")
        ui.require(not service_running(ui) and other.run("waiting")[1] == "", "a different hub is refused and ends remote access")
        ui.go("Settings"); ui.tap("Your hub")
        ui.capture("light-hub")
        ui.tap("Unpair this hub")
        ui.tap("Unpair and delete the key")
        ui.wait("Not paired")
        ui.go("Access")
        ui.wait("Pair your hub")
        ui.go("Settings"); ui.tap("Screenshots"); ui.tap("Block"); ui.go("Back")
        ui.passed("unpairing returns to the start")
        ui.require(not re.search(r"\d+%", hub.log.read_text()), "the hub's log holds no readings")
    finally:
        ui.adb("reverse", "--remove", "tcp:8455", ok=False)
        hub.delete()
        if other:
            other.delete()
