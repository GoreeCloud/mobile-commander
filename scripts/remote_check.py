"""Pair the app with a real hub and check what remote access can and cannot do.

Used by the emulator check. `ui` supplies the screen helpers for one device. The hub is a
throwaway one on this computer, reached through adb, and is deleted afterwards.
"""
import json, os, pathlib, re, shutil, subprocess, sys, tempfile, time

import stand_in_commander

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
        conf.write_text(json.dumps({"command": [sys.executable, str(pathlib.Path(stand_in_commander.__file__).resolve()), str(self.changes)]}))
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
    for _ in range(90):
        if "A change waits" in ui.adb("shell", "dumpsys", "notification", "--noredact"):
            break
        time.sleep(1)
    notes = ui.adb("shell", "dumpsys", "notification", "--noredact")
    ui.require("A change waits" in notes and "backup-times" not in notes, "the notification says that something waits, not what")
    ui.adb("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(2)
    note = ui.match(ui.nodes(), "A change waits")
    ui.adb("shell", "input", "tap", str(note[1]), str(note[2]))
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
    stand_in_commander.propose(hub.changes, "e8", "Notes/new.md", None, b"hello\n")
    ui.tap("Back to Access")
    ui.wait("You approved backup-times.md at ", prefix=True)
    ui.passed("the Access page says what was approved")
    ui.wait("A change waits", seconds=60)
    ui.capture("light-change-waits")
    ui.tap("Look at it")
    ui.wait("Allow this new file?")
    ui.tap("Don\u2019t allow")
    unlock(ui)
    ui.wait("Turned down")
    ui.require(decided("e8", "discard") and not decided("e8", "apply"), "a change can be turned down")
    ui.capture("light-change-refused")
    ui.adb("shell", "cmd", "uimode", "night", "yes"); time.sleep(3)
    ui.require(ui.match(ui.nodes(), "Turned down"), "the result stays when Android redraws the page")
    ui.capture("dark-change-refused")
    ui.adb("shell", "cmd", "uimode", "night", "no"); time.sleep(3)
    stand_in_commander.propose(hub.changes, "e9", "Notes/new.md", None, b"hello\n")
    ui.tap("Back to Access")
    ui.wait("You turned down new.md at ", prefix=True)
    ui.capture("light-last-decision")
    ui.wait("A change waits", seconds=60)
    ui.adb("shell", "locksettings", "clear", "--old", PIN)
    ui.tap("Look at it")
    ui.wait("Allow this new file?")
    ui.tap("Approve")
    ui.wait("Set up approvals again")
    ui.require((hub.changes / "e9.json").exists(), "removing the screen lock ends the key")
    (hub.changes / "e9.json").unlink()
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
