# Approving merges

In development. The hub carries merge requests from GitHub to a phone, and the app shows them from 0.1.0-dev.11.

## On the phone

The page **Merge this?** says who asks, the title, the project and the pull request, and whether anyone can see the result. **Tests** and **What changes** open the details, down to each changed line.

- The phone reads the exact text to sign, and refuses it if one line is unknown. It checks the tests and the files against the checksums in that text.
- It shows the lines of a file only if they add up to what GitHub says about that file. Otherwise it says that they can't be shown.
- A merge that changes how the project is tested, or has a file that can't be shown, names those files and asks twice.
- **Not ready yet** means that a test failed, is still running or was not run, or that GitHub would not merge it. It can only be turned down.
- **It changed** means that the pull request or the main version is newer than what was asked for. That request can only be removed.
- Approving takes the fingerprint or the screen lock. The popup says only that something waits, because a merge is too much to check there.
- After a merge, the app says whether the main version is exactly what the tests checked.

## The hub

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
