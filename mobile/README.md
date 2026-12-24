# FocusFlow for Android

Kotlin Multiplatform core (`shared/`), Compose screens (`ui/`) and the Android application (`androidApp/`). Needs Android 10 or later. Design: [§3.13](../docs/focusflow-design.md).

## Install

1. On the phone, open [the releases page](https://github.com/ysntrkc/focusflow/releases) in the browser and download `focusflow-<version>.apk` from the newest **FocusFlow Android** release.
2. Open the downloaded file. The first time, Android asks to allow installs from the browser: open **Settings** from that message, turn on **Allow from this source** and go back.
3. Tap **Install**. If Play Protect warns about an unknown developer, choose to install anyway.

A test (debug) build has another signature. Uninstall it first; what it has not sent to the server yet is lost.

**Updates**: the app shows **Yeni sürüm** when a newer release is out. Tap **İndir** and open the downloaded file; your data and sign-in stay.

## Build and test

Needs JDK 21 and an Android SDK (`sdk.dir` in `local.properties`, or `ANDROID_HOME`).

```sh
cd mobile
./gradlew check assemble
./gradlew :androidApp:installDebug
```

## Phone messages

A timer started on the web or the desktop reaches the phone through Firebase Cloud Messaging ([§3.15](../docs/focusflow-design.md)). The server hands the Firebase project to the app, so the APK needs no file of its own. Once per server:

1. In the [Firebase console](https://console.firebase.google.com/) create a project (Analytics is not needed) and add an Android app with the package name `dev.ysntrkc.focusflow`. Download `google-services.json` and skip the remaining steps.
2. Under **Project settings → Service accounts**, choose **Generate new private key**. This file is secret; never commit it.
3. Run `deploy/push-credentials.sh google-services.json <key file>.json` from a machine that can reach the server. It copies both files, restarts the api and says whether messages are on. Then delete the downloaded key.

To replace a key, generate a new one, run the script again and delete the old key in the Google Cloud console.

## Release

Once, on the owner's machine: `deploy/android-keystore.sh` creates the signing key in `~/.focusflow/` and stores it in the repository secrets `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD`. Back up both files offline. Android accepts an update only with the same key, so without it every user has to uninstall and reinstall. Running the script again sets the secrets from the existing key; it never replaces the key.

For each version:

1. Raise `appVersion` in `mobile/gradle.properties` and merge it.
2. Push the tag `android-v<appVersion>` on that commit.
3. The Mobile workflow runs the checks and attaches the signed APK to a draft GitHub Release. Try it on a phone, edit the notes and publish. Installed apps offer the version within about six hours of use.
