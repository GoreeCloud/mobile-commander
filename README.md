# GoreeCloud Mobile Commander

**Internal revision:** rev.18
**Document edition:** 1.0.0
**Last edited:** 2026-12-23T19:54:59+00:00
**Status:** Development candidate; no release

Native Android-first, consent-driven mobile device agent and self-hosted scoped AI access gateway. I intend to support explicit enrollment, device diagnostics, permitted files, approved routines and independent client revocation. Optional Remote Desktop Commander compatibility is subject to upstream authorization and qualification. A dependency-free Java 8-compatible local diagnostic admission contract is implemented in this development candidate. Read-only [remote access](docs/REMOTE%20ACCESS.md) through a hub on the owner's private network is implemented for development; nothing can be controlled remotely. GitHub Actions builds the app and repeats every check on each pull request. Run `sh scripts/test-core.sh` with JDK 17+ (tested using JDK 21). The contract checks local enablement, device/principal match, expiry, revocation and explicit capability scope; trusted authentication and fresh grant retrieval are separate unimplemented adapter responsibilities. Apache-2.0 applies to first-party repository materials; third-party reuse requires separate review. See [roadmap](docs/ROADMAP.md), [planned features](docs/PLANNED%20FEATURES.md), and [integrations](docs/INTEGRATIONS.md).

## Native development preview
Version 0.1.0-dev.6: Kotlin and Compose app with explicit, foreground-only local approval of battery, app-data-volume storage, and Android version collectors. Session stops and clears on screen exit, manual stop, or expiry. Remote access is separate, off by default and described below. Build with the tested local Gradle 9.4.1, JDK 21, SDK 37.1, AGP 9.2.0 and Kotlin Compose plugin 2.2.10: `gradle --offline --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Existing cached toolchain required. AGP warns about SDK 37.1; qualification remains pending. Debug signing only; physical-device runtime and GC UI visual/accessibility qualification pending. See [GC UI provenance](docs/GC%20UI%20PROVENANCE.md).

### Consent lifecycle hardening
The local preview now measures the 60-second approval using Android elapsed realtime, revokes on pause or window focus loss, clears stale results and uses a secure window. No networking or new permissions. Local verification: 27 core cases, 12 Android JVM consent tests, debug APK assembly and lint (zero findings). Physical runtime remains unqualified.

### First-use guidance
A three-step, non-card Compose setup guide explains offline inspection, privacy, and the first diagnostic action. Setup progress and tip dismissal are stored only in private local preferences; support controls replay education without granting access. Completing or replaying setup never approves diagnostics. Runtime visual/accessibility qualification is pending.

### Local file inspection
Enable local file inspection, choose a single file using the Android system picker, then inspect its name, size and type. Turning inspection off clears app-held selection and results; ordinary backgrounding clears inspection state. No content is opened or transferred. The picker can use Android document providers. Device diagnostics now include manufacturer and model. Remote access cannot reach files.

### Local session visibility and cancellation
The approved diagnostic session displays its remaining time and a progress indicator. Android monotonic time remains authoritative; countdown display cannot extend the grant. Disabling local file inspection cancels the coroutine, requests provider-query cancellation and clears app-held state. A document provider may not honor cancellation immediately. No remote connectivity.

### Strict Android report checks
After a fresh successful build, run `python3 -B scripts/verify_android_reports.py` to check required regression suites, zero failures/skips, zero lint findings and report the debug APK hash and length. Run `python3 -B scripts/test_android_reports.py` to exercise the gate with disposable synthetic reports. This is not a freshness check, APK signature verification or runtime attestation. Verify the build revision and signature separately.

### Repeatable offline Android verification
With a qualified absolute Gradle executable in GRADLE and the installed SDK in ANDROID_HOME, run `sh scripts/test-android.sh`. This runs core policy and report fixtures, forces Android build/test/lint tasks to execute, checks report and APK modification timestamps against the recorded start, validates unique test identities, and verifies the debug signature. It assumes trusted local tools, an isolated checkout and reliable filesystem timestamps; it is not cryptographic source attestation or device qualification.

### Expanded local device summary
Explicitly approved device information includes Android version, model, memory availability and processor count available to the app. The storage summary distinguishes capacity available to the app from capacity not available to it, which can include reserved space. Stop all local inspections clears diagnostics and disables file metadata inspection together. No persistent or remote access.

### Support and problem reports
**Support and guidance** shows the installed version, replays setup and tips, opens the project page and prepares a problem report. A report holds only what you type. App and Android versions are added only if you tick the box. You see the whole report before choosing **Share report**, which opens Android's share menu. The app does not send reports and cannot tell whether the app you picked did.

### Simulated interface tests
`MainActivityFlowTest` runs the real activity on simulated Android 11, 16 and 17 (API 30, 36 and 37) with Robolectric. It covers first-run setup, approval, expiry, leaving the app, losing window focus, stop controls, problem reports, control names, touch sizes and double-size text. This is not emulator or phone evidence. The first run downloads the simulated Android versions; later runs use the local cache.

### Background limits
A fourth inspection, **Background limits**, shows whether Android allows notifications for the app and whether background restriction, Battery Saver, unrestricted battery use or Low Power Standby is on. It uses the same 60-second approval, changes no setting, and needs no new permission. When Android does not provide an answer, the app says so. See the [agent lifecycle rules](docs/AGENT%20LIFECYCLE.md) for how these readings will be used.

### Emulator check
The **Android emulator** workflow installs the debug app on new Android 11 and 16 emulators and uses it: setup, all four inspections, expiry, leaving and turning the phone, the file picker, sharing a report, double-size text in dark mode, and the launcher. `scripts/emulator_check.py` refuses to run outside a GitHub-hosted runner. It uses one made-up file. It is not phone, TalkBack or battery evidence.

### Security weaknesses
Report them privately, as described in [SECURITY.md](SECURITY.md). The app links to the same private form in **Support and guidance**.

### Screenshots
**Screen privacy** lets the owner choose how screenshots, recording and screen sharing work: **Block** (the default), **Allow until I leave**, or **Always allow**. A temporary choice ends when the app leaves the screen or the screen turns off, and turning the phone does not end it. With **Always allow** on Android 13 or later, the picture in recent apps has its own switch and starts hidden. None of these choices gives access to anything else.

### Remote access
The owner pairs the phone with a hub on their private network, ticks what it may read, and turns remote access on. A notification stays visible with a button to turn it off, and access ends after an hour unless the owner chooses otherwise. The hub offers two read-only tools to GoreeCloud Mesh. See [Remote access](docs/REMOTE%20ACCESS.md) for setup, protections and what is not finished.
