# Implemented features

**Internal revision:** rev.19
**Document edition:** 1.0.0
**Last edited:** 2026-12-25T02:09:31+00:00
**Status:** Development candidate; no release

Development candidate: pure local diagnostic policy for three enumerated read-only capabilities; immutable grant scope, explicit device/principal binding, half-open expiry interval, revocation and local stop. Local deterministic JVM tests cover positive and denial cases. The pure core itself performs no diagnostic collection, network, authentication, grant storage, replay defense or live integration. No release or physical-device evidence. Maintain exact revision, platform, test and deployment evidence when available. Stable Release Readiness: not assessable.

Native candidate 0.1.0-dev.1: local Compose UI, explicit capability selection, 60-second in-memory session, stop and clear, onStop revocation, real Android API collectors. Local debug compilation, 27 policy and 5 consent tests, lint and packaged-manifest checks pass. The APK is debug-signed, no Internet permission or service/receiver, no device runtime test. No remote access, identity enrollment, gateway or live MIPS qualification.

Consent hardening increment: local elapsed-time grants, clock regression refusal, post-collection revalidation, pause/focus-loss revocation and secure-window flag. Local 27 core and 12 Android JVM cases passed; assembled debug APK and zero lint issues. Package 0.1.0-dev.1 (unreleased), 32906873 bytes, SHA-256 b19e6565622eaa805f07b24dfa2cee6a78a06e64a5a0ca43c8ed5ef631a161b0; APK v2 signature verified, no Internet permission, service or receiver, one launcher activity and non-exported startup provider. Android runtime and secure-window behavior require device qualification. No remote capabilities or live integration.

Native setup and contextual guidance source: three continuous steps, progress, back/next/finish, recovery of incomplete setup, support replay, tips for selecting/approving/reading/stopping, and dismissal/replay. Only a bounded integer and Boolean are saved to private local preferences. Consent and results remain transient. Tests cover initial and malformed state, navigation boundaries, returning users, tip replay and absence of diagnostic authorization from setup. Actual first-run, process interruption, returning user, TalkBack, screen size and rendered visual behavior remain to be tested.

Final local verification: 27 core cases and 18 Android JVM cases (6 guidance + 12 consent) passed with zero skipped/failed cases, zero lint findings and debug APK assembly succeeded. Debug APK v2 signature verified; SHA-256 1c548eeff9236b01471d07a8a873bc3fed63a1da19022bd3455610db391b1984, 33416381 bytes. No Android runtime test or release. AGP 9.2.0 SDK 37.1 compatibility warning remains; no suppression. Rollback by reviewed revert on the feature branch.

Local-only file metadata source and JVM qualification: one explicitly selected content URI, no persistent grant requested, no file-content reads or writes. Disable clears app-held selection and results; ordinary pause/focus loss clears state except while awaiting the picker. Provider interactions and actual lifecycle transitions remain to be tested on Android. Added device manufacturer/model to the existing locally approved device info collector. Local verification: 27 core policy and 25 Android JVM tests passed (7 file-access cases); assembleDebug and lintDebug passed, zero lint findings. Debug APK signature verified; SHA-256 5da2d6688f0710de610403f2f4a590db4466dfab54ba68fbfa6f2df0b29bb6cd, 33421465 bytes. No device/runtime qualification. SDK compatibility warning remains. No network, file-content transfer or remote command execution.

Local diagnostic countdown and progress indicator added; owner stop, pause, expiry and clock regression continue to clear approval. File metadata cancellation is requested through Android CancellationSignal and stale results remain discarded. Cancellation effectiveness and display behavior still need Android runtime tests. Local verification: 27 core policy and 27 Android JVM cases (14 consent, 7 file-access, 6 guidance) passed; zero lint findings; debug APK assembly and v2 signature verification passed. SHA-256 9f97cedfc4a8ed224f87ea5b89914a523a63627c064bad101aac7724a7fe8d1d, 33421749 bytes. SDK 37.1 compatibility warning remains. No runtime/device qualification.

Local device-information scope now includes memory availability and app-visible processor count, with validated capacity and unknown-data fallback. Added a stop-all-inspections control that clears the diagnostic grant and file inspection state. Local only; runtime and accessibility verification remain outstanding.

