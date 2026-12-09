# Changelog

All notable changes to Halo. Rename `[Unreleased]` to `[X.Y.Z]` (matching `versionName` in
`app/build.gradle.kts`) when you cut a release.

## [Unreleased]

### Changed

- New navigation with five tabs: Home, Stats, Sleep, Activity and Settings. The Data, Ring,
  Control and You tabs are now sections of one Settings page, with jump chips on phones and a
  section list on wide screens. Home shows a ring card with status, battery and Sync now.

### Added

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
