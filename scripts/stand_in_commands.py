"""Plays gc-run's approver role for the emulator check, with made-up commands that never run.

Usage: stand_in_commands.py FOLDER. It writes the same text to sign as gc-run 0.1.0. Signatures are
checked by the stand-in for Commander. The real program is tested with the hub in commands_test.go.
An approved command "runs" until the check writes how it ended.
"""
import datetime, json

import stand_in_commander


def propose(folder, change, command, title="Send commits to GitHub", can="use the internet and your GitHub sign-in", affects=None, reason="The tests passed.", care=False):
    asked = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    said = lambda text: json.dumps(text, ensure_ascii=False)
    statement = (f"GoreeCloud command approval 1\nchange: {change}\nnonce: {'ab' * 16}\nasked: {asked}\nclient: \"Claude\"\ngrant: \"commander\"\n"
                 f"device: \"Home Server\"\ntitle: {said(title)}\ncommand: {json.dumps(command, ensure_ascii=False, separators=(',', ':'))}\n"
                 f"folder: \"/home/me/commander\"\nplace: \"GoreeCloud / commander\"\ncan: {said(can)}\nundo: \"Commander can\u2019t undo this\"\n"
                 f"affects: {said(affects) if affects else '-'}\nseconds: 600\nreason: {said(reason)}\ncare: {'yes' if care else 'no'}\n")
    (folder / f"{change}.json").write_text(json.dumps({"statement": statement}))


def end(folder, change, state="finished", code=0, seconds=4, ending="", note=None):
    (folder / f"{change}.end").write_text(json.dumps({"state": state, "exit_code": code, "seconds": seconds, "ending": ending, "note": note, "cut": False}))


def answer(folder, tool, a):
    names = lambda pattern: [{"change": p.stem} for p in sorted(folder.glob(pattern), reverse=True)]
    if tool == "list_proposals":
        return {"device": "Home Server", "proposals": names("r*.json"), "running": names("r*.run")}
    waiting, running = folder / f"{a['change']}.json", folder / f"{a['change']}.run"
    if tool == "read_outcome":
        done = folder / f"{a['change']}.end"
        if not done.exists():
            return {"change": a["change"], "state": "running", "exit_code": None, "seconds": None, "note": None, "ending": "", "cut": False}
        running.unlink(missing_ok=True)
        return {"change": a["change"], **json.loads(done.read_text())}
    if running.exists():  # to turn it down now means to stop it
        if tool == "decide_proposal" and a["decision"] != "discard":
            raise ValueError("That request is running, not waiting.")
        waiting.write_text(running.read_text())
        try:
            said = stand_in_commander.answer(folder, tool, a)
        finally:
            waiting.unlink(missing_ok=True)
        if tool == "decide_proposal":
            end(folder, a["change"], "stopped", None, 7, "ready\n")
            return {"change": a["change"], "state": "stopping"}
        return said
    text = waiting.read_text()
    said = stand_in_commander.answer(folder, tool, a)
    if tool == "decide_proposal" and a["decision"] == "apply":
        running.write_text(text)
        return {"change": a["change"], "state": "running"}
    return said


if __name__ == "__main__":
    stand_in_commander.serve(answer)
