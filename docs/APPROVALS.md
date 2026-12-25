# Approving changes on the phone

**Internal revision:** rev.1
**Document edition:** 1.0.0
**Status:** Development candidate; no release

An AI asks for a change to a file on the owner's computer. The change waits. The phone shows exactly what would happen, and it happens only after the owner approves it with a fingerprint or the screen lock.

```
AI ── asks ──> GoreeCloud Commander ── the change waits here
                      ^
                      │ list, read, signed decision
phone ── private network ──> hub
```

[GoreeCloud Commander](https://github.com/GoreeCloud/commander/blob/main/service/README.md#approving-from-your-phone) holds the change, writes the text to sign and checks the signature. The hub only carries messages.

## Set it up

You need a phone that is [paired and approved](REMOTE%20ACCESS.md) and Commander 0.6.0 or later.

1. In the hub's folder, write `commander.json`, readable only by you. It names the program that opens a session with Commander in its approver role:
   `{"command": ["/full/path/gc-commander", "serve", "--policy", "FILE", "--receipts", "FILE", "--changes", "FOLDER", "--as", "approver"]}`
   Restart the hub. Without this file approvals are off.
2. In the app, open **Access**, **Approve changes**, and tap **Set up approvals**. Remote access has to be on.
3. On the hub, `mc-hub offers FOLDER` shows a code. If it matches the phone, run `mc-hub approver FOLDER PHONE CODE`. It prints a key.
4. Add that key to `approvers` in Commander's policy by hand. Both the hub and Commander must know the phone.

`mc-hub no-approver FOLDER PHONE` stops it at once. If the phone is lost, also take its key out of Commander's policy.

## What protects it

- **A key only for decisions.** It is made in Android's key storage, cannot be exported, is separate from the connection's key, and signs once for each fingerprint or screen lock.
- **Only the signed text counts.** Everything about the change on the screen comes from the text that gets signed, except the name of the computer, which the hub passes on. The app refuses a text with any line it does not know.
- **The contents are checked** against the checksums in that text, and the phone makes the difference itself. If they do not match, it says **Don't trust this** and offers no approval.
- **Nothing hides.** Long lines wrap. Characters that cannot be seen or that reorder text are shown by number. A change that is too long, over 1 MiB or 2,000 lines, can only be turned down on the phone.
- **Removing something, or adding a program or a file that is not text, asks twice.**
- **A decision lasts two minutes** and counts for one change. Commander accepts it once.
- **A lost answer is called unsure**, never done, and is not sent again by itself. The Access page repeats what became of the last decision, until the app ends.
- **Notifications say only that something waits**, because they can show on a locked screen. Other apps cannot draw over the request on Android 12 or later.
- Phones that are not approvers cannot see that a change exists.

The hub can hold messages back or show the wrong computer name. It cannot make up an approval or alter a change without the phone noticing.

## Not finished

- **Tried on one phone,** with Android 16: two changes were approved and one was turned down. Emulators with Android 11 and 16 do the same with a PIN on every change to this app.
- Commands are not covered. Commander asks for approval of file changes only.
- The phone must have remote access on to hear about a change.
