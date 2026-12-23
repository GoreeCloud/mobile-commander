# Integrations

**Internal revision:** rev.9
**Document edition:** 1.0.0
**Last edited:** 2026-12-23T19:54:59+00:00
**Status:** Development candidate; no release

Planned: GC UI, Mesh, Identity, Open Sync (consented application state only), Wardveil and GoreeShield. Optional AI clients, Notify and supported networking and upstream Remote Desktop Commander adapter require separate qualification. Android Access is local privilege mediation, not unrestricted remote privilege. No operational integrations verified.

GC UI: source-level Compose theme and canonical palettes integrated from pinned commit 3e7b713f0dd8d0308dfaaae91b724f976db319d3 (MIT), compiled in the local debug APK. Actual visual, accessibility and device qualification pending; all other MIPS remain planned.

Consent hardening adds local Wardveil-aligned and GoreeShield-aligned safeguards, not live integrations. All six MIPS still require current protected-source and applicable runtime qualification before promotion.

Guidance uses the already-pinned GC UI Compose theme and native components; no new dependencies or remote integrations. Local guide metadata is not synchronized; no Open Sync, Identity, Mesh, Wardveil or GoreeShield runtime qualification is inferred.

Local file inspection uses Android document picker and ContentResolver metadata; no remote integration or new dependency. Existing GC UI theme reused; Mesh, Identity, Open Sync, Wardveil and GoreeShield release qualification remains incomplete.

Uses existing GC UI Compose theme and Android cancellation API without additional dependencies. No change to MIPS runtime integration qualification.

Problem reports use Android's share menu, so no GoreeCloud service receives them yet. Hosted builds use GitHub Actions. Robolectric 4.18.1 (MIT) and Compose UI test 1.13.1 (Apache-2.0) are test-only and are not in the app.

Remote access adds a read-only Mesh service, `mc-hub mcp`, which works with a local copy of the Mesh Gateway. It is not yet reviewed, pinned or running in the live one. Identity is not deployed, so the hub keeps its own list of approved phones for now. The app and hub add no dependency.
