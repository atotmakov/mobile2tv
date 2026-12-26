# Validation

Install JDK 17 and Android SDK 36 with build tools 35.0.0. Run `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` then `.\gradlew.bat :app:installDebug` with a connected Android phone.

## Emulator tests

Start a Google APIs Pixel emulator with Wi-Fi enabled and run `.\gradlew.bat :app:connectedDebugAndroidTest`. Use a single emulator as the test target. The renderer test runs on Android SDK phone images whose model contains `sdk_gphone`. The tests serve synthetic HTML inside Android WebView and use a local SSDP and HTTP responder for AVTransport. They need no website login or TV.

## Manual device checks

1. On Wi-Fi with a DLNA MediaRenderer, search five times. Record detection time and model. Repeat with the TV off and Wi-Fi disabled to check recovery.
2. Paste a public HTTPS MP4 URL known to work on the TV. Select the TV. Verify that playback changes only after Cast. Record time until the picture appears. Repeat with another host.
3. Share a public page containing two MP4 video sources into Mobile2TV. Check both choices, edit the link and confirm stale sources disappear. Try a page with no video.
4. With two TVs present, run five casts alternating the destination. Check pause, resume, stop, and a failed request after disconnecting the TV. Confirm the other TV stays untouched.
5. Use synthetic links. Verify the app stores only the last cast input and logs no links or device details. Relaunch, check the field, tap Forget and relaunch again to confirm removal.

