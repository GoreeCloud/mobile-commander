# Implemented features

**Internal revision:** rev.5
**Document edition:** 1.0.0
**Last edited:** 2026-12-15T14:46:44+00:00
**Status:** Development candidate; no release

Development candidate: pure local diagnostic policy for three enumerated read-only capabilities; immutable grant scope, explicit device/principal binding, half-open expiry interval, revocation and local stop. Local deterministic JVM tests cover positive and denial cases. The pure core itself performs no diagnostic collection, network, authentication, grant storage, replay defense or live integration. No release or physical-device evidence. Maintain exact revision, platform, test and deployment evidence when available. Stable Release Readiness: not assessable.

Native candidate 0.1.0-dev.1: local Compose UI, explicit capability selection, 60-second in-memory session, stop and clear, onStop revocation, real Android API collectors. Local debug compilation, 27 policy and 5 consent tests, lint and packaged-manifest checks pass. The APK is debug-signed, no Internet permission or service/receiver, no device runtime test. No remote access, identity enrollment, gateway or live MIPS qualification.

Consent hardening increment: local elapsed-time grants, clock regression refusal, post-collection revalidation, pause/focus-loss revocation and secure-window flag. Local 27 core and 12 Android JVM cases passed; assembled debug APK and zero lint issues. Package 0.1.0-dev.1 (unreleased), 32906873 bytes, SHA-256 b19e6565622eaa805f07b24dfa2cee6a78a06e64a5a0ca43c8ed5ef631a161b0; APK v2 signature verified, no Internet permission, service or receiver, one launcher activity and non-exported startup provider. Android runtime and secure-window behavior require device qualification. No remote capabilities or live integration.

Native setup and contextual guidance source: three continuous steps, progress, back/next/finish, recovery of incomplete setup, support replay, tips for selecting/approving/reading/stopping, and dismissal/replay. Only a bounded integer and Boolean are saved to private local preferences. Consent and results remain transient. Tests cover initial and malformed state, navigation boundaries, returning users, tip replay and absence of diagnostic authorization from setup. Actual first-run, process interruption, returning user, TalkBack, screen size and rendered visual behavior remain to be tested.

Final local verification: 27 core cases and 18 Android JVM cases (6 guidance + 12 consent) passed with zero skipped/failed cases, zero lint findings and debug APK assembly succeeded. Debug APK v2 signature verified; SHA-256 1c548eeff9236b01471d07a8a873bc3fed63a1da19022bd3455610db391b1984, 33416381 bytes. No Android runtime test or release. AGP 9.2.0 SDK 37.1 compatibility warning remains; no suppression. Rollback by reviewed revert on the feature branch.
