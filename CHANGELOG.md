# Changelog

All notable changes to Halo. Rename `[Unreleased]` to `[X.Y.Z]` (matching `versionName` in
`app/build.gradle.kts`) when you cut a release.

## [Unreleased]

## [2.3] - 2026-12-23

### Changed

- New navigation with five tabs: Home, Stats, Sleep, Activity and Settings. Home shows a ring card
  with status, battery and Sync now.
- Settings is a short list of categories (You, Ring, Heart-rate logging, Notifications and
  background, Sync, Camera shutter, Appearance, Your data, Updates, About). Each opens its own page
  with a back arrow. On wide screens the list stays on the left and the page opens on the right.
- The Ring page shows connection and battery. The Sync page has Sync now and its result. The
  keep-alive notification and health alerts share the Notifications page.
- Restore and backup show their own result next to their buttons.

### Fixed

- Ring actions show a result again, as a snackbar: interval set, Reset, Check, Reconnect, ring
  clock, rename and switch ring, camera test, Re-show notification, backup, restore, export and
  health alert changes. A failed action offers Retry. While an action runs, its page shows a
  status line.
- A damaged packet from the ring no longer crashes the app during a sync. A steps record with an
  unreadable or impossible date is skipped and the sync carries on.
- After switching rings, the headers show the new ring at once. The old ring's battery level no
  longer stays on screen, and a sync that was running is stopped.
- A renamed ring keeps its name. Starting the app used to set the ring in use back to "R04".
- A failed ring clock is shown in the error colour again, with what to try.

### Added

- A saved ring can be removed in Settings, Ring. Halo asks first. Everything the ring measured
  stays. Removing the ring in use disconnects it, and no ring is used until you pick one.
- Repository baseline from CodePrint: contributing and security guides, `docs/pitfalls.md`,
  `.editorconfig`, `.gitattributes`, emulator and device scripts under `tools/`, and a Maestro
  launch smoke flow.
- Local Kiln CI runs unit tests and lint next to the debug build.

## [2.2]

### Added

- Full JSON backup and restore.
- Release signing setup (see `docs/RELEASING.md`).
- About screen with author card, feedback links, data notes and credits.
- In-app updater that checks GitHub Releases.

### Changed

- Relicensed under PolyForm Noncommercial 1.0.0.
- Rebranded from Ring Set to Halo.