Final local verification: 27 core policy, 31 Android JVM and 11 report-verifier fixtures passed (69 total), all 52 actionable tasks executed, zero lint findings, APK v2 signature verified. Debug APK 32990969 bytes; SHA-256 1f24d866dd848d8cf4305b08c9d0f7a3ff37b2fced2b90f74de3a78e6eba5de3. No runtime qualification. GC UI theme source drift observed against protected upstream 11b3904c1b1bb9c0cd6f4cc292e30a7d6b349c68; update remains a separate qualified change.

## Since 0.1.0-dev.2

- **Support and problem reports:** version display, project link, and an owner-written report with a full preview and explicit sharing. Security weaknesses have their own link to GitHub's private report form.
- **Backup exclusions:** all nine Android storage domains are excluded from cloud backup and device transfer.
- **Tested on simulated Android 11, 16 and 17:** setup never grants access; approval, results and file inspection end on stop, pause, focus loss or restart; approval expires on screen after 60 seconds; every control has a name and a 48 dp touch area, also at double text size.

These tests simulate Android. The Android emulator workflow adds the real file picker, share menu, blocked screenshots and launcher on Android 11 and 16. Screen readers, battery use and visual quality still need a phone.

- **Official icon:** "Command, approved", with adaptive and themed versions. A test checks that the package uses it.
- **Background limits:** five Android readings under the same short approval, tested on simulated Android 11, 16 and 17. Real phones can differ by manufacturer.
- **Agent rules:** start, health and stop rules, used by remote access.

- **Screenshot choices:** block, allow until leaving, or always allow, plus the recent apps picture on Android 13 or later. Blocked by default. A stored choice that cannot be read counts as blocked, and a temporary one is never stored.
- **Read-only remote access:** pairing with a private hub, per-detail choices, a visible notification with a stop button, a one-hour limit, and Mesh tools. The app now asks for Internet, foreground service and notification permissions. Emulators use a real hub; see [Remote access](REMOTE%20ACCESS.md).
- **Approving changes:** tested with real signatures against GoreeCloud Commander 0.6.0 and on simulated Android 11, 16 and 17. The real fingerprint prompt has not been tested; see [Approving changes](APPROVALS.md).

## Since 0.1.0-dev.7

- **Finished design:** Access, Inspect and Settings replace the single page, in the look the founder approved on December 24, 2026. Setup, screenshots, the hub page, the file check and reports match it, in light and dark.
- **One tap to read:** the Read button approves exactly the ticked details for at most 60 seconds. Opening another screen now clears them too.
- **Changes while remote access is on:** what the hub may read and how long it lasts. The hub cannot change either.
- **Blocked by Android:** the app notices that Android blocks its network and names the setting. This adds `ACCESS_NETWORK_STATE`, granted without asking.

Tested on simulated Android 11, 16 and 17. The emulator checks compare nothing by themselves: they keep pictures, which a person compares with the drawings. Screen readers and tablets still need a check.

## Since 0.1.0-dev.9

- **Approve and Deny in a popup**, with the approved look of December 24, 2026. Android draws its frame and buttons. Tested on simulated Android 11, 16 and 17, and on emulators with Android 11 and 16. Not tested yet: a real phone, a real fingerprint and a screen reader. See [Approving changes](APPROVALS.md).

## Since 0.1.0-dev.10

- **Approving merges:** a pull request with its tests and every changed line, in the look the founder approved on December 25, 2026. Nothing offers merges to a phone until the owner sets up the merge program. See [Approving merges](MERGES.md).
- **Approving commands:** one exact command with what it can do, a way to stop it, and how it went, in the look the founder approved on December 25, 2026. Nothing offers commands to a phone until the owner sets up the program that runs them. See [Approving commands](COMMANDS.md).
- **Approving changes to a domain or a website:** one DNS record or an older version of a website, with what is there now and what would be there, in the look the founder approved on December 27, 2026. Nothing offers them to a phone until the owner sets up the program that makes them. See [Approving changes to a domain or a website](WEB.md).
