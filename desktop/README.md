# FocusFlow Desktop

Tauri 2 desktop shell for macOS and Windows wrapping the FocusFlow web build (`web/`).

## Build

Install Node.js 24+, a stable Rust toolchain and the platform Tauri prerequisites (Xcode Command Line Tools on macOS, WebView2 and MSVC Build Tools on Windows, or WebKitGTK 4.1, `libxdo-dev`, `libayatana-appindicator3-dev` and `librsvg2-dev` on Ubuntu).

```sh
cd web && npm ci
cd ../desktop && npm ci
```

`npm run build` builds `../web` with `VITE_NATIVE=tauri` and `VITE_API_ORIGIN=https://focusflow.ysntrkc.dev` (override `VITE_API_ORIGIN` in the environment for a different backend) and then runs `tauri build`.

For a local installer without updater artifacts, run the command for your platform from `desktop/`.

```sh
# macOS universal (requires the aarch64-apple-darwin and x86_64-apple-darwin Rust targets)
npm run build -- --target universal-apple-darwin --bundles app,dmg --config '{"bundle":{"createUpdaterArtifacts":false}}'

# Windows (NSIS)
npm run build -- --bundles nsis --config '{"bundle":{"createUpdaterArtifacts":false}}'
```

### Rust checks

```sh
cd desktop/src-tauri
cargo fmt --check
cargo clippy -- -D warnings
cargo test
```

### Regenerating icons

App bundle icons in `src-tauri/icons/` are generated from `web/public/icon.svg`:

```sh
cd desktop
npx tauri icon ../web/public/icon.svg
node scripts/generate-tray-icons.mjs
```

## Installing unsigned builds

Release installers are distributed without Apple Developer ID or Windows code signing. Tauri signs updater artifacts with its own key.

- **macOS (`.dmg`)**: Drag **FocusFlow.app** into Applications and open it once. When macOS blocks the unverified developer, open **System Settings → Privacy & Security** and click **Open Anyway** (or run `xattr -dr com.apple.quarantine /Applications/FocusFlow.app`).
- **Windows (NSIS `.exe`)**. Run the installer. If Microsoft Defender SmartScreen prompts, click **More info → Run anyway**. Test notifications by opening FocusFlow from the installed Start menu shortcut, which registers the AppUserModelID Windows uses to deliver notifications.

If macOS refuses an in-place update, quit FocusFlow from the menu bar, download the new universal `.dmg` from the GitHub Release, and drag **FocusFlow.app** into Applications. Choose **Replace**, then reopen the app. Use **Open Anyway** if Gatekeeper prompts. Replacing the app bundle preserves the refresh token in the app data directory.

## Secret storage trade-off (macOS)

On Windows, the rotating refresh token is stored in Windows Credential Manager (`focusflow` / `refresh`) via the `keyring` crate.

On macOS, because the app is unsigned, storing a secret in the login keychain binds its ACL to the ad-hoc code hash, which changes on every rebuild and causes macOS to prompt for the keychain password after every update. Until macOS builds are signed with a stable Developer ID, macOS stores the refresh token in a `0600` file (`refresh-token`, written atomically) inside the app data directory.

## Desktop features

Closing the main window hides it in the menu bar or system tray while the timer keeps running. Use **Çıkış** in the tray menu to quit.

- **Start at login** is off by default. Enable it in **Ayarlar → Masaüstü** to start FocusFlow in the tray with the main window hidden.
- **Mini timer** is an always-on-top window that shows the countdown and current task. Open **Mini zamanlayıcı** from the tray menu or use the button on the timer. Drag it to move it, use **Aç** to open the main window, or click **×** to close the mini window.
- **Idle detection** asks whether to count time away from the keyboard and mouse during a focus. Choose **Say** to keep the time or **Çıkar** to remove it. The default threshold is 10 minutes. In **Ayarlar → Masaüstü**, choose 5, 10, 15 or 30 minutes, or **Kapalı**.
- **Global shortcuts** can be changed or reset in **Ayarlar → Masaüstü**. The defaults are `⌘⌥⇧F` on macOS and `Ctrl+Alt+Shift+F` on Windows to start, pause or resume focus, and `⌘⌥⇧N` on macOS and `Ctrl+Alt+Shift+N` on Windows to open quick capture. If another app owns a shortcut, FocusFlow reports the conflict in settings.