6. Open **Browse**, visit two pages, use Back, then close and verify that the prior controls are unchanged. Repeat while sharing a fresh URL from another browser. Check that only the newly shared URL remains and no cast starts.
7. Use **Browse Storyblocks** and open [Gentle Ocean Waves Texture Loop](https://www.storyblocks.com/video/stock/gentle-ocean-waves-texture-loop-352540639). Play the preview, tap **Find videos** and confirm the main clip appears without related thumbnails. Repeat with the shared and pasted detail URL. Cast and check the watermark and content on the TV.

## Evidence

On 2026-12-19 the sample page in signed-out desktop Edge showed a watermarked preview. Opening the player’s video in a separate tab showed a direct HTTPS MP4 under a CloudFront watermarks path. This verifies one desktop preview only. Browser script tests use synthetic players.

### Android emulator, 2026-12-19

Android 16 (API 36), Pixel 9 profile, 720 × 1600, WebView 133.0.6943.137. All five instrumentation tests passed twice on the final build. The second run took 20.8 seconds.

| Check | Result |
|---|---|
| Shared link and editing | A new share replaced the browser. A direct MP4 was selected. Editing cleared the selection and HTTP was rejected. |
| Navigation and selection | Back returned to the first page. Revisiting the second page offered its two MP4s including a script-added video, without the first page’s video. |
| Failure recovery | A failed page disabled scanning. Loading another page worked and a page without videos showed guidance. |
| Storyblocks-style fixture | A synthetic detail page selected the larger preview and omitted the smaller related video. |
| Simulated TV | The app discovered a local responder over SSDP. No playback commands preceded Cast. The responder received the expected URI and SetAVTransportURI, Play, Pause, Play and Stop in order. It did not play media. |

Manual checks also confirmed the empty discovery message and the Storyblocks shortcut. Live Storyblocks failed with `net::ERR_NAME_NOT_RESOLVED`. The emulator exposed two issues, a covered address bar and an enabled scan action on failed pages. Both were fixed and rechecked. Live site compatibility and physical TV playback remain open.

[Home](emulator/home.png) · [Simulated TV controls](emulator/playback-controls.png) · [Live Storyblocks load error](emulator/storyblocks-dns-error.png)

### Playback failure follow-up, 2026-12-19

The viewer reported that 0.1.0 found a physical TV but displayed the generic confirmation error. The original build discarded the failing command and any fault code. The cause remains unknown.

For 0.1.1, all 17 JVM tests, three browser script tests and six Android API 36 emulator tests passed. The mock TV returned HTTP 500 with UPnP 716 when receiving the link. The screen showed the code, kept the selection and sent no Play. On manual retry the same responder delayed acknowledgement by 3.5 seconds and received Play. JVM fixtures exercised a single MP4 metadata retry and refusal to replay ambiguous commands.

Repeat the cast on the physical TV with the original video and a known playable direct MP4. Record the failing action, code or timeout, and visible playback or prompt. Do not record signed URLs. Physical playback and live Storyblocks verification remain open.

### Link timeout follow-up, 2026-12-19

On 0.1.1 the viewer reported a timeout at Send video link. This locates the failure before Play. Whether the TV loaded the link is unknown.

Version 0.1.2 passed 18 JVM tests, three browser script tests and seven API 36 emulator tests. A simulated TV withheld the link response for the full timeout. The recorded sequence was one SetAVTransportURI, one GetMediaInfo and one Play. JVM fixtures verified that no Play follows a missing, empty, duplicated or mismatched URI or an unanswered query. Repeat on the physical TV and compare the same video with a direct MP4 from a second host.

### Phone relay, 0.2.0

The viewer identified a Samsung UE55J6390 and reported no visible change during the direct link timeout. The cause is unknown. The relay removes the TV’s need to fetch the source over HTTPS. It still requires the TV to accept DLNA commands and connect to the phone over the LAN.

23 JVM tests, three browser script tests and nine API 36 emulator tests passed. Local socket tests used a simulated upstream to check HEAD, GET, byte ranges, redirects, rejected clients and paths, cancellation and closure. Android verified a 256,000-byte partial response against synthetic bytes and the simulated renderer received a temporary MP4 URL. Stop closed the listening port. The direct-mode test still sent the original HTTPS URL.

On the Samsung, use **Stream through phone** on trusted Wi-Fi. Check the TV for a prompt, then note whether the phone reports a TV connection, actual data requests or a source failure. Check visible playback, seek, pause, resume and stop. Repeat with a different MP4 site. This physical check and playback of live Storyblocks previews remain open.

### Automatic reconnection, 0.2.1, 2026-12-22

The viewer reports working playback on the Samsung with intermittent stops and an internet connection warning. The failing network leg is unknown. The phone relay now retries interrupted upstream transfers while the local connection stays open.

30 JVM, three browser script and ten Android emulator tests passed. The simulated upstream ended a 256,000-byte seek response after 65,537 bytes. Android requested the remaining bytes starting at absolute offset 66,537. The test verified the complete response byte for byte. Other tests cover changed validators, ignored ranges, temporary and permanent HTTP errors, repeat interruptions, retry exhaustion and Stop.

Physical check still open. During a cast, briefly interrupt only the internet connection while keeping Wi-Fi and the TV connected. Watch for reconnection and check that playback continues from the same point. Confirm Stop during recovery ends the session. Android switching its default network has not been exercised on hardware.

### TV connection and playback monitoring, 0.2.2, 2026-12-22

The viewer reported that 0.2.1 played for 5–10 minutes on a Samsung UE55J6390 before the TV showed a network error and stopped. Mobile2TV was open with the screen on and showed no error.

Two socket tests failed on the original relay. A simulated TV paused reads for 23 seconds and received a truncated response. Closing the connection abruptly produced no phone status. With 0.2.2, the same slow reader received all 8 MiB byte for byte and a forced reset produced a disconnect status. A fresh TV request succeeded. Neither test identifies the cause of the Samsung popup.

34 JVM tests, three browser script tests and 15 API 36 emulator tests passed. The simulated renderer supplied a playback time of 00:06:25 and confirmed a playback error. The app requested the same video once and sent Seek for that time. Additional tests covered manual reconnect after a normal stop, changed media, opting out and Stop during recovery. The clock value was simulated. The 0.2.2 APK uses version code 6 and the same signing certificate as 0.2.1.

On the Samsung, leave **Stream through phone** and **Reconnect once** enabled. Play a video longer than 15 minutes with the app visible. Watch for the playback time near the top of the screen. If playback stops, record the phone's connection message and last time, whether automatic recovery ran and whether the TV resumed near that time. If the TV clears its video or reports a normal stop, try the manual button. Keep URLs and device addresses out of reports. Physical playback, seeking and the 15-minute check remain open.

### Wi-Fi and screen protection, 0.2.3, 2026-12-26

The viewer saw the phone report a Wi-Fi disconnect after 5–10 minutes. This identifies loss of the selected Android network. The earlier callback did not establish whether the radio was turned off or whether power saving caused the interruption.

34 JVM, three browser and 17 API 36 emulator tests passed. The emulator reported the active Mobile2TV Wi-Fi lock and screen flag during a cast and 12 lock acquisitions paired with 12 releases at the end. Tests checked activity recreation, source replacement, failed startup, Stop, manual reconnect, direct mode and simulated network loss while Wi-Fi remained enabled. The network loss test invoked the app's loss handler. The emulator radio stayed on. The signed APK uses version code 7 and the same signing certificate as 0.2.2.

Physical check still open. With **Stream through phone** enabled, keep the app visible and verify **Screen stays on · Wi-Fi lock held**. Leave the screen untouched for at least 15 minutes of playback. On a disconnect, record the Wi-Fi and Battery Saver message and the last playback time. After Stop, check that normal screen timeout behavior returns. Test with the same phone and Samsung UE55J6390.

### Last cast link, 0.2.4, 2026-12-26

34 JVM tests, three browser tests and 19 Android emulator tests passed. The debug APK uses version code 8 and the same signing certificate as 0.2.3.

The API 36 emulator used a synthetic Storyblocks page and a separate temporary MP4 URL. After matching TV feedback, a fresh activity restored the page and query with no TV selected or new commands. Forget cleared the field and a subsequent launch opened empty. The direct-mode test verified a rejected replacement retained the first link, a successful cast replaced it and a new ACTION_SEND took precedence without replacing the saved link.

The saved link is local to this installation. Links used only in earlier versions cannot be recovered. On a phone, cast once in this version, close the app, reopen it and look for **Last cast link**. To delete it, tap **Forget**.
