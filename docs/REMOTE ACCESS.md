# Remote access

**Internal revision:** rev.2
**Document edition:** 1.0.0
**Last edited:** 2026-12-24T13:30:35+00:00
**Status:** Development candidate; no release. Read-only.

Remote access lets the owner's own tools read chosen details from the phone: battery, storage space, device details and background limits. It cannot change anything, open files, see the screen or use other apps.

```
phone  ── calls over the private network ──>  hub  <── local socket ──  GoreeCloud Mesh tool
```

The phone always calls the hub. Nothing listens on the phone, and the hub cannot reach it when remote access is off.

## Set it up

Build the hub with Go 1.24 or later: `go build -C hub -trimpath -o mc-hub .` It uses only Go's standard library.

1. On the hub computer, make a folder only you can open, then make the hub for its private address:
   `mkdir -m 700 ~/.mc-hub && mc-hub create ~/.mc-hub 100.64.0.1:8455`
2. Run it with `mc-hub serve ~/.mc-hub`. Allow the port only from your private network.
3. Show the pairing code with `mc-hub code ~/.mc-hub`. Copy it on the phone. In the app, open **Access** and tap **Paste and pair**. The code holds no secret: it is the hub's address and public certificate.
4. Switch on what the hub may read, choose how long it stays on, and tap **Turn on**.
5. On the hub, `mc-hub waiting ~/.mc-hub` shows a check code. If it matches the one on the phone, approve it: `mc-hub allow ~/.mc-hub CHECK-CODE my-phone`.
6. Read something: `mc-hub read ~/.mc-hub my-phone battery`.

`mc-hub remove ~/.mc-hub my-phone` ends the approval at once. **Unpair** in the app deletes the phone's key.

## What protects it

- **Off by default.** Pairing starts nothing, and nothing is allowed until the owner ticks it. Only the button in the app turns it on. It does not start with the phone and Android does not restart it.
- **Always visible.** A notification with **Turn off remote access** stays while it is on. Without permission to show it, remote access refuses to start.
- **Ends by itself** after one hour unless the owner chooses **Until I turn it off**. Time asleep counts.
- **Both sides prove who they are.** The connection is standard TLS 1.3 with a certificate on each side. The app trusts only the paired hub's certificate, never the ones built into Android, and turns itself off if another hub answers. The phone's private key is made in Android's key storage and cannot be exported.
- **Yours to change at any time.** What the hub may read and how long access lasts can be changed while it is on. A change counts at once. Nothing the hub sends can change either.
- **Checked every time.** The hub checks the approval on every request. The phone checks the owner's choices before each read and again before sending. Each question has a random number, takes one answer, and only from the phone it was sent to.
- **Little is kept.** The hub's log has the phone's name, what was asked and whether it worked, never the reading. Text from a phone is limited in size and stripped of control characters.
- The hub runs only as a normal user, on a private address, from a folder only that user can open.

## Mesh

`mc-hub mcp ~/.mc-hub` is a Mesh service with two read-only tools, `phone_list` and `phone_read`. The Mesh owner must review and pin them before anyone can use them. Mesh has no way to approve actions yet, so this app offers none.

## When the hub cannot be reached

The app names what it knows:

- **Blocked by Android:** Android does not let this app use the network, so no private network setting can help. On LineageOS, open the app's info, then **Mobile data & Wi-Fi**, and turn on **Allow network access**. The app reconnects by itself. It learns this through Android's `ACCESS_NETWORK_STATE` permission, which is granted without asking and is used for nothing else.
- **Can't reach your hub:** check that the private network is on and that its rules let the phone reach the hub's port.

## Not finished

- **A real phone has not connected yet.** Android 11 and 16 emulators pass every step with a real hub, including with the screen off and power saving on. On an Android 17 phone, pairing, turning on and unpairing work, but the connection still needs a private network that allows it.
- **Android 17 blocks two shortcuts.** An app cannot reach an address straight on Wi-Fi without a further permission, which this app does not request, and it cannot use a USB bridge. A private network app such as NetBird is [not part of that block](https://developer.android.com/privacy-and-security/local-network-definition). Its own rules must also let the phone reach the hub's port.
- **Identity.** GoreeCloud Identity is not running yet, so the owner compares check codes and the hub keeps its own list of phones. When Identity is live, it should issue and withdraw phone keys, and this list should go.
- **Actions**, such as ringing the phone or changing a setting, wait for approvals in Mesh.
- The hub's certificate lasts three years. After that, or if the hub's folder is lost, every phone must pair again. There is no renewal yet.
- Battery use has not been measured. The phone keeps one quiet connection open and renews it every 40 seconds.
- Some phone makers stop background apps. Remote access then stays off until the owner turns it on again.
