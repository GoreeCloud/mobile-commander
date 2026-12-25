"""Plays GoreeCloud Commander's approver role for the emulator check, with made-up files.

Usage: stand_in_commander.py FOLDER. It writes the same text to sign as Commander 0.6.0 and checks
signatures with OpenSSL. The real program is tested with the hub in approvals_test.go.
"""
import datetime, hashlib, json, pathlib, subprocess, sys


def propose(folder, change, path, before, after):
    digest = lambda data: hashlib.sha256(data).hexdigest() if data is not None else "-"
    asked = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    action = "edit" if before is not None else "create"
    statement = (f"GoreeCloud Commander approval 1\nchange: {change}\nnonce: {'ab' * 16}\nasked: {asked}\nclient: \"Claude\"\n"
                 f"grant: \"GoreeCloud\"\naction: {action}\nitem: file\npath: {json.dumps(path)}\nto: -\n"
                 f"before: {digest(before)}\nafter: {digest(after)}\nprogram: no\n")
    (folder / f"{change}.json").write_text(json.dumps({"statement": statement, "before": before and before.hex(), "after": after.hex(), "path": path}))


def answer(folder, tool, a):
    if tool == "list_proposals":
        names = sorted((p.stem for p in folder.glob("e*.json")), key=lambda n: -int(n[1:]))
        return {"device": "Home Server", "proposals": [{"change": n} for n in names]}
    record = json.loads((folder / f"{a['change']}.json").read_text())
    if tool == "read_proposal" and "part" not in a:
        return {"change": a["change"], "statement": record["statement"]}
    if tool == "read_proposal":
        data = record[a["part"]]
        return {"size": len(data) // 2, "offset": a["offset"], "hex": data[2 * a["offset"]:], "next_offset": None}
    signed = f"{record['statement']}decision: {a['decision']}\nuntil: {a['until']}\n".encode()
    (folder / "signature").write_bytes(bytes.fromhex(a["signature"]))
    (folder / "key.der").write_bytes(bytes.fromhex((folder / "key").read_text().strip()))
    good = subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", folder / "key.der", "-signature", folder / "signature"],
                          input=signed, capture_output=True).returncode == 0
    left = datetime.datetime.strptime(a["until"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=datetime.timezone.utc) - datetime.datetime.now(datetime.timezone.utc)
    if not good or not 0 < left.total_seconds() <= 300:
        raise ValueError("The signature does not match.")
    (folder / f"{a['change']}.json").rename(folder / f"{a['decision']}-{a['change']}")
    return {"change": a["change"], "state": "applied"}


if __name__ == "__main__":
    folder = pathlib.Path(sys.argv[1])
    for line in sys.stdin:
        q = json.loads(line)
        try:
            value, bad = answer(folder, q["params"]["name"], q["params"]["arguments"]), False
        except (ValueError, OSError) as e:
            value, bad = {"error": "denied", "message": str(e)}, True
        print(json.dumps({"jsonrpc": "2.0", "id": q["id"], "result": {"isError": bad, "content": [{"type": "text", "text": json.dumps(value)}]}}), flush=True)
