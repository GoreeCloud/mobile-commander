# Roadmap

**Internal revision:** rev.6
**Document edition:** 1.0.0
**Last edited:** 2026-12-15T14:57:14+00:00
**Status:** Development candidate; no release

First qualify Android lifecycle and upstream compatibility/licensing. Next implement native Android agent and real device tests, then an authenticated outbound gateway and typed tools. Qualify applicable MIPS and integrations individually before advanced capabilities, platform expansion and release. Require tested security, accessibility, recovery, packaging, review and CI; no dates or release claims.

Foundation increment: policy-only contract is a candidate for subsequent native Android integration; physical-device lifecycle and upstream compatibility still pending.

Local native preview compiled with Android API collectors and explicit foreground-only consent. Next: physical device acceptance, robust lifecycle/time checks and separate authenticated background agent design. No remote agent or gateway.

Local consent hardening now compiles and passes JVM tests. Next qualify first-use wizard and interactive guidance, actual Android lifecycle/privacy behavior, accessibility and compatible toolchain; retain separate authorization and integration gates.

Next runtime QA: on a disposable Android emulator, verify automatic setup, backward navigation, interruption/resume, explicit completion, returning-user behavior, contextual tips and replay with no automatic approval; verify consent clearing and the actual diagnostic collectors. Qualify accessibility and visual quality on phone/tablet, light/dark themes and large text before release.

Local file metadata foundation added. Next verify real Android picker cancellation, background/return, revoked access, accessibility and local diagnostic behavior with disposable fixtures. Preserve separate qualification gates for authorized remote interfaces. No release or production connectivity.
