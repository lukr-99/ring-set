# Contributing

## Local verification

Run these from the repository root. They need a JDK 17 or newer and the Android SDK
(`ANDROID_HOME` or `local.properties` with `sdk.dir`).

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug
```

The same three tasks run in CI. On this PC CI runs locally through Kiln (Docker Desktop must be
running):

```powershell
& "$env:LOCALAPPDATA\Programs\Kiln\kiln.exe" run .kiln/workflows/ci.yml --repo .
```

Quote the Kiln run id in the pull request. GitHub Actions minutes for private repositories are used
up, so the repository has no `.github/workflows`.

### Lint baseline

`app/lint-baseline.xml` records the lint findings that existed when CI was added. Lint fails only on
new findings. When you fix old ones, regenerate the file in the same commit. Do not add new findings
to it just to get green.

### Without a phone

Use an emulator for start-up checks and Maestro flows (see CodePrint's
`docs/android-agent-workflow.md`):

```powershell
.\tools\agent-doctor.ps1
.\tools\emulator.ps1 start -DisableAnimations
.\tools\ui-check.ps1 -PackageName com.krejci.halo -Flow .maestro
```

The emulator has no Bluetooth ring, so BLE paths still need the real phone and ring.

## Change shape

- Keep each commit to one coherent behavior or repository change.
- Use Conventional Commits: `type(optional-scope): imperative summary`.
- Keep required tests and documentation with the behavior they protect.
- Add a line to `CHANGELOG.md` under `[Unreleased]` for anything a user would notice.
- Do not commit generated builds, secrets, signing files, local SDK paths, or device identifiers.
  The ring address comes from `RING_MAC` or `local.properties`, never from the repository.

## Pull requests

State the outcome, verification, screenshots for UI work, data and migration impact, and rollback or
recovery for risky delivery changes. Pull requests are reviewed before they are merged, and the
project board item is listed as `GoalMaker: <item id>`.
