# Changelogs

**Internal revision:** rev.24
**Document edition:** 1.0.0
**Last edited:** 2026-12-29T14:01:00+00:00
**Status:** Development candidate; no release

2026-12-10: Initial repository and documentation planning baseline; no software release, device support verification or runtime changes. Future entries require exact revision, actual changes, evidence and known limitations.

Development candidate: portable diagnostic policy contract and deterministic JVM tests, initial CI definition. No remote action or Android package.

Local validation history: JDK 21 reported obsolete Java 8 target option warnings under -Werror; retain all substantive lint checks and use explicit -Xlint:all,-options for the intentional Java 8 compatibility target. This is a compiler option compatibility adjustment, not a suppressed code defect.

Native build attempt: Gradle 9.9.1 / AGP 9.4.0 failed offline classpath resolution because Kotlin stdlib/reflect 2.4.21 was not cached. No SDK installation or dependency download. Try the GC UI source adapter documented Gradle 9.4.1 / AGP 9.2.0 combination instead.

Android lint initially found MissingClass on a manifest removal marker (merger proves the dependency receiver was rejected; packaged manifest has no receiver), plus a backup-rule warning. Apply a narrowly scoped lint annotation to the merge-only tombstone and explicit cloud/device-transfer exclusions; retain all lint gates and verify the final APK manifest.

Native development preview: local session UI and read-only collectors; pinned MIT GC UI theme/palettes reused with license. Gradle 9.4.1 / AGP 9.2.0 offline build, 5 local session tests and lint passed after manifest merge marker and backup exclusions corrected. Retained SDK compatibility warning; no device runtime or remote service.

Consent hardening: replaced wall-clock approval timing with monotonic elapsed realtime, permanently clears invalid/expired grants, rechecks consent after collection and revokes on pause or focus loss. Secure window protection enabled. Added seven regression cases; 27 core cases and 12 consent tests passed, debug assembly and lint passed. SDK 37.1 compatibility warning and native dependency strip warning retained; no test or lint suppression. Debug APK verified, not installed. Rollback: reviewed revert on development branch.

First-use guidance increment: added bounded setup progress, explicit completion, contextual tips, local preference continuity and guide replay. Initial compile warned about generated data-class copy visibility; use consistent private constructor/copy visibility to enforce the state model boundary. Strict lint review found a SharedPreferences UseKtx warning; use the existing Kotlin extension rather than suppressing lint. No manifest, network or dependency changes.

Final local verification: 27 core cases and 18 Android JVM cases (6 guidance + 12 consent) passed with zero skipped/failed cases, zero lint findings and debug APK assembly succeeded. Debug APK v2 signature verified; SHA-256 1c548eeff9236b01471d07a8a873bc3fed63a1da19022bd3455610db391b1984, 33416381 bytes. No Android runtime test or release. AGP 9.2.0 SDK 37.1 compatibility warning remains; no suppression. Rollback by reviewed revert on the feature branch.

Local file metadata inspection: explicit switch, system picker, transient selection, asynchronous metadata lookup and stale-result rejection. Added seven tests for default-off state, picker lifecycle, revocation, replacement and untrusted metadata labels. Local verification: 27 core policy and 25 Android JVM tests passed (7 file-access cases); assembleDebug and lintDebug passed, zero lint findings. Debug APK signature verified; SHA-256 5da2d6688f0710de610403f2f4a590db4466dfab54ba68fbfa6f2df0b29bb6cd, 33421465 bytes. No device/runtime qualification. SDK compatibility warning remains. No network, file-content transfer or remote command execution.

Added diagnostic countdown and localized plural formatting, progress indicator, and Android CancellationSignal for local metadata queries. Two new consent regression tests exercise boundary rounding and revocation. Initial plural lint warning corrected without suppression. Local verification: 27 core policy and 27 Android JVM cases (14 consent, 7 file-access, 6 guidance) passed; zero lint findings; debug APK assembly and v2 signature verification passed. SHA-256 9f97cedfc4a8ed224f87ea5b89914a523a63627c064bad101aac7724a7fe8d1d, 33421749 bytes. SDK 37.1 compatibility warning remains. No runtime/device qualification.

Added strict Android report validation and seven disposable fixture tests, executed by the existing core CI job. Local fixture tests 7/7 and core 27/27 passed. SDK 37.0 trial rejected by four Compose 1.13.0 dependencies; SDK 37.1 restored. Newer AGP qualification is separate from this commit and not yet accepted.

