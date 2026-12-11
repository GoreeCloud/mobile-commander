# Implemented features

**Internal revision:** rev.3
**Document edition:** 1.0.0
**Last edited:** 2026-12-11T01:29:26+00:00
**Status:** Development candidate; no release

Development candidate: pure local diagnostic policy for three enumerated read-only capabilities; immutable grant scope, explicit device/principal binding, half-open expiry interval, revocation and local stop. Local deterministic JVM tests cover positive and denial cases. The pure core itself performs no diagnostic collection, network, authentication, grant storage, replay defense or live integration. No release or physical-device evidence. Maintain exact revision, platform, test and deployment evidence when available. Stable Release Readiness: not assessable.

Native candidate 0.1.0-dev.1: local Compose UI, explicit capability selection, 60-second in-memory session, stop and clear, onStop revocation, real Android API collectors. Local debug compilation, 27 policy and 5 consent tests, lint and packaged-manifest checks pass. The APK is debug-signed, no Internet permission or service/receiver, no device runtime test. No remote access, identity enrollment, gateway or live MIPS qualification.
