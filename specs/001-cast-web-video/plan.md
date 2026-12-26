# Implementation Plan: Cast web video

**Feature** 001-cast-web-video | **Date** 2026-12-19 | [Specification](spec.md)

## Summary
Android is the first platform. Accept pasted and shared links on the casting screen and provide a separate in-app WebView for browsing. Both routes use the same video selection and explicit Cast action. Offer phone relay and direct playback.

## Technical Context
Storyblocks page links open in the app browser. On video detail pages, inspect the largest displayed video element to reduce matches from related thumbnails. This heuristic needs device validation. Do not store preview addresses or derive download URLs.

Kotlin 2.1, Android Gradle Plugin 8.10.1, Gradle 8.11.1, JDK 17, SDK 36, minimum API 26. Compose Material 3 UI, ViewModel for in-memory choices, OkHttp for bounded requests, platform UDP and XML, JUnit 4 fixtures. Limit discovery to a few seconds and bound parallel description reads. Use one app-private preference for the validated input of the last cast. Restore only the editable field. Measure playback on hardware per SC-001–005.

## Constitution Check

Keep source recovery inside the active HTTP transfer. Bound transient failures to five retries per interruption and reuse the selected Wi-Fi for data and controls. A genuine loss of that Wi-Fi network still ends the session. Do not send playback commands to recover a download.
Before design and after planning, all five principles pass. Explicit Cast gates commands. No history or credentials. Only public media. Timeouts, response caps and same-device checks constrain network operations. Fixtures and real-device checks are separate.

## Project Structure
### Documentation (this feature)
See [research](research.md), [model](data-model.md), [wire contract](contracts/dlna.md), [quickstart](quickstart.md) and [tasks](tasks.md).

### Source Code (repository root)
One app module. Source in app/src/main/java/app/mobile2tv. Keep media resolution, DLNA transport and UI state separate. JVM tests in app/src/test/java/app/mobile2tv.

### Mid-playback recovery

Keep one Wi-Fi-bound monitor per active phone cast. Show local delivery problems independently of TV feedback. Keep the last confirmed playback time in memory for that cast only. The cast screen discloses a single optional reconnect, scoped to the original TV, stream and session. Cancel monitoring and remaining recovery steps on teardown.

### Power management

Scope the Wi-Fi lock and active Wi-Fi network request to the phone relay in CastModel. The activity keeps its own visible window awake. Never rebind the relay or its commands to a replacement network. A loss ends the cast and reports the observed Wi-Fi state and last known playback time. Do not override user power settings.

## Complexity Tracking
The browser runs page scripts only within WebView. Disable cookies, storage, file and content access, mixed content and popups. Expose no native bridge. Read media elements only on request, validate results in Kotlin and destroy the browser on exit.

### Relay privacy review

Use a session-owned ServerSocket and a dedicated OkHttp dispatcher on the active Wi-Fi network. Stream without caching to disk. The TV sees a random local path. LAN traffic is unencrypted, so disclose this before casting. Limit source resolution and redirects to public HTTPS. Forward only a validated range. Reject other peers and destinations. Close sockets and cancel fetches together. The app must stay open for this version.