Added fresh-build verification entry point, test identity checks and output freshness checks. Full local run succeeded: 27 core policy, 27 Android JVM, 11 verifier fixture tests (65 total), all 52 actionable Gradle tasks executed, zero lint findings, debug APK v2 signature verified. APK 32986625 bytes, SHA-256 839cee2a6df2368f676a4b776892182f1c7088fd94a27217f63b503677344682. Gradle 9.4.1/AGP 9.2.0/SDK 37.1 retained. Newer AGP 9.3.2 trial assembled but lint dependency 32.3.2 unavailable offline; SDK 37.0 trial rejected by Compose metadata. No compatibility warning suppression, remote access or runtime qualification.

Expanded local device diagnostics with validated capacity, available memory and processors available to the application, bounded platform labels and stop-all-inspections control. Corrected storage wording to distinguish unavailable capacity from actual used capacity, since reserved storage can be included. Four capacity-validation regression tests added; the report verifier requires the new suite.

Final local verification: 27 core policy, 31 Android JVM and 11 report-verifier fixtures passed (69 total), all 52 actionable tasks executed, zero lint findings, APK v2 signature verified. Debug APK 32990969 bytes; SHA-256 1f24d866dd848d8cf4305b08c9d0f7a3ff37b2fced2b90f74de3a78e6eba5de3. No runtime qualification. GC UI theme source drift observed against protected upstream 11b3904c1b1bb9c0cd6f4cc292e30a7d6b349c68; update remains a separate qualified change.

## 2026-12-23: 0.1.0-dev.2, not released

- Added a problem report to Support and guidance. The owner writes it, sees all of it, and shares it through Android's own menu. Versions are included only by choice. No permission was added.
- The version shown in the app now comes from the installed package instead of fixed text.
- Added 13 interface tests that run the real activity on simulated API 30, 36 and 37, and five report tests.
- Added a hosted Android build. It builds online once, then repeats the strict offline gate in `scripts/test-android.sh`.
- Extended the backup exclusions to device-protected storage, for both cloud backup and device transfer.

- Updated Activity Compose, Compose UI and Compose Foundation from 1.13.0 to 1.13.1. The hosted build is the first to run Android's update check online, and it stopped the build until these were current. A later library update can stop it the same way; update the library instead of hiding the finding.
- The hosted build uses Gradle's open-source cache, because the default one is proprietary.

Issue found and fixed: the first touch-size check failed because it measured a control that had scrolled partly out of view. The app was correct. The check now uses a screen tall enough to show every control and also requires the full 48 dp touch area.

Rollback: revert the pull request commits. No stored data changed.

- Added the official icon, "Command, approved", which the founder chose on December 23. It has Android adaptive and themed versions, copied from GoreeCloud/brand-assets `products/mobile-commander`. The temporary icon is gone.

## 2026-12-23: background limits and agent rules, not released

- Added the **Background limits** inspection.
- Published the start, health and stop rules for a future agent, with 72 lifecycle and service scenarios and 8 readiness groups that check 6,561 start combinations. They came from an unpublished local patch of December 10. The app does not start an agent.
- Left out that patch's pairing message format and disposable key check. The reasons are in `docs/AGENT LIFECYCLE.md`.

Rollback: revert the pull request. No stored data changed.

## 2026-12-23: emulator check, not released

- Added a hosted check that uses the installed app on Android 11 and 16. The app itself did not change.
- Android 11 refuses a screenshot of the app; Android 16 returns a black one. Both count as blocked, and the check also proves that other screens can be captured.
- Android 11's file picker ignores the test tool's taps, so the check sends a hardware touch there.

## 2026-12-23: private security reports, not released

- Turned on GitHub's private vulnerability reporting for this repository. Added `SECURITY.md` and a link in Support and guidance. The link carries nothing about the device.
- `main` now requires the hosted Android build as well as the core check.

## 2026-12-23: 0.1.0-dev.3, not released

- Fixed file inspection turning itself off when the file picker closed. On a real Android 17 phone, the app gets focus back, loses it for about 20 milliseconds, then gets it again. The app treated that as leaving. For one second after the picker returns, it now checks again after half a second. Pausing the app still ends access at once, and later focus loss is still immediate.
- Added three tests that replay the phone's order of events, a lasting loss of focus, and leaving right after the picker. The Android 11 and 16 emulators had not shown the problem.

## 2026-12-23: 0.1.0-dev.4, not released

- Added **Allow screenshots** under **Screen privacy**. Screenshots stay blocked until the owner allows them. This follows the founder's direction of December 23 that every app must offer screenshots as an option, sensitive apps included.
- The emulator check covers allowing, remembering and blocking again, and keeps pictures of the app for a visual check.

## 2026-12-23: 0.1.0-dev.5, not released

