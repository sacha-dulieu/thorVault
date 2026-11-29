# Nintendo Switch save scanning notes (v0.12.29-alpha)

ThorVault scans save files, not installed ROM/NSP/XCI game packages. For Switch emulators the actual save file is often named `main`. Add the emulator save-data folder (or an exported save folder), not only the ROM library folder.

The scanner now accepts a `main` file when its scanned path contains a supported Pokémon base or update title ID, even if the selected SAF folder is already the per-game folder and therefore the visible path does not include an emulator name or a literal `save` directory.

Supported title-ID detection includes:

- Pokémon Sword: `0100ABF008968000` and update `0100ABF008968800`
- Pokémon Shield: `01008DB008C2C000` and update `01008DB008C2C800`
- Pokémon Legends: Arceus: `01001F5010DFA000` and update `01001F5010DFA800`
- Pokémon Legends: Z-A: `0100F43008C44000` and update `0100F43008C44800`

If the emulator has replaced the title ID with an opaque save-index ID, the scanner cannot infer the game just from a file named `main`. In that case, select a higher-level folder whose path retains the game ID/name, or provide an export that includes a game-named folder. Emulator-specific save-index parsing is a separate future enhancement.

Suggested device test:

1. Add the Switch emulator's save folder as a ThorVault scan location and make sure it is readable.
2. Scan the parent save directory first. If it produces no result, select the individual game save folder and scan again.
3. Check that the relative path or folder name contains the title ID above, or a name such as `Pokémon Sword`, `Arceus`, or `Legends Z-A`.
4. Open only a backup copy of the save. Confirm the engine detects the matching game and expected native format (`PK8`, `PA8`, or `PA9`).

The title IDs were checked against public Switch title listings / game metadata. Actual on-device discovery still depends on the emulator's save layout and Android folder permissions.

On Android 11 and later, the Storage Access Framework cannot grant a normal app access to another app’s `Android/data/` or `Android/obb/` directories. If the emulator keeps the live save there, use its own export/backup function to copy the save to a normal user-accessible folder such as Documents or Downloads, then add that exported folder to ThorVault. See the Android Developers documentation: https://developer.android.com/about/versions/11/privacy/storage
