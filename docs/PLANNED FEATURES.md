# Planned features

**Internal revision:** rev.8
**Document edition:** 1.0.0
**Last edited:** 2026-12-23T19:54:59+00:00
**Status:** Development candidate; no release

I intend to prioritize explicit pairing, visible service status and stop, scoped device health and granted folders, bounded approved routines, revocation and redacted receipts. Later: self-hosted MCP/API gateway, provider-specific grants, approved screen-sharing sessions and restricted companion platforms. Acceptance: deny unauthorized calls, prevent replay and cross-device access, honor OS permission and background limits. No unrestricted privileged remote shell, hidden capture or lock bypass.

The local policy evaluator alone does not establish identity, protect transport or execute commands. Native adapters and end-to-end authorization remain planned.

First local inspection preview is compiled; remote client grants, trusted enrollment, secure transport and background operation remain separate future work.

First-use guidance is implemented in development source; runtime onboarding and accessibility qualification, dedicated emulator fixtures and supported-toolchain validation are still outstanding. No automatic enrollment or access granted by setup.

Owner-directed remote availability, app on/off control, authorized terminal-facing file/diagnostic operations, client management and access history remain requested but unimplemented. Remote reading and the on/off control exist since 0.1.0-dev.6; files, commands and access history do not. Do not represent local file inspection as remote access. Future interoperability must use qualified, authenticated, user-controlled service interfaces; no unrestricted shell or hidden persistence.

Private vulnerability reporting was turned on December 23, 2026 and is linked in Support.
