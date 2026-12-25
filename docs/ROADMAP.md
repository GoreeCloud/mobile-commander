# Roadmap

**Internal revision:** rev.15
**Document edition:** 1.0.0
**Last edited:** 2026-12-24T19:00:00+00:00
**Status:** Development candidate; no release

First qualify Android lifecycle and upstream compatibility/licensing. Next implement native Android agent and real device tests, then an authenticated outbound gateway and typed tools. Qualify applicable MIPS and integrations individually before advanced capabilities, platform expansion and release. Require tested security, accessibility, recovery, packaging, review and CI; no dates or release claims.

Foundation increment: policy-only contract is a candidate for subsequent native Android integration; physical-device lifecycle and upstream compatibility still pending.

Local native preview compiled with Android API collectors and explicit foreground-only consent. Next: physical device acceptance, robust lifecycle/time checks and separate authenticated background agent design. No remote agent or gateway.

Local consent hardening now compiles and passes JVM tests. Next qualify first-use wizard and interactive guidance, actual Android lifecycle/privacy behavior, accessibility and compatible toolchain; retain separate authorization and integration gates.

Next runtime QA: on a disposable Android emulator, verify automatic setup, backward navigation, interruption/resume, explicit completion, returning-user behavior, contextual tips and replay with no automatic approval; verify consent clearing and the actual diagnostic collectors. Qualify accessibility and visual quality on phone/tablet, light/dark themes and large text before release.

Local file metadata foundation added. Next verify real Android picker cancellation, background/return, revoked access, accessibility and local diagnostic behavior with disposable fixtures. Preserve separate qualification gates for authorized remote interfaces. No release or production connectivity.

Next verify actual countdown display, picker lifecycle, cancellation with a slow synthetic provider, accessibility and approved emulator/device isolation. No new permissions or remote execution. Local verification: 27 core policy and 27 Android JVM cases (14 consent, 7 file-access, 6 guidance) passed; zero lint findings; debug APK assembly and v2 signature verification passed. SHA-256 9f97cedfc4a8ed224f87ea5b89914a523a63627c064bad101aac7724a7fe8d1d, 33421749 bytes. SDK 37.1 compatibility warning remains. No runtime/device qualification.

Use the strict report verifier after every successful fresh Android build; retain exact-revision, signature and runtime qualification as separate checks. SDK 37.1 is required by the current Compose dependencies, so do not suppress AAR validation or downgrade the SDK to silence a warning.

Use the repeatable offline verification command before publication of Android changes. Remaining qualification: newer supported toolchain including its lint artifacts, disposable emulator and real-device behavior, accessible UI and exact protected-main MIPS source currency. No release promotion from build checks alone.

Qualify the expanded local summary and stop-all control on a disposable emulator and physical device; verify screen-reader labels and lifecycle behavior. No new network or storage permissions. Remote access remains unavailable.

## Next, as of 2026-12-23

1. Done December 23: an approved product icon.
2. The hosted emulator check covers the file picker, blocked screenshots, large text and dark mode. Still open: a real phone, screen reader, battery use and tablet.
3. Done December 23: a visible service that the owner starts and stops, with a read-only connection to a private hub.
4. Run the hub, and review its tools in Mesh. Then move phone keys to GoreeCloud Identity once it is live. Do not add a pairing protocol of our own.
5. In progress December 24: approving changes on the owner's computer from the phone. Next: a real phone, then commands.
6. Actions on the phone itself.
