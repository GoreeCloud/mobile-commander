# Changelogs

**Internal revision:** rev.2
**Document edition:** 1.0.0
**Last edited:** 2026-12-11T01:18:44+00:00
**Status:** Development candidate; no release

2026-12-10: Initial repository and documentation planning baseline; no software release, device support verification or runtime changes. Future entries require exact revision, actual changes, evidence and known limitations.

Development candidate: portable diagnostic policy contract and deterministic JVM tests, initial CI definition. No remote action or Android package.

Local validation history: JDK 21 reported obsolete Java 8 target option warnings under -Werror; retain all substantive lint checks and use explicit -Xlint:all,-options for the intentional Java 8 compatibility target. This is a compiler option compatibility adjustment, not a suppressed code defect.
