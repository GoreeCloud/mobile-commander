"""Install the debug app on a throwaway emulator and use it like a person would.

Runs only on a GitHub-hosted runner. Not phone, TalkBack or battery evidence.
"""
import hashlib, json, os, pathlib, re, struct, subprocess, sys, time
import xml.etree.ElementTree as ET

import remote_check

PKG = "com.goreecloud.mobilecommander"
SERIAL = "emulator-5556"
ADB = [os.environ["ANDROID_HOME"] + "/platform-tools/adb", "-s", SERIAL]
OUT = pathlib.Path(os.environ["RUNNER_TEMP"]) / "commander-emulator"
APK = pathlib.Path("app/build/outputs/apk/debug/app-debug.apk")
FILE, FILE_BODY = "commander-check.txt", b"synthetic check file\n"
HUB = pathlib.Path(os.environ["RUNNER_TEMP"]) / "mc-hub"
checks = []
viewed = {}  # everything the last search saw, to explain a failure


def adb(*args, binary=False, ok=True):
    result = subprocess.run(ADB + list(args), capture_output=True, timeout=90)
    if ok and result.returncode:
        raise RuntimeError(f"adb {args[:3]}: {result.stderr.decode()[-300:]}")
    return result.stdout if binary else result.stdout.decode(errors="replace").replace("\r", "")


def passed(name):
    checks.append(name)
    print("PASS", name, flush=True)


def require(value, name):
    if not value:
        raise AssertionError(name)
    passed(name)


def nodes(everything=False):
    """What the front window describes, or with `everything` what all windows describe."""
    for _ in range(8):
        adb("shell", "rm", "-f", "/sdcard/ui.xml")
        adb("shell", "uiautomator", "dump", *(["--windows"] if everything else []), "/sdcard/ui.xml", ok=False)
        raw = adb("exec-out", "cat", "/sdcard/ui.xml", binary=True, ok=False)
        if raw.startswith(b"<?xml"):
            return list(ET.fromstring(raw).iter("node"))
        time.sleep(1)
    raise RuntimeError("no readable screen")


