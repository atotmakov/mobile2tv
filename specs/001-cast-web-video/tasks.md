# Tasks: Cast web video

Paths below use main = app/src/main/java/app/mobile2tv and test = app/src/test/java/app/mobile2tv.

## Phase 1 — Setup
- [x] T001 Configure Gradle wrapper, settings.gradle.kts and app/build.gradle.kts.

## Phase 2 — Foundation
- [x] T002 Add Wi-Fi and share declarations in app/src/main/AndroidManifest.xml and bounded HTTP in main/Network.kt.

## Phase 3 — US1 Direct cast (P1)
Independent check: choose a discovered renderer and send one MP4.
- [x] T003 [P] [US1] Test endpoint validation, XML and command order in test/DlnaTest.kt.
- [x] T004 [P] [US1] Test direct links and credentials in test/MediaTest.kt.
- [x] T005 [US1] Implement media validation in main/Media.kt, SSDP and SOAP in main/Dlna.kt.
- [x] T006 [US1] Add choices, explicit casting and retry in main/CastModel.kt and main/MainActivity.kt.

## Phase 4 — US2 Share pages (P2)
Independent check: share a page with two files and one with none.
- [x] T007 [US2] Add page fixtures in test/MediaTest.kt and source extraction in main/Media.kt.
- [x] T008 [US2] Handle Android shares and invalidate old results in main/MainActivity.kt and main/CastModel.kt.

## Phase 5 — US3 Playback controls (P3)
Independent check: exercise the three transport actions and a failed response.
- [x] T009 [US3] Test command mapping in test/DlnaTest.kt and implement controls in main/Dlna.kt, main/CastModel.kt and main/MainActivity.kt.

## Phase 6 — Validation
- [x] T010 Run unit tests and build a debug APK. Document scope and usage in README.md.
- [ ] T011 Record physical TV results in specs/001-cast-web-video/quickstart.md.

## Phase 7 — US4 In-app browsing (P1)
Independent check: navigate between pages, find current videos and return to the same TV picker.
- [x] T012 [US4] Test browser candidates in test/MediaTest.kt and validate them in main/Media.kt.
- [x] T013 [US4] Add HTTPS browsing, navigation and current-page video search in main/Browser.kt.
- [x] T014 [US4] Connect both entry paths to main/MainActivity.kt and main/CastModel.kt and verify the build.
- [x] T015 [US4] Verify browsing and navigation on Android using specs/001-cast-web-video/quickstart.md. Passed on API 36 with local WebView fixtures.
- [x] T016 [US4] Add Storyblocks entry and main preview selection in main/Browser.kt and main/MainActivity.kt. Test with app/src/test/js/browser-scan.test.mjs and test/MediaTest.kt.
- [ ] T017 [US4] Check SC-007 on a phone and TV and record results in specs/001-cast-web-video/quickstart.md.

## Phase 8 — US1 and US3 TV discovered but cast fails
- [x] T018 Reproduce explicit TV rejections and ambiguous responses in test/DlnaTest.kt and the emulator renderer.
- [x] T019 Handle playback timeouts, conditional MP4 metadata and actionable errors in main/Dlna.kt and main/CastModel.kt.
- [x] T020 Verify recovery on the emulator, build the debug update and record the hardware report in quickstart.md.

## Phase 9 — US1 Timeout sending the video link
- [x] T021 Test a missing SetAVTransportURI reply with matching, mismatched and unavailable status.
- [x] T022 Send MP4 details first and verify the selected URI after a timeout without replaying SetAVTransportURI.
- [x] T023 Exercise the timeout on the emulator and verify the signed update.

## Phase 10 — US5 Phone relay
- [x] T024 Test the local server with real sockets, byte ranges, access restrictions and cancellation.
- [x] T025 Implement bounded phone streaming, Wi-Fi binding and session cleanup.
- [x] T026 Connect route selection, playback controls and status to the relay.
- [x] T027 Test on Android and verify the signed APK.
- [ ] T028 Confirm playback and seeking on the physical Samsung UE55J6390.

## Phase 11 — US5 Automatic reconnection
- [x] T029 Reproduce connection failures, temporary HTTP errors and truncated transfers with deterministic sources.
- [x] T030 Resume the phone download within the TV request, validate ranges and cancel on shutdown.
- [x] T031 Keep the relay on the selected Wi-Fi network during a default network change.
- [x] T032 Test on Android, verify the update and document limits.

## Phase 12 — US5 TV disconnects during playback
- [x] T033 Reproduce a long reader pause, abrupt TV socket close and playback error after five minutes with controlled fixtures.
- [x] T034 Tolerate longer TV buffering and distinguish interrupted transfers from source failures.
- [x] T035 Show live playback status and let the viewer include one guarded reconnect in a phone cast. Offer manual recovery.
- [x] T036 Verify the Android workflow, signed build and test results.
- [ ] T037 Check an uninterrupted 15-minute cast and recovery on Samsung UE55J6390.

## Phase 13 — US5 Keep Wi-Fi awake during phone casts
- [x] T038 Test a phone cast, interruption, cleanup, recovery and direct mode on Android.
- [x] T039 Hold a Wi-Fi lock and active Wi-Fi request only for the selected phone cast. Keep the visible screen awake and release resources on teardown.
- [x] T040 Show protection status and distinguish disabled Wi-Fi from loss of the selected network.
- [x] T041 Run regression tests, verify the signed update and document results.
- [ ] T042 Verify continuous Wi-Fi and playback past 15 minutes on the viewer’s phone and TV.

## Phase 14 — US6 Reuse the last cast link
- [x] T043 Test direct and page links, rejected casts, new shares and forgetting across launches.
- [x] T044 Save the last eligible source, restore it to the field and provide Forget.
- [x] T045 Verify regression tests, signed APK and launch behavior.

## Dependencies and strategy
Complete setup and foundation first. T003 and T004 can run in parallel. Deliver the direct cast first, then add page sharing and controls in order as they share UI files. Verify each story independently before claiming hardware support.
