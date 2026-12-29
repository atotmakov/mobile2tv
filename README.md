# Mobile2TV

[![Android APK](https://github.com/atotmakov/mobile2tv/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/atotmakov/mobile2tv/actions/workflows/android.yml)

<img src="docs/home.png" width="205" align="right" alt="Mobile2TV home screen with video selection, TV discovery and casting controls">

Cast public MP4 videos from an Android phone to a DLNA TV. Share a link from another app, paste it, or find a video in the built-in browser. The phone can relay the video to an older TV that struggles to open HTTPS links.

## Cast a video

You need **Android 8.0 or newer** and a TV that supports DLNA remote playback. Connect the phone to Wi-Fi. The TV can use Wi-Fi or Ethernet on the same local network.

1. Paste or share an HTTPS link and tap **Find video**. For a page that loads its player with JavaScript, tap **Browse**, start the video and tap **Find videos**.
2. Select the video if the page offers several. Tap **Find TVs** and choose your TV.
3. Leave **Stream through phone** on for your first cast. Tap **Cast to TV** and accept any prompt on the TV.
4. Use **Pause**, **Resume** and **Stop** on the phone.

For a [Storyblocks clip](https://www.storyblocks.com/video/stock/gentle-ocean-waves-texture-loop-352540639), start the public watermarked preview before searching. The browser looks for the largest player to avoid selecting a related thumbnail.

<br clear="right">

## Install Mobile2TV

Open the [latest release](https://github.com/atotmakov/mobile2tv/releases/latest) and download the file ending in **-release.apk**. Its matching `.sha256` file contains the download checksum. If you installed a debug build, copy your saved link before uninstalling it. Android requires matching signing certificates for in-place updates.

For a newer development build, open [Android APK builds](https://github.com/atotmakov/mobile2tv/actions/workflows/android.yml), select a successful run on `main`, and download the **Mobile2TV-…-release-…** artifact. Extract the ZIP to find the APK and checksum. The signing job verifies the same certificate used for the v0.2.4 release APK.

## Choose how to stream

| | Through phone (default) | Direct |
|---|---|---|
| Who downloads the video | Phone over HTTPS | TV over HTTPS |
| What the TV receives | Temporary local HTTP link restricted to the selected TV’s IP address | Full media URL, including query parameters |
| Phone during playback | Keep Mobile2TV open on Wi-Fi | Needed for remote controls |
| Recovery | Source retries, playback monitoring and reconnect controls | Handled by the TV |

To change modes, stop the current cast and toggle **Stream through phone**. Use a trusted local network. The relay serves unencrypted HTTP and keeps no saved copy of the video. It closes on Stop, a new source or TV, a new search or share, Wi-Fi loss, or controller shutdown. It also expires after 15 minutes without a connection or six hours total.

### Connection recovery

- **Video site interrupted.** The phone retries up to five times with increasing delays. It resumes from the first missing byte when the site provides a matching range, file size and available validators. The retry budget resets after 30 seconds of continuous transfer.
- **TV stopped playback.** The phone checks the TV about every five seconds. By default it tries one automatic reconnect if the TV confirms an error on the same video and previously reported a position away from the end. For other stops, use **Reconnect at** or **Restart cast**. Some TVs cannot report a position or seek.
- **Phone lost Wi-Fi.** Rejoin the TV’s network and tap **Find TVs**. During a phone cast the app keeps the visible screen on and asks Android to maintain Wi-Fi. This uses extra battery. A Wi-Fi lock cannot prevent signal loss, and background playback is not guaranteed.

### Last cast link

Mobile2TV remembers one original page or direct link in private app storage, including any query parameters. Tap **Forget** to remove it. The next launch fills the field without loading the site or starting playback. A new share takes priority.

Phone mode saves the link after Play is accepted and the TV receives data or reports playback. Direct mode uses the Play acknowledgement. A draft or rejected cast leaves the previous link intact.

## Troubleshooting

| Symptom | What to check |
|---|---|
| No TVs found | Enable DLNA remote playback. Check that the network allows devices to reach each other and IPv4 SSDP discovery is available. |
| TV found but the screen stays blank | Look for a permission prompt. Try phone mode with a known compatible MP4. A successful command only confirms the TV accepted it. |
| No video found | Try **Browse** and start the player. The static reader checks up to 2 MB of HTML and offers up to 32 sources. |
| Site refuses playback | Reopen the original page to refresh an expired link. The app does not forward login cookies. |

The TV must support the audio and video codecs. Mobile2TV does not transcode, mirror the screen, handle DRM or adaptive playlists, or sign in to protected players. Cookies and DOM storage are disabled in the in-app browser. When reporting a problem, include the TV model, app version and error message. Omit private links and query strings.

## Build and test

Use JDK 17, Android SDK platform 36, Build Tools 35.0.0 and Node.js 22 for the browser tests. Configure `ANDROID_HOME` or set the SDK location in Android Studio.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
node --test app/src/test/js/browser-scan.test.mjs
```

In Windows PowerShell, replace `./gradlew` with `.\gradlew.bat`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

[GitHub Actions](.github/workflows/android.yml) runs the browser and debug JVM tests on pushes, pull requests and manual runs. Debug APKs are available for 14 days and use temporary debug keys.

### Signed builds on GitHub Actions

Push to `main` or choose **Actions → Android APK → Run workflow** on `main`. These runs also test and build the release variant. A separate runner signs the unsigned APK, checks the package, signature and alignment, then uploads the signed APK and checksum for 30 days. The unsigned intermediate expires after one day. Publishing a GitHub Release remains a separate step.

The repository's `release` environment allows deployments only from the `main` branch. It holds two Actions secrets, `ANDROID_KEYSTORE_BASE64` for the Base64-encoded PKCS#12 keystore and `ANDROID_KEYSTORE_PASSWORD` for its password. The signing key alias is `mobile2tv`. Only the signing step receives these secrets. Keep an independent secure backup of the keystore and password. Never commit either file.

For Android UI and network tests, start a Google APIs Pixel emulator with Wi-Fi enabled and run `./gradlew :app:connectedDebugAndroidTest`. The tests use a simulated DLNA renderer and local web fixtures. See the [validation notes and physical TV checks](specs/001-cast-web-video/quickstart.md).

## Project notes

The app uses Kotlin, Jetpack Compose and OkHttp. The [Android source](app/src/main/java/app/mobile2tv) includes SSDP discovery, AVTransport control and a Wi-Fi-bound video relay.

The repository includes the Spec Kit [constitution](.specify/memory/constitution.md), [feature specification](specs/001-cast-web-video/spec.md), [plan](specs/001-cast-web-video/plan.md), [DLNA contract](specs/001-cast-web-video/contracts/dlna.md) and [tasks](specs/001-cast-web-video/tasks.md).

To select the feature from a fresh checkout, run this in PowerShell.

```powershell
$env:SPECIFY_FEATURE = '001-cast-web-video'
.\.specify\scripts\powershell\check-prerequisites.ps1 -Json -RequireTasks -IncludeTasks
```
