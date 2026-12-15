# Changelogs

**Internal revision:** rev.4
**Document edition:** 1.0.0
**Last edited:** 2026-12-15T14:41:08+00:00
**Status:** Development candidate; no release

2026-12-10: Initial repository and documentation planning baseline; no software release, device support verification or runtime changes. Future entries require exact revision, actual changes, evidence and known limitations.

Development candidate: portable diagnostic policy contract and deterministic JVM tests, initial CI definition. No remote action or Android package.

Local validation history: JDK 21 reported obsolete Java 8 target option warnings under -Werror; retain all substantive lint checks and use explicit -Xlint:all,-options for the intentional Java 8 compatibility target. This is a compiler option compatibility adjustment, not a suppressed code defect.

Native build attempt: Gradle 9.9.1 / AGP 9.4.0 failed offline classpath resolution because Kotlin stdlib/reflect 2.4.21 was not cached. No SDK installation or dependency download. Try the GC UI source adapter documented Gradle 9.4.1 / AGP 9.2.0 combination instead.

Android lint initially found MissingClass on a manifest removal marker (merger proves the dependency receiver was rejected; packaged manifest has no receiver), plus a backup-rule warning. Apply a narrowly scoped lint annotation to the merge-only tombstone and explicit cloud/device-transfer exclusions; retain all lint gates and verify the final APK manifest.

Native development preview: local session UI and read-only collectors; pinned MIT GC UI theme/palettes reused with license. Gradle 9.4.1 / AGP 9.2.0 offline build, 5 local session tests and lint passed after manifest merge marker and backup exclusions corrected. Retained SDK compatibility warning; no device runtime or remote service.

Consent hardening: replaced wall-clock approval timing with monotonic elapsed realtime, permanently clears invalid/expired grants, rechecks consent after collection and revokes on pause or focus loss. Secure window protection enabled. Added seven regression cases; 27 core cases and 12 consent tests passed, debug assembly and lint passed. SDK 37.1 compatibility warning and native dependency strip warning retained; no test or lint suppression. Debug APK verified, not installed. Rollback: reviewed revert on development branch.
