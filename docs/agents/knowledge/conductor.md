# Conductor knowledge

Maintained by the conductor at the end of each work session. Keep it under 60 lines: replace stale
lines, do not just append.

## Key places

- GoalMaker project QRingSet, key RS, id 5f7e6f1e-0c9f-40bb-aa99-8fd7572f2322. Done means merged to
  `main`.
- Remote: github `lukr-99/ring-set`. Push rule: only when told. Pull requests are reviewed before
  merge (one Sonnet review subagent, VERDICT line).
- Tests before merge: `testDebugUnitTest assembleDebug lintDebug`, run through Kiln
  (`.kiln/workflows/ci.yml`) on the exact PR head with `ref`.
- Release key: on the owner's USB stick (E:), never in the repo. Phone builds are release builds
  signed with it, checked with apksigner against the installed Halo, then `adb install -r`.

## Collision hot spots (name them in briefs)

- `CHANGELOG.md`, `docs/pitfalls.md`, `docs/ARCHITECTURE.md`: add and add. Keep both sides.
- `app/build.gradle.kts`, `AGENTS.md`, `README.md`: several roles want them. One worker at a time.
- `ui/App.kt` and `ui/screens/Settings*.kt`: all navigation and settings live here since RS-6.
- `ble/RingBle.kt` and `GattTransport`: BLE work only, one worker at a time.

## Lessons

- Never uninstall Halo or clear its data on the phone: there is no merge restore, and a JSON
  restore replaces newer data.
- Subchat auto mode may block copying the keystore settings. The owner allows it in that session;
  the coordinator does not do the blocked step instead.
- Subchats can report Kiln run ids that do not exist. Run Kiln yourself on the head before a PR.
- Check local `main` against `origin/main` before briefing an audit; a stale main wasted one.
- The PC's built-in Bluetooth adapter sees no named advertisers, so the real-ring bridge from the
  PC is not verified. A USB BLE dongle may fix it.
- The ring takes one central only. An Android HOGP bond keeps it busy; unpair before PC tests.

## In flight

- 2026-12-09: main `c91fecd`. PRs #4 to #8 merged (baseline and Kiln, firmware research, BLE bridge
  and write queue, UI batch 1, nav option A). RS-1 to RS-6, RS-20, RS-21 are Done.
- To do: RS-8 to RS-11, RS-18 (no way to remove a ring), RS-19 (Ring header shows old address).
- Backlog: RS-7 toolchain upgrade plus compose-kit, RS-12 to RS-17 (phone-side HR alerts and
  more), RS-22 search in Settings.
- Owner checks open: today's HR history on the new ring after a few hours of wear.
- Stale comments name the old tabs in `ble/RingBle.kt:364` and the debug `DebugTransports.kt:14`.
- Old worktree `.claude/worktrees/about-page-c24a3f` predates this work. Ask before removing it.

## Recent decisions

- 2026-12-09: nav option A: tabs Home, Stats, Sleep, Activity, Settings; ring card always on Home;
  search later (RS-22).
- 2026-12-09: no custom ring firmware. Keep the research report; early HR warnings go phone-side.
- 2026-12-09: BLE bridge is a relay plus a fake ring, debug builds only.
- 2026-12-09: kept the phone data as it is instead of restoring the August 23 backup.
- 2026-12-09: CI is Kiln first, no GitHub Actions, as for the other Android repositories.
- 2026-12-09: light coordinator setup only (this file). No role files or brief template yet.
