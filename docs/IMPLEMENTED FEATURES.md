# Implemented features

**Internal revision:** rev.4
**Document edition:** 1.0.0
**Last edited:** 2026-12-15T14:41:08+00:00
**Status:** Development candidate; no release

Development candidate: pure local diagnostic policy for three enumerated read-only capabilities; immutable grant scope, explicit device/principal binding, half-open expiry interval, revocation and local stop. Local deterministic JVM tests cover positive and denial cases. The pure core itself performs no diagnostic collection, network, authentication, grant storage, replay defense or live integration. No release or physical-device evidence. Maintain exact revision, platform, test and deployment evidence when available. Stable Release Readiness: not assessable.

Native candidate 0.1.0-dev.1: local Compose UI, explicit capability selection, 60-second in-memory session, stop and clear, onStop revocation, real Android API collectors. Local debug compilation, 27 policy and 5 consent tests, lint and packaged-manifest checks pass. The APK is debug-signed, no Internet permission or service/receiver, no device runtime test. No remote access, identity enrollment, gateway or live MIPS qualification.

Consent hardening increment: local elapsed-time grants, clock regression refusal, post-collection revalidation, pause/focus-loss revocation and secure-window flag. Local 27 core and 12 Android JVM cases passed; assembled debug APK and zero lint issues. Package 0.1.0-dev.1 (unreleased), 32906873 bytes, SHA-256 b19e6565622eaa805f07b24dfa2cee6a78a06e64a5a0ca43c8ed5ef631a161b0; APK v2 signature verified, no Internet permission, service or receiver, one launcher activity and non-exported startup provider. Android runtime and secure-window behavior require device qualification. No remote capabilities or live integration.
