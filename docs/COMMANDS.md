# Approving commands

In development. The hub carries requests for commands to a phone, and the app shows them from 0.1.0-dev.12. Nothing offers commands until the owner sets up the program that runs them.

## On the phone

The page **Run this?** shows the exact command, the folder it starts in, what it can do, and whether it can be undone. Those words come from the owner's own list on the computer. The AI's reason is shown apart from them, as not checked.

- The phone reads the exact text to sign, and refuses it if one line is unknown.
- Each word that is more than letters, digits and a few plain signs is shown in quotes, so it is clear where a word begins and ends. A line break shows as ↵. Characters that can't be seen show as their number.
- `/usr/bin/` is left out before a program's name. Every other place is shown in full.
- The popup can approve a command only if it fits completely, together with what it can do, and needs no care. Otherwise it says **Look first**.
- A command that needs care asks twice.
- Approving takes the fingerprint or the screen lock. **Deny** and **Stop it** work with one tap after the first time.
- After approval the phone asks every few seconds how it goes. It says **It worked** only if the program ended with 0. If the computer does not answer for two minutes, it says **Not sure how it went**.

## The hub

[gc-run](https://github.com/GoreeCloud/commander/tree/main/run) holds each request, writes the text to sign, checks the signature and runs the command. The hub only carries messages, the same way as for [changes to files](APPROVALS.md) and [merges](MERGES.md).

- To turn it on, add a program to `commander.json` in the hub's folder: `"commands": ["/full/path/gc-run", "serve", "--policy", "FILE", "--receipts", "FILE", "--changes", "FOLDER", "--as", "approver"]`. Then restart the hub.
- Commands have names like `r12`. Only this program may name them, or say that one runs.
- A phone hears about commands only if it says `merges=1&commands=1`.

| Request | Answer |
| --- | --- |
| `GET /v1/changes?merges=1&commands=1` | Everything that waits, and under `running` the commands that run |
| `GET /v1/changes/r12` | The exact text to sign |
| `GET /v1/changes/r12/outcome` | How it goes or went, and the end of what it wrote. This is not signed |
| `POST /v1/decision` | The signed decision. Turning down a command that runs stops it |

The test `TestWithRealCommandProgram` runs with `MC_RUN=/path/to/gc-run` and real commands in a made-up folder.
