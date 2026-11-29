# Build and update ThorVault with GitHub Actions

ThorVault now has separate development and release channels. You normally do not need to download APK artifacts from the Actions page. A published signed GitHub Release is detected inside the app under **Settings → ThorVault updates**.

## One-time signing setup

Before the first signed APK release, follow [RELEASE-AND-UPDATES.md](RELEASE-AND-UPDATES.md) to generate a permanent keystore and create the four GitHub Actions repository secrets. Do not commit the keystore. Keep a safe offline backup of it.

## Development APKs

Pushes to `main` trigger `Build ThorVault development APK`. It creates the `ThorVault-v0.12.31-alpha-DEBUG-APK` workflow artifact. These debug APKs are for testing only. They use the separate package ID `uk.snetwork.thorvault.debug` and are signed with a temporary runner debug key. Keep the signed `uk.snetwork.thorvault` app as your everyday installation; do not use the debug artifact as its update.

## Signed app releases

1. Increase `versionCode` and update `versionName` in `android/app/build.gradle.kts`.
2. Push the changes to `main`.
3. In GitHub, open **Releases → Draft a new release**, create a new `v*` tag (for example `v0.12.31-alpha`) targeting `main`, and publish it.
4. The `Publish signed ThorVault APK` workflow builds the local WebAssembly engine, signs the APK with the permanent key stored in Actions Secrets, verifies the APK signature, and attaches `ThorVault.apk` plus `thorvault-update.json` to the release.
5. On the AYN Thor, open **Settings → ThorVault updates → Check for app updates**. The app downloads and verifies the APK, then hands installation to Android. Confirm the installation in Android's package installer.

## Interface-only updates

A push that changes only `app/` web files triggers the interface-update workflow, not the APK build workflow. Changes to `app/index.html`, `app/android-bridge.js`, the web manifest, service worker or icon are automatically packaged by `Publish ThorVault interface update` when pushed to `main`. No APK is built by that workflow. In the app, use **Settings → ThorVault updates → Check for interface updates → Download and apply interface update**.

Native Android code, permissions, bridge changes, Gradle changes, and the compiled .NET/PKHeX WebAssembly engine still require a signed APK release. For the full security, setup and one-time migration notes, read [RELEASE-AND-UPDATES.md](RELEASE-AND-UPDATES.md).
