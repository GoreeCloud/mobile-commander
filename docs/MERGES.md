# Approving merges

In development. The hub can carry merge requests from GitHub to a phone. The app cannot show them yet, so a phone never hears about them.

[gc-merge](https://github.com/GoreeCloud/commander/tree/main/merge) holds each request, writes the text to sign, checks the signature and merges. The hub only carries messages, the same way as for [changes to files](APPROVALS.md).

- To turn it on, add a second program to `commander.json` in the hub's folder: `"merges": ["/full/path/gc-merge", "serve", "--policy", "FILE", "--receipts", "FILE", "--changes", "FOLDER", "--as", "approver"]`. Then restart the hub.
- Merge requests have names like `m12`, changes to files like `e12`. Each name goes only to its own program, and a program may only speak for its own kind.
- A phone hears about merges only if it says `merges=1`. Older versions of the app do not, because they could neither show nor check one.
- If one of the two programs cannot be reached, the phone still gets what the other one holds, marked with `partial`.

| Request | Answer |
| --- | --- |
| `GET /v1/changes?merges=1` | Everything that waits, newest first of each kind |
| `GET /v1/changes/m12` | The exact text to sign |
| `GET /v1/changes/m12/tests` and `/files`, with `?offset=` | What that text was made from, to check against its SHA-256 |
| `GET /v1/changes/m12/now` | Whether it could still be merged. This is not signed |
| `POST /v1/decision` | The signed decision, as for changes to files |

The test `TestWithRealMergeProgram` runs with `MC_MERGE=/path/to/gc-merge` and a made-up GitHub.
