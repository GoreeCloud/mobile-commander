"""Plays gc-web's approver role for the emulator check, with a made-up domain and website.

Usage: stand_in_web.py FOLDER. It writes the same text to sign as gc-web 0.1.0. Signatures are
checked by the stand-in for Commander. The real program is tested with the hub in web_test.go.
"""
import datetime, json

import stand_in_commander


def keep(folder, change, first, facts, now=None):
    asked = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    statement = f"{first}\nchange: {change}\nnonce: {'ab' * 16}\nasked: {asked}\nclient: \"Claude\"\ngrant: \"home\"\n" + "".join(f"{k}: {v}\n" for k, v in facts)
    (folder / f"{change}.json").write_text(json.dumps({"statement": statement, "now": now or {"ready": True, "moved": False, "problems": []}}))


def record(folder, change, action, kind, name, before, after, careful="-", ttl=600, priority="-", now=None):
    side = lambda key, value: [(key, "-" if value is None else json.dumps(value)), (f"{key}-ttl", "-" if value is None else ttl), (f"{key}-priority", "-" if value is None else priority)]
    keep(folder, change, "GoreeCloud domain approval 1", [("domain", '"example.com"'), ("action", action), ("type", kind), ("name", json.dumps(name)),
         *side("before", before), *side("after", after), ("records", 51), ("near", "0" * 64), ("careful", careful)], now)


def version(folder, change):
    name = lambda letter: "-".join(letter * n for n in (8, 4, 4, 4, 12))
    keep(folder, change, "GoreeCloud website approval 1", [("site", '"garden"'), ("addresses", '["garden.pages.dev","www.example.com"]'),
         ("live", name("a")), ("live-made", "2026-11-14T23:33:01Z"), ("live-title", '"Shorter start page"'), ("live-commit", "a" * 40),
         ("back", name("b")), ("back-made", "2026-11-02T08:15:00Z"), ("back-title", '"Add the page about photos"'), ("back-commit", "b" * 40),
         ("look", '"https://bbbbbbbb.garden.pages.dev"')])


def answer(folder, tool, a):
    if tool == "list_proposals":
        return {"device": "VPS Ecosystem", "proposals": [{"change": p.stem} for p in sorted(folder.glob("w*.json"), reverse=True)]}
    if tool == "read_proposal" and a.get("part") == "now":
        return {"change": a["change"], "part": "now", **json.loads((folder / f"{a['change']}.json").read_text())["now"]}
    said = stand_in_commander.answer(folder, tool, a)
    if tool == "decide_proposal":
        return {"change": a["change"], "state": "done", "checked": True} if a["decision"] == "apply" else {"change": a["change"], "state": "discarded"}
    return said


if __name__ == "__main__":
    stand_in_commander.serve(answer)
