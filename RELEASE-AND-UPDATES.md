# ThorVault signed releases and in-app updates

ThorVault now has two update channels:

- **Signed APK releases:** required for Android Java/native code, permissions, the Android bridge, Gradle configuration, and the compiled .NET/PKHeX WebAssembly engine.
- **Interface-only web updates:** HTML, CSS (embedded in the page), JavaScript, the web manifest, service worker, and icon can be delivered through the rolling `web-latest` GitHub Release without making a new APK. The app verifies the downloaded ZIP with SHA-256, extracts only the five allow-listed web files into an app-private directory, and serves them ahead of the bundled copies. It keeps the bundled APK assets as fallback.

The web-update checksum protects against corrupted downloads. It is not a separate cryptographic signature; HTTPS and the trusted ThorVault GitHub repository/release workflow are the source of trust. Do not give untrusted people write access to the repository or its Actions secrets.

## One-time setup: permanent Android signing key

**Do this before publishing the first signed release.** Never commit or upload the keystore to the repository. Keep an encrypted offline backup: losing this key means Android will refuse future in-place updates signed with a different key.

On Windows PowerShell, with Java `keytool` available:

```powershell
keytool -genkeypair -v -keystore "$env:USERPROFILE\thorvault-release.jks" -alias thorvault -keyalg RSA -keysize 4096 -validity 10000 -storetype JKS
```

Choose a strong keystore password and key password. Keep them in a password manager. To copy the keystore as Base64 for a GitHub secret:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\thorvault-release.jks")) | Set-Clipboard
```

In the GitHub repository, open **Settings → Secrets and variables → Actions → New repository secret** and create these four secrets:

| Secret name | Value |
|---|---|
| `THORVAULT_KEYSTORE_BASE64` | Base64 text copied from the PowerShell command |
| `THORVAULT_KEYSTORE_PASSWORD` | Keystore password |
| `THORVAULT_KEY_ALIAS` | `thorvault` |
| `THORVAULT_KEY_PASSWORD` | Key password |

The release workflow restores the keystore only inside the temporary GitHub runner, signs the APK, verifies its signature, calculates SHA-256, and publishes `ThorVault.apk` plus `thorvault-update.json` to a GitHub Release. The keystore is not uploaded as an artifact.

## Important one-time migration from previous debug APKs

Earlier ThorVault APKs were built with GitHub's temporary debug signing key. Debug keys on hosted runners are not stable between runs. The first APK signed with this permanent release key generally **cannot update the debug-installed app over the top**; Android will reject the signature mismatch.

Before switching:

1. In ThorVault, open **Backup → JSON backup → Export local vault** and save the JSON somewhere safe.
2. Also use **Sync Vault now** if your self-hosted backup server is configured and reachable.
3. Keep copies of any important game save files separately. ThorVault's app-private data and local browser storage may be removed by uninstalling.
4. Uninstall the old debug build once, install the first signed `ThorVault.apk`, and use **Backup → Import JSON** to restore your local Vault.
5. Re-select remembered game-save folders if Android revoked their persisted folder permissions during uninstall.

After that migration, every signed APK release made with this same key can install over the existing app while retaining app data. Do not switch to another keystore. A GitHub Actions debug APK remains for development only. The debug build uses the separate package ID `uk.snetwork.thorvault.debug`, so it can sit beside the permanent release app and cannot replace it. Use only the signed release APK for your everyday ThorVault installation.

## First signed release for this migration

The source in this update milestone is `versionCode = 1230` and `versionName = "0.12.30-alpha"`. The first permanent signed APK must be built from this version (or a later one), so its version code is higher than the previous installed baseline. After you add all four GitHub Actions secrets, publish the tag `v0.12.30-alpha` targeting the commit that contains this source. The `Publish signed ThorVault APK` workflow then creates the first permanently signed APK. Do not install the development/debug artifact as your main app; it uses a separate `.debug` package ID.

## Publishing an APK release

1. Update `versionCode` (always increase it) and `versionName` in `android/app/build.gradle.kts`.
2. Commit and push the changes to `main`.
3. In GitHub, open **Releases → Draft a new release**.
4. Create a new tag matching the app version, for example `v0.12.30-alpha`, targeting `main`.
5. Publish the release. The `Publish signed ThorVault APK` workflow runs on the new `v*` tag, builds the engine and signed APK, and attaches `ThorVault.apk` and `thorvault-update.json` to that release.
6. After the workflow completes, the app can discover the new release through **Settings → ThorVault updates → Check for app updates**.

Do not reuse a version tag. Every APK needs a higher `versionCode`.

## Publishing an interface-only update

1. Edit files in `app/` (for example, `app/index.html` or `app/android-bridge.js`). Keep the Android native bridge contract compatible with the installed APK.
2. Commit and push to `main`.
3. `Publish ThorVault interface update` automatically packages the five web assets and replaces the assets in the rolling `web-latest` prerelease. A web-only change does not trigger the APK build workflow and does not build an APK.
4. On the AYN Thor, open **Settings → ThorVault updates → Check for interface updates → Download and apply interface update**. Automatic checks are enabled by default.

The updater accepts only these web files: `www/index.html`, `www/android-bridge.js`, `www/manifest.webmanifest`, `www/service-worker.js`, and `www/icon.svg`. Native code and `engine/` WebAssembly changes are not included. Changes to the Pokémon parsing/conversion engine still require a signed APK release.

## What happens on the device

- APK updates are downloaded to the app cache, SHA-256 checked, and opened through Android's package installer. Android may ask once for **Allow from this source**. You must confirm the install in the Android installer; normal apps cannot silently update themselves.
- Web assets are SHA-256 checked, extracted into an app-private staging folder, validated against an allow-list, and activated together. The app then reloads the interface. If no update is installed, the APK's bundled assets remain available.
- The app checks for both channels automatically at startup by default; manual check buttons are also available in Settings. The separate development APK workflow runs for Android/engine changes or when manually started; web-only changes do not start it.