## Auto-updates

FocusFlow checks [the desktop update feed](https://focusflow.ysntrkc.dev/desktop/latest.json) at launch and every six hours. When an update is available, choose **Yükle ve yeniden başlat** in **Ayarlar → Masaüstü**. Installation is available when the timer is idle. The updater verifies the download against the public key in `src-tauri/tauri.conf.json`.

### Publish a release

Desktop and Android share one version and one GitHub Release, also when only one of them changed. It must be higher than the last one.

1. Set the same version in `desktop/package.json` and `desktop/package-lock.json` (`npm version <X.Y.Z> --no-git-tag-version` in `desktop/`), `desktop/src-tauri/Cargo.toml`, `desktop/src-tauri/Cargo.lock` (updated by the next `cargo` run), `desktop/src-tauri/tauri.conf.json` and `appVersion` in `mobile/gradle.properties`. A desktop test fails when they differ. Merge it.
2. Push the tag `vX.Y.Z` on that commit. The Release workflow runs the desktop and mobile checks, then builds one draft GitHub Release named "FocusFlow X.Y.Z" with the `.dmg`, the `.exe`, the signed updater files and the signed APK.
3. When every job is green, add what changed above the download table in the draft and try the files. Publish it as the latest release. Installed Android apps offer the version from then on.
4. Desktop apps update from the feed on the server, not from GitHub. From your checkout, with an authenticated `gh` session, Python 3 and SSH access with `sudo` on the server, publish the feed. The dry run writes `./desktop-publish-<version>/latest.json` for review. The second command publishes the artifacts and feed over SSH (default host `ubuntu-server`, configurable with `FOCUSFLOW_HOST`).

```sh
deploy/publish-desktop.sh v0.5.0 --dry-run
deploy/publish-desktop.sh v0.5.0
```

The script publishes the versioned files to `/var/www/focusflow-desktop/`, replaces the feed atomically, checks the version over HTTPS, and keeps the two most recently published versions.

### Updater signing key

In the repository's **Settings → Secrets and variables → Actions**, store the private key contents in `TAURI_SIGNING_PRIVATE_KEY` and its password in `TAURI_SIGNING_PRIVATE_KEY_PASSWORD`. The Release workflow passes both only to the tag build. Keep a mode-`0600` copy of the private key on the owner's machine and never commit it or its password.

To generate a replacement key pair, run the following from `desktop/` with a new filename outside the repository. Enter a password when prompted.

```sh
mkdir -p "$HOME/.tauri"
npx tauri signer generate -w "$HOME/.tauri/focusflow-next.key"
chmod 600 "$HOME/.tauri/focusflow-next.key"
```

Replace `plugins.updater.pubkey` in `src-tauri/tauri.conf.json` with the new public key and update both repository secrets before tagging. Installed copies trust the old public key and will reject updates signed by the replacement key. Users must reinstall from the new `.dmg` or NSIS `.exe` to receive updates again.

### One-time server setup

On the existing server, create the desktop directory and install the updated nginx site. Run these commands on the server from the repository checkout. Preserve any server-specific Certbot settings when installing the site.

```sh
sudo install -d -m 755 /var/www/focusflow-desktop
sudo install -m 644 deploy/nginx-focusflow-headers.conf /etc/nginx/snippets/focusflow-headers.conf
sudo install -m 644 deploy/nginx-focusflow.conf /etc/nginx/sites-available/focusflow.conf
sudo nginx -t && sudo systemctl reload nginx
```

On a fresh host, `deploy/server-bootstrap.sh` creates the directory and installs the site as part of setup.