def area(node):
    """The node and the middle of the part that can be seen, or None."""
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node.get("bounds")))
    return (node, (x1 + x2) // 2, (y1 + y2) // 2) if x2 > x1 and y2 > y1 else None


def match(items, text, prefix=False):
    for node in items:
        for value in (node.get("text", ""), node.get("content-desc", "")):
            if value == text or (prefix and value.startswith(text)):
                if hit := area(node):
                    return hit
    return None


def swipe(up):
    top, bottom = int(HEIGHT * 0.30), int(HEIGHT * 0.70)
    start, stop = (bottom, top) if up else (top, bottom)
    adb("shell", "input", "swipe", str(WIDTH // 2), str(start), str(WIDTH // 2), str(stop), "500")
    time.sleep(0.6)


def find(text, prefix=False, required=True, seconds=0):
    """Scroll down, then back up, until the text is comfortably on screen. Repeat for that many seconds."""
    end = time.time() + seconds
    while time.time() < end:
        hit = find(text, prefix, required=False)
        if hit:
            return hit
    viewed.clear()
    for up in (True, False):
        last = None
        for _ in range(30):
            items = nodes()
            hit = match(items, text, prefix)
            if hit and HEIGHT * 0.06 < hit[2] < HEIGHT * 0.86:
                return hit
            seen = [(n.get("text"), n.get("bounds")) for n in items]
            viewed.update(dict.fromkeys(n.get("text") for n in items if n.get("text")))
            if seen == last:
                break
            last = seen
            swipe(up)
    if required:
        raise AssertionError(f"not on screen: {text}")
    return None


def tap(text, prefix=False):
    _, x, y = find(text, prefix)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1)


def go(*places):
    """Use the floating bar or a Back arrow. Both stay in one spot, so there is no need to scroll.

    On Android 11 the screen reader tool leaves out the bottom strip of a full-height screen, and with it
    the labels of the bar. The upper part of each button is still there, so tap that instead.
    """
    for place in places:
        items = nodes()
        parent = {child: node for node in items for child in node}
        hits = []
        for node in items:
            if place in (node.get("text"), node.get("content-desc")):
                while node is not None and not (hit := area(node)):
                    node = parent.get(node)
                if node is not None:
                    hits.append(hit)
        if not hits:
            raise AssertionError(f"not on screen: {place}")
        _, x, y = max(hits, key=lambda hit: hit[2]) if place != "Back" else hits[0]
        adb("shell", "input", "tap", str(x), str(y))
        time.sleep(1)


def snap(name):
    """One picture of the screen exactly as it is."""
    (OUT / f"screen-{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def wait(text, seconds=25, prefix=False):
    end = time.time() + seconds
    while time.time() < end:
        if match(nodes(), text, prefix):
            return
        time.sleep(1)
    raise AssertionError(f"did not appear: {text}")


def absent(*texts):
    return all(find(text, required=False) is None for text in texts)


def start():
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
    time.sleep(2)


def key(code):
    adb("shell", "input", "keyevent", code)
    time.sleep(2)


def visible_share():
    """Share of the middle of a normal screenshot that is not black. Android 11 refuses a protected one."""
    raw = adb("exec-out", "screencap", binary=True, ok=False)
    if len(raw) < 1000:
        return 0.0
    width, height = struct.unpack("<II", raw[:8])
    pixels = raw[len(raw) - width * height * 4:]
    lit = total = 0
    for y in range(int(height * 0.15), int(height * 0.85), 9):
        for x in range(0, width, 9):
            at = (y * width + x) * 4
            total += 1
            lit += max(pixels[at:at + 3]) > 24
    return lit / total


def capture(name, pages=1):
    """Pictures of one screen for a visual check, from the top down."""
    for _ in range(4):
        swipe(up=False)
    for page in range(1, pages + 1):
        if page > 1:
            swipe(up=True)
        snap(f"{name}-{page}" if pages > 1 else name)


def tour(look, pages=1):
    """A picture of every main screen, for comparing with the approved drawings."""
    go("Access"); capture(f"{look}-access", pages)
    go("Inspect"); capture(f"{look}-inspect", pages)
    read("Battery", "Storage space", "Device details")
    snap(f"{look}-results")
    tap("Clear now")
    go("Settings"); capture(f"{look}-settings", pages)
    for row, name in (("Screenshots", "screenshots"), ("Your hub", "hub"), ("Report a problem", "report")):
        if name == "hub" and not match(nodes(), "Paired"):
            continue
        tap(row)
        capture(f"{look}-{name}", pages)
        for _ in range(4 if pages > 1 else 0):
            swipe(up=False)
        go("Back")


def read(*names):
    go("Inspect")
    for name in names:
        tap(name)
    tap("Read ", prefix=True)
    wait("Results clear in")


def run():
    digest = hashlib.sha256(APK.read_bytes()).hexdigest()
    adb("install", str(APK))
    path = adb("shell", "pm", "path", PKG).strip().removeprefix("package:")
    require(adb("shell", "sha256sum", path).split()[0] == digest, "installed app is the built app")
    local = OUT / FILE
    local.write_bytes(FILE_BODY)
    adb("push", str(local), f"/sdcard/Download/{FILE}")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d", f"file:///sdcard/Download/{FILE}", ok=False)

    start()
    wait("Your phone answers")
    passed("first start opens setup")
    require(absent("Turn on", "Inspect"), "setup offers no access")
    require(visible_share() < 0.01, "screenshots of the app are blocked")
    tap("Continue")
    key("KEYCODE_BACK")
    require(match(nodes(), "Your phone answers"), "Back returns to the previous setup step")
    tap("Continue"); tap("Continue"); tap("Start")
    wait("Pair your hub")
    passed("setup finishes")
    remote_check.check(sys.modules[__name__], str(HUB))

    go("Settings"); tap("Screenshots")
    tap("Allow until I leave")
    require(visible_share() > 0.5, "screenshots work while temporarily allowed")
    key("KEYCODE_HOME")
    start()
    require(visible_share() < 0.01, "a temporary choice ends on leaving")
    tap("Always allow")
    require(visible_share() > 0.5, "screenshots work once always allowed")
    go("Back")
    tap("Setup guide and tips")
    for step, button in ((1, "Continue"), (2, "Continue"), (3, "Start")):
        capture(f"light-setup-{step}")
        tap(button)
    tour("light")

    read("Battery", "Storage space", "Device details", "Background limits")
    require(find("Processors"), "device details are read")
    require(find("Notifications allowed for this app"), "background limits are read")
    key("KEYCODE_HOME")
    require(visible_share() > 0.01, "other screens can still be captured")
    start()
    require(absent("Results clear in", "Read again"), "leaving the app ends access")

    read("Battery")
    go("Settings", "Inspect")
    require(absent("Results clear in", "Read again"), "opening another screen ends access")
    read("Battery")
    time.sleep(62)
    find("60 seconds passed. Results cleared.")
    require(absent("Results clear in", "Read again"), "access expires by itself")

    read("Battery")
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    resize(landscape=True)
    require(absent("Results clear in", "Read again"), "turning the phone ends access")
    resize(landscape=False)

    go("Inspect")
    tap("Check a file’s name, size and type")
    tap("Choose a file")
    require(PKG not in resumed(), "Android's own file picker opens")
    key("KEYCODE_BACK")
    if PKG not in resumed():
        key("KEYCODE_BACK")
    find("Choose a file")
    require(absent("Chosen file"), "cancelling the picker selects nothing")
    tap("Choose a file")
    pick_file()
    wait(FILE)
    find("text/plain")
    require(find(f"{len(FILE_BODY)} B", prefix=True), "chosen file shows its name, type and size")
    snap("light-file")
    go("Back")
    tap("Check a file’s name, size and type")
    require(absent("Chosen file", FILE), "leaving the screen forgets the file")
    go("Back")

    go("Settings"); tap("Report a problem")
    tap("Summary")
    adb("shell", "input", "text", "Synthetic")
    hide_keyboard()
    tap("What happened?")
    adb("shell", "input", "text", "Check")
    hide_keyboard()
    find("Mobile Commander problem report", prefix=True)
    tap("Share report")
    time.sleep(2)
    require(re.search("chooser|resolver", resumed(), re.I), "sharing opens Android's share menu")
    key("KEYCODE_BACK")
    find("Android’s share menu opened.", prefix=True)
    passed("the app does not claim a report was sent")

    adb("shell", "am", "force-stop", PKG)
    start()
    require(visible_share() > 0.5, "the screenshot choice is remembered")
    require(match(nodes(), "Your phone answers") is None, "setup is remembered after a restart")
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(3)
    tour("dark")
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "settings", "put", "system", "font_scale", "2.0")
    start()
    tour("dark-large", pages=2)
    go("Settings")
    for text in ("Screenshots", "Report a problem", "Project page"):
        find(text)
    go("Inspect")
    find("Check a file’s name, size and type")
    passed("everything stays reachable at double text size in dark mode")
    go("Settings"); tap("Screenshots")
    tap("Block")
    require(visible_share() < 0.01, "choosing Block blocks screenshots again")
    adb("shell", "settings", "put", "system", "font_scale", "1.0")

    key("KEYCODE_HOME")
    for _ in range(5):
        adb("shell", "input", "swipe", str(WIDTH // 2), str(int(HEIGHT * 0.62)), str(WIDTH // 2), str(int(HEIGHT * 0.12)), "200")
        time.sleep(3)
        in_drawer = match(nodes(), "Mobile Commander")
        if in_drawer:
            break
    require(in_drawer, "the app drawer lists the app")
    (OUT / "launcher.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    log = adb("logcat", "-d", "-b", "crash")
    require(PKG not in log, "no crash")
    return digest


def resumed():
    lines = adb("shell", "dumpsys", "activity", "activities").splitlines()
    return " ".join(l for l in lines if "ResumedActivity" in l)


def resize(landscape):
    global WIDTH, HEIGHT
    adb("shell", "settings", "put", "system", "user_rotation", "1" if landscape else "0")
    time.sleep(4)
    if landscape != (WIDTH > HEIGHT):
        WIDTH, HEIGHT = HEIGHT, WIDTH


def hide_keyboard():
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        key("KEYCODE_BACK")


def touch(x, y, attempt):
    """Android 11's file picker ignores `input tap`, so also send the emulator's own touch, then Enter."""
    if attempt % 3 == 1:
        for button in ("1", "0"):
            adb("emu", "event", "mouse", str(x), str(y), "0", button)
            time.sleep(0.1)
    else:
        adb("shell", "input", "tap", str(x), str(y))
    if attempt % 3 == 2:
        for code in ("KEYCODE_TAB", "KEYCODE_ENTER"):
            adb("shell", "input", "keyevent", code)


def pick_file():
    """Tap the made-up file until the picker has really closed."""
    for attempt in range(9):
        time.sleep(2)
        if PKG in resumed():
            return
        items = nodes()
        for target in (FILE, "Downloads", "Show roots"):
            hit = match(items, target)
            if hit:
                touch(hit[1], hit[2], attempt)
                break
    time.sleep(2)
    if PKG not in resumed():
        raise AssertionError("the picker did not return the file")


if __name__ == "__main__":
    if os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted":
        sys.exit("Refusing to run outside a disposable GitHub-hosted runner.")
    OUT.mkdir(exist_ok=True)
    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        sys.exit("Not an emulator.")
    WIDTH, HEIGHT = map(int, re.findall(r"\d+", adb("shell", "wm", "size").splitlines()[-1]))
    failure = digest = None
    try:
        digest = run()
    except Exception as error:
        failure = f"{type(error).__name__}: {error}"
        (OUT / "failure.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True, ok=False))
        (OUT / "failure.xml").write_bytes(adb("exec-out", "cat", "/sdcard/ui.xml", binary=True, ok=False))
        (OUT / "failure-log.txt").write_text(adb("logcat", "-d", "-t", "400", ok=False))
        print("viewed:", list(viewed))
        print("resumed:", resumed())
        print("screen:", [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")])
    report = {"android_api": int(adb("shell", "getprop", "ro.build.version.sdk")), "apk_sha256": digest,
              "passed": checks, "failure": failure}
    (OUT / "result.json").write_text(json.dumps(report, indent=2))
    print(json.dumps({**report, "passed": len(checks)}))
    sys.exit(1 if failure else 0)
