# Agent lifecycle rules

**Internal revision:** rev.2
**Document edition:** 1.0.0
**Last edited:** 2026-12-23T19:54:59+00:00
**Status:** Used by [remote access](REMOTE%20ACCESS.md).

These rules decide when remote access may start, keep running and stop. They were written on December 10, 2026 and recovered from an unpublished local patch on December 23. `RemoteAccess` connects them to `RemoteAccessService`. The **Background limits** reading uses only `AgentReadiness.observe`.

| Part | What it does |
| --- | --- |
| `AgentReadiness` | Reads which Android settings help or limit an agent, and denies a start unless every required proof is present. Unknown counts as no. |
| `AgentLifecycle` | Tracks one start attempt. A start request lasts 15 seconds, a health confirmation 30 seconds, and a stop must be confirmed within 15 seconds. |
| `AgentServiceBoundary` | Connects those rules to Android through `AgentPlatformPort`. It checks twice before a start and never restarts the agent by itself. |

## Rules any Android service must keep

1. Only the owner, on the phone, can start the agent. Starting it never grants access to anything.
2. Android accepting a start is not proof that the agent runs. Wait for the real service and its visible notification.
3. Stop ends permission first, then the work. If the stop cannot be confirmed, keep showing that and refuse a new start.
4. Lost notification, lost trust in the connected client, a failed reading or a clock that runs backward all end permission.
5. After Android ends the app, the agent stays off until the owner starts it again.
6. Every remote request still needs its own approved, limited permission. A running agent is not enough.
7. Choose a foreground service type whose documented purpose matches the feature. Never ask for a battery exemption to get around Android's limits.

References: [service types](https://developer.android.com/develop/background-work/services/fgs/service-types), [when the user stops a service](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping).

## How the service applies them

- The lifecycle clock leaves out time the phone spends asleep, because nothing can run or answer then. Otherwise every sleep would look like a dead service. The owner's one-hour limit does count sleep.
- Being offline is normal for a phone, so it is shown and retried. A dead connection thread, or a hub that cannot prove itself, ends remote access.
- The type is `specialUse`: no other Android type describes answering an owner's own hub, and the ones with time limits are for moving data.

## Left out on purpose

The same local patch had a pairing test with its own message format, and a disposable key check. Pairing belongs to GoreeCloud Identity and Mesh, so that format is not published here. Remote access uses standard TLS certificates instead. The key check has an unresolved cleanup problem after an interruption.
