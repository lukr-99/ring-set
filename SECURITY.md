# Security

## Supported versions

Only the latest release receives fixes. The in-app updater (Settings, Updates) installs it.

## Reporting

Report a vulnerability privately through GitHub: the repository's **Security** tab, then
**Report a vulnerability**. Please do not open a public issue for an active vulnerability.

## Trust boundaries

- **The ring (Bluetooth LE).** The app connects to one configured ring address and to rings the
  user adds. The app does not add its own authentication on top of the ring's protocol, so treat ring data as unauthenticated input and parse it
  defensively.
- **No account and no cloud.** Health data stays on the phone. The app only uses the network to
  ask GitHub Releases for updates.
- **Data at rest.** Health history is in the app's private storage (Room database, settings and
  `ring_*.csv`). Debug builds are debuggable, so `adb run-as` can read that data. Release builds
  are not debuggable.
- **Export and backup.** The Share sheet and the JSON backup write health data to wherever the user
  sends it. The backup file is not encrypted. Restoring a backup replaces local data.
- **Updater.** It downloads an APK from the GitHub release of this repository and hands it to the
  system installer, which accepts it only when it is signed with the same key as the installed app.
- **Secrets.** The release keystore and `keystore.properties` are never committed (see
  [docs/RELEASING.md](docs/RELEASING.md)). The ring's address is supplied at build time.

## Recovery

- **Lost or compromised release key:** generate a new key and publish it as a manual reinstall,
  because the old signature can no longer update the app in place. Export data first.
- **Bad update:** reinstall the previous release APK. If the signing key differs, follow
  [docs/pitfalls.md](docs/pitfalls.md) to keep the data.
- **Restore data:** Data tab, Backup and restore. See [README.md](README.md#your-data).
- **Delete data:** clear the app's storage in Android settings, or uninstall.
