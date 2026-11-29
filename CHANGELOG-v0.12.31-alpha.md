# ThorVault v0.12.31-alpha

## Android and controller fixes

- JSON Vault import now uses Android's system document picker and reads the selected backup through the Storage Access Framework.
- JSON Vault export now uses Android's system save picker instead of relying on unsupported WebView Blob downloads.
- Before importing a JSON backup, Android stores a recovery copy of the current Vault in app-private recovery storage.
- Selecting an occupied Pokémon slot restores focus to that same grid slot after the box manager re-renders, so D-pad/joystick navigation remains in the grid.
- Radio inputs now display a clear hollow/filled state. Checkboxes use a clear empty/filled tick state. The current screen source contains checkboxes rather than actual radio controls, so the radio style is ready for any radio inputs used in future controls.

## Server and Docker fixes

- Server test now reports an authentication token mismatch directly instead of swallowing the failed client-registration request and failing later on a snapshot request.
- Server package version is aligned to `0.12.31-alpha`; API remains version `1`, compatible with the app.
- Docker image tag is aligned to the release version.
- The duplicate `server/docker-compose.yml` now builds from the repository root instead of treating `server/` as the build context.
- Docker Compose fails early when `THORVAULT_TOKEN` is missing.
- Docker deployment documentation now correctly describes the persistent named volume `thorvault-data` and the published host port `8770`.

## Version

- Android `versionCode`: `1231`
- Android `versionName`: `0.12.31-alpha`
- API: `1`

## Validation

- JavaScript syntax checks passed for the app inline script, Android bridge and service worker.
- Python syntax check passed for `server/server.py`.
- Source and bundled Android web assets match after `scripts/sync-web-assets.sh`.
- Both Docker Compose files parse as YAML.
- Local server smoke test verified public health, HTTP 401 for a wrong token, and HTTP 200 with the configured token.
- A complete Android Gradle build and AYN Thor hardware test have not been run in this environment; use GitHub Actions for Android build verification and test file picker/controller behaviour on the device before the permanent signed release.
