# Publishing signed desktop updates

Checks are off by default. Desktop Settings can check manually or check at launch and every 24 hours while running. Automatic mode holds one verified download in memory. Installation needs the user to choose Install and restart. Wait for file transfers to finish. An interrupted download or restart requires another check. Android checks the latest release on app resume at most once a day if enabled. Android installs remain manual.

## Release steps

1. Keep the Tauri updater private key and its matching public key together in a backed-up, access-controlled location. On the original build machine the files are under the ignored project directory `.local` as `update.key` and `update.key.pub`. Only the public key is in the app configuration. For a fork, generate your own pair and change the public key, endpoint, allowed asset path, Android links and release script. A fork cannot update existing installations signed with a different key.
2. Set a new version in the workspace. Produce the final universal Unify.app with both architectures. Use a stable macOS developer identity and notarize before public distribution. The local ad hoc build is for testing. Updater signatures are separate from Apple signing.
3. From the repository root run `bash scripts/mac-update.sh /absolute/path/to/Unify.app /absolute/path/to/new-assets`. The script uses the local key by default. Set `TAURI_SIGNING_PRIVATE_KEY_PATH` for another location, with its public sibling at the same path plus `.pub`. Use Tauri's password environment variable if needed.
4. Upload `Unify.app.tar.gz` and `latest.json` together as GitHub Release assets tagged `vX.Y.Z` on the configured repository. Keep the release in draft until verified. The local script never publishes. For Windows, build and sign NSIS using the same version and updater key, then add the Windows URL and signature under the matching platform in the same manifest. The Mac script only creates Mac entries. Android releases need a consistently signed APK.
5. Test an upgrade on a spare installation, including a disconnected network, rejected signature, wrong version, transfer in progress and retained pairing. No published feed means the check shows a feed error. A private GitHub repository requires a separately accessible feed.

See [Tauri updater documentation](https://v2.tauri.app/plugin/updater/).
