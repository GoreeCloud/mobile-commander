# Approving changes to a domain or a website

In development. The hub carries requests to change a domain at Porkbun or a website at Cloudflare Pages, and the app shows them from 0.1.0-dev.13. Nothing offers them until the owner sets up the program that makes these changes.

## On the phone

- A record shows its name, its type, what it says now and what it would say. The whole text is shown, never a part of it.
- Removing a record, and anything about mail, the main name, certificates or a name that the owner listed, says why it matters and asks twice.
- An older version of a website shows when it was made and what it was about. **Look at the older version** opens it in the browser. The app opens only addresses that end in `.pages.dev`.
- The phone reads the exact text to sign, and refuses it if one line is unknown.
- **It changed** means that what is there now is not what was asked about. That request can only be removed.
- Approving takes the fingerprint or the screen lock. The popup says only that something waits.
- Afterwards the app says whether the new state is really there.
- A [merge](MERGES.md) that also publishes a website says so, and links to the finished version. The signed text then begins with `GoreeCloud merge approval 2`. Older versions of the app refuse it.

## The hub

[gc-web](https://github.com/GoreeCloud/commander/tree/main/web) holds each request, writes the text to sign, checks the signature and makes the change. The hub only carries messages, the same way as for [changes to files](APPROVALS.md).

- To turn it on, add a program to `commander.json` in the hub's folder: `"web": ["/full/path/gc-web", "serve", "--policy", "FILE", "--receipts", "FILE", "--changes", "FOLDER", "--as", "approver"]`. Then restart the hub.
- These requests have names like `w12`. Only this program may name them.
- A phone hears about them only if it says `merges=1&commands=1&web=1`.

| Request | Answer |
| --- | --- |
| `GET /v1/changes?merges=1&commands=1&web=1` | Everything that waits |
| `GET /v1/changes/w12` | The exact text to sign |
| `GET /v1/changes/w12/now` | Whether it could still be done. This is not signed |
| `POST /v1/decision` | The signed decision |

The test `TestWithRealWebProgram` runs with `MC_WEB=/path/to/gc-web` and made-up services.