- Replaced the single screenshot switch with three choices: block, allow until leaving, and always allow. Added a separate switch for the picture in recent apps on Android 13 or later. This follows the founder's decision that people choose in settings how screenshots are controlled.
- Someone who had turned on the dev.4 switch keeps **Always allow**. The recent apps picture is now hidden until they choose to show it.

## 2026-12-23: 0.1.0-dev.6, not released

- Added read-only remote access: the owner pairs a hub on their private network, chooses what it may read, and turns access on and off. It is off by default, always shows a notification, and ends after an hour unless the owner chooses otherwise.
- Added the hub (`hub/`) with a command line and two read-only tools for GoreeCloud Mesh.
- New permissions: Internet, foreground service (special use) and notifications.
- Setup, file and report texts no longer say the app has no network access.

## 2026-12-24: 0.1.0-dev.7, not released

- Replaced the single long page with Access, Inspect and Settings, in the design the founder approved. The founder's direction of December 24 bans interfaces that look like prototypes.
- The top of Access shows the state in words, color and artwork.
- Fixed wrong advice: on a phone where Android blocked the app's network, it said to check the private network. It now names the setting. New permission: `ACCESS_NETWORK_STATE`, granted without asking.
- One tap reads the ticked details. They also clear on opening another screen.
- What the hub may read, and how long access lasts, can change while remote access is on.
- Choosing a file shows its details at once, and the keyboard closes after pairing.

## 0.1.0-dev.8, December 24, 2026

- **Approve changes on the phone.** A change that an AI asked for on the owner's computer can be read, checked and decided here, with a fingerprint or the screen lock. See [Approving changes](APPROVALS.md). Off until the owner sets it up on the phone, the hub and Commander.
- The hub carries waiting changes and signed decisions, but only for phones that the owner made approvers.
- A button shows when a page has more below, because the floating bar could cover it.
- Storage now says how much is used, like its bar.
- New permissions, both granted without asking: `USE_BIOMETRIC` for the fingerprint and `HIDE_OVERLAY_WINDOWS` against drawing over a request.

## 0.1.0-dev.9, December 24, 2026

- **Turned down** has its own picture and color. It looked like the page for remote access being off, so on a real phone the owner did not notice it.
- A result, or a request that is being read, stays on the screen when the phone is turned or changes to dark mode. Before, the result was replaced by **Nothing waits**.
- The Access page says what became of the last decision, and when.
- The hub asks Commander every 30 seconds what waits, not every 5, because Commander keeps a receipt each time. It still asks at once when an approver's phone connects or decides. A notification can come up to 30 seconds later than before.

## 0.1.0-dev.10, December 24, 2026

- **Approve or deny from a popup.** It shows who asks, the file and the exact lines. Approving takes the fingerprint or the screen lock. Denying takes it once, and then one tap.
- What needs care, such as a removal, shows **Look first** in place of **Approve**.
- A locked phone still shows only that something waits.
- The hub passes on decisions of a second key that can only turn changes down. This needs GoreeCloud Commander 0.7.0. With older versions, Deny asks for the fingerprint each time.
- Fixed: the button for "more below" could cover the arrow of a row. It now sits beside the bar, where nothing is covered.

## 0.1.0-dev.11, December 25, 2026

- **Approve or turn down a merge on GitHub.** The page shows the title, the tests and the changed lines, and checks them against the text that is signed.
- A merge that changes the tests, or holds something that can't be shown, names it and asks twice. One that is not ready or moved on can't be approved.
- A request from today says **Asked today** with the time.
- This needs a hub that knows merges and the program gc-merge. Without them nothing changes.

## 0.1.0-dev.12, December 25, 2026

- **Approve one exact command.** The page and the popup show every word of it, where it starts, what it can do and the AI's reason. Approving takes the fingerprint or the screen lock.
- A command that is unusual, long or not on the owner's list gets **Look first** in the popup, and the page asks twice.
- While it runs, **Stop it** ends it with one tap. The phone says how it went and shows the end of what it wrote.
- The hub learned a third kind of request. A phone hears only about the kinds that its version of the app can show.
- This needs a hub that knows commands and the program gc-run. Without them nothing changes.

## 0.1.0-dev.13, December 27, 2026

- New: approving a change to a DNS record at Porkbun, or an older version of a website at Cloudflare Pages, in the look the founder approved on December 27, 2026. See [Approving changes to a domain or a website](WEB.md).
- A merge that also publishes a website says so, links to the finished version, and calls its button **Approve and publish**.
- This needs a hub that knows these requests and the program gc-web. Without them nothing changes.

- Emulator checks now establish the deny-only key in the first popup denial before testing removed web requests, and verify that a moved DNS record is discarded with that key, never applied. No change to approval or authentication behavior.
