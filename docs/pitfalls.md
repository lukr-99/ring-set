# Pitfalls

Mistakes this repository has already made, kept short so they are not made twice. When something
fails in a way you did not expect, search here for the error text before debugging it.

Add an entry in the same commit as the fix when a bug took longer to find than to fix, came back, or
came from a tool or platform trap. Put new entries at the top, in this shape:

```markdown
## What goes wrong, in a few words

- Symptom: the exact error text, or what you see
- Cause: why it happens
- Fix: what to do about it
- Closed off by: the test, check, or tool that now catches it, or "not yet"
- Seen: date and where (milestone, PR, or commit)
```

A pitfall that could hit another repository is also reported to CodePrint. CodePrint's
`docs/pitfalls/README.md` explains how.

## installDebug fails on the owner's phone with INSTALL_FAILED_UPDATE_INCOMPATIBLE

- Symptom: `gradlew installDebug` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. This happened on
  the owner's phone.
- Cause: the installed app was signed with a different debug keystore than the one that built the new
  APK (for example a build from another machine or a sandbox). Android only updates in place when
  both APKs use the same key. Uninstalling fixes the install but wipes the app's private data: the
  Room database, the settings and profile, and the merged `ring_*.csv` health history. The app has
  no in-app import for the CSVs, so uninstalling blind loses data.
- Fix: reinstall without losing data. Needs a debug build, because `run-as` only works on those.
  1. Back up with `adb exec-out run-as com.krejci.halo cat <path> > <file>` for
     `databases/ring.db`, `databases/ring.db-wal`, `databases/ring.db-shm`,
     `shared_prefs/ringset.xml` and every `files/ring_*.csv` (`pull-data.ps1` copies the CSVs).
  2. `adb uninstall com.krejci.halo`, then `gradlew installDebug`, open the app once so it creates
     its folders, then `adb shell am force-stop com.krejci.halo`.
  3. `adb push` each backup file to `/data/local/tmp/`, then
     `adb shell run-as com.krejci.halo cp /data/local/tmp/<file> databases/<file>` (and
     `shared_prefs/`, `files/`; run `run-as ... mkdir -p files` first). Restore `ring.db`,
     `ring.db-wal` and `ring.db-shm` together. Delete the files in `/data/local/tmp` afterwards.
  4. Grant the permissions again, then open the app: `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN` and
     `POST_NOTIFICATIONS` (`adb shell pm grant com.krejci.halo <permission>`). `pm grant` can stop
     the app, so start it after the last grant.
  5. Do the backup from `cmd /c "adb exec-out ... > file"`, not PowerShell 5.1, whose `>` corrupts
     binary files such as `ring.db`. Run the `adb push` and device-path commands from PowerShell, not Git Bash. Git Bash rewrites
     `/data/local/tmp/...` into a Windows path and the push fails.
- Closed off by: not yet. A debug keystore shared through the repository would stop the mismatch
  (tracked as a GoalMaker idea on the QRingSet project). The older package name `com.krejci.qringset`
  appears in old notes; the current one is `com.krejci.halo`.
- Seen: 2026-07-15, owner's phone.
