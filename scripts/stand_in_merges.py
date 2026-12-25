"""Plays gc-merge's approver role for the emulator check, with made-up pull requests.

Usage: stand_in_merges.py FOLDER. It writes the same text to sign as gc-merge 0.1.0. Signatures are
checked by the stand-in for Commander. The real program is tested with the hub in merges_test.go.
"""
import datetime, hashlib, json

import stand_in_commander

HUB = """@@ -20,2 +20,3 @@ type hub struct {
 \tmu      sync.Mutex
 \tchanged chan struct{}
+\tlook    chan struct{}
@@ -28 +29 @@ func newHub() *hub {
-\treturn &hub{changed: make(chan struct{})}
+\treturn &hub{changed: make(chan struct{}), look: make(chan struct{}, 1)}"""


def test(name, required, state, seconds=None):
    return {"name": name, "required": required, "state": state, "seconds": seconds}


def file(path, lines, added, removed, guard=False):
    return {"path": path, "was": None, "kind": "modified", "added": added, "removed": removed, "guard": guard, "lines": lines}


PASSED = [test("android", True, "passed", 480), test("core-policy", True, "passed", 41), test("emulator (30)", False, "passed", 1800)]
PLAIN = [file("hub/hub.go", HUB, 2, 1), file("app/src/main/Approvals.kt", "@@ -1 +1 @@\n-a\n+b", 1, 1), file("hub/hub_test.go", "@@ -0,0 +1 @@\n+a", 1, 0)]
CAREFUL = [file(".github/workflows/emulator.yml", "@@ -3 +3 @@\n-  pull_request:\n+  schedule:", 1, 1, guard=True), file("app/icon.png", None, 0, 0)]


def propose(folder, change, title, files, now=None, problems=()):
    tests, files = (json.dumps(x).encode() for x in ({"tests": PASSED}, {"files": files}))
    digest = lambda data: hashlib.sha256(data).hexdigest()
    asked = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    yes = lambda is_so: "yes" if is_so else "no"
    listed = json.loads(files)["files"]
    statement = (f"GoreeCloud merge approval 1\nchange: {change}\nnonce: {'ab' * 16}\nasked: {asked}\nclient: \"Claude\"\ngrant: \"mobile\"\n"
                 f"repository: \"GoreeCloud/mobile-commander\"\npull: 12\ntitle: {json.dumps(title)}\nhead: {'a' * 40}\nbranch: \"main\"\nmain: {'b' * 40}\n"
                 f"method: merge\npublic: yes\ntests: {digest(tests)}\nfiles: {digest(files)}\n"
                 f"guard: {yes(any(f['guard'] for f in listed))}\nunseen: {yes(any(f['lines'] is None for f in listed))}\n")
    (folder / f"{change}.json").write_text(json.dumps({"statement": statement, "tests": tests.hex(), "files": files.hex(),
        "now": {"ready": not problems, "moved": False, "problems": list(problems), "tests": now or PASSED}}))


def answer(folder, tool, a):
    if tool == "list_proposals":
        return {"device": "Home Server", "proposals": [{"change": p.stem} for p in sorted(folder.glob("m*.json"), reverse=True)]}
    if tool == "read_proposal" and a.get("part") == "now":
        return {"change": a["change"], "part": "now", **json.loads((folder / f"{a['change']}.json").read_text())["now"]}
    said = stand_in_commander.answer(folder, tool, a)
    if tool == "decide_proposal" and a["decision"] == "apply":
        return {"change": a["change"], "state": "merged", "commit": "c" * 40, "as_tested": True}
    return said


if __name__ == "__main__":
    stand_in_commander.serve(answer)
