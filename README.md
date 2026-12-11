# GoreeCloud Mobile Commander

**Internal revision:** rev.2
**Document edition:** 1.0.0
**Last edited:** 2026-12-11T01:18:44+00:00
**Status:** Development candidate; no release

Native Android-first, consent-driven mobile device agent and self-hosted scoped AI access gateway. I intend to support explicit enrollment, device diagnostics, permitted files, approved routines and independent client revocation. Optional Remote Desktop Commander compatibility is subject to upstream authorization and qualification. A dependency-free Java 8-compatible local diagnostic admission contract is implemented in this development candidate. No Android app, APK, gateway, actual diagnostic collection or remote connection is implemented. Run `sh scripts/test-core.sh` with JDK 17+ (tested using JDK 21). The contract checks local enablement, device/principal match, expiry, revocation and explicit capability scope; trusted authentication and fresh grant retrieval are separate unimplemented adapter responsibilities. Apache-2.0 applies to first-party repository materials; third-party reuse requires separate review. See [roadmap](docs/ROADMAP.md), [planned features](docs/PLANNED%20FEATURES.md), and [integrations](docs/INTEGRATIONS.md).
