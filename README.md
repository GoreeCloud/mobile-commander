# GoreeCloud Mobile Commander

**Internal revision:** rev.3
**Document edition:** 1.0.0
**Last edited:** 2026-12-11T01:29:26+00:00
**Status:** Development candidate; no release

Native Android-first, consent-driven mobile device agent and self-hosted scoped AI access gateway. I intend to support explicit enrollment, device diagnostics, permitted files, approved routines and independent client revocation. Optional Remote Desktop Commander compatibility is subject to upstream authorization and qualification. A dependency-free Java 8-compatible local diagnostic admission contract is implemented in this development candidate. No gateway or remote connection is implemented; the Android local preview is described below. Run `sh scripts/test-core.sh` with JDK 17+ (tested using JDK 21). The contract checks local enablement, device/principal match, expiry, revocation and explicit capability scope; trusted authentication and fresh grant retrieval are separate unimplemented adapter responsibilities. Apache-2.0 applies to first-party repository materials; third-party reuse requires separate review. See [roadmap](docs/ROADMAP.md), [planned features](docs/PLANNED%20FEATURES.md), and [integrations](docs/INTEGRATIONS.md).

## Native development preview
Version 0.1.0-dev.1: Kotlin and Compose app with explicit, foreground-only local approval of battery, app-data-volume storage, and Android version collectors. Session stops and clears on screen exit, manual stop, or expiry. No Internet permission, background service or remote connectivity. Build with the tested local Gradle 9.4.1, JDK 21, SDK 37.1, AGP 9.2.0 and Kotlin Compose plugin 2.2.10: `gradle --offline --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Existing cached toolchain required. AGP warns about SDK 37.1; qualification remains pending. Debug signing only; physical-device runtime and GC UI visual/accessibility qualification pending. See [GC UI provenance](docs/GC%20UI%20PROVENANCE.md).
