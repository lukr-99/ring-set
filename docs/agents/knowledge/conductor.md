# Conductor knowledge

Maintained by the conductor at the end of each work session. Keep it under 60 lines: replace stale
lines, do not just append.

## Key places

- GoalMaker project QRingSet, key RS, id 5f7e6f1e-0c9f-40bb-aa99-8fd7572f2322. Done means merged to
  `main`.
- Remote: github `lukr-99/ring-set`. Push rule: only when told. Pull requests are reviewed before
  merge.
- Tests before merge: `testDebugUnitTest assembleDebug lintDebug`, run through Kiln
  (`.kiln/workflows/ci.yml`).
- Shared notes folder for hand-overs, shots and clips: none yet. The coordinator session keeps one
  outside the repository.

## Collision hot spots (name them in briefs)

- `CHANGELOG.md`, `docs/pitfalls.md`, `docs/ARCHITECTURE.md`: add and add. Keep both sides.
- `app/build.gradle.kts`, `AGENTS.md`, `README.md`: several roles want them. One worker at a time.

## Lessons

- The owner's phone (adb `RZCY60P9EHB`) may be in use with a ring. Do not touch it unless told. Use
  the emulator (`emulator-5554`).
- `installDebug` can fail on that phone with a signing mismatch. See `docs/pitfalls.md` before
  uninstalling, because uninstalling wipes the health history.

## In flight

- 2026-12-09: main `f3e41cb` plus open work.
  - RS-2 CodePrint baseline and Kiln CI: branch `chore/codeprint-kiln`.
  - RS-3 BLE emulator bridge: branch `feat/emulator-ble-bridge`, another session.
  - RS-4 UI audit against CodePrint and compose-kit: finished.
  - RS-5 UI batch 1 (To do): theme mode, semantic colors, touch targets and a11y with test tags,
    error and empty states, insets. Starts after the RS-3 bridge branch lands, because both edit the
    Ring and Control screens. Use a local `ThemeMode` shaped like compose-kit's for now.
  - RS-6 nav consolidation into a Settings tab: backlog, mockup first.
  - RS-7 toolchain upgrade (AGP 9.4, Kotlin 2.4) plus compose-kit adoption: backlog. compose-kit is
    blocked until then.
- Owner checks open: none recorded.

## Recent decisions

- 2026-12-09: light coordinator setup only (this file). No role files or brief template yet.
- 2026-12-09: CI is Kiln first, no GitHub Actions, as for the other Android repositories.
