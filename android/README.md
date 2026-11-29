# ThorVault Android v0.12.30-alpha

Android builds bundle the local WebAssembly Pokémon engine. Main-series save formats span Generations 1–9, including PK8 (Sword/Shield), PA8 (Legends: Arceus), and PA9 (Legends: Z-A).

The `Build ThorVault development APK` workflow creates a separate debug app (`uk.snetwork.thorvault.debug`). For normal use, publish a `v*` Git tag after setting up the permanent signing secrets; `Publish signed ThorVault APK` attaches the stable-signed release APK to GitHub Releases.

ThorVault checks for APK releases and interface-only updates in Settings. Interface updates do not include the native Android bridge or the compiled Pokémon engine. See the repository's `RELEASE-AND-UPDATES.md` for permanent signing setup, data migration, and publishing instructions.
