# Feature Specification: Cast web video to a DLNA TV

**Feature** 001-cast-web-video | **Created** 2026-12-19 | **Status** Draft
**Request** Send internet video from different sites to a DLNA TV.

**Confirmed scope** Android first. Viewers can share or paste a link, or browse sites inside Mobile2TV. Storyblocks is the first target site.

## User Scenarios & Testing

### User Story 1 - Play a video link on my TV (Priority: P1)

A viewer pastes a public MP4 link, finds TVs on the same local network, chooses a TV and starts playback. The phone uses Wi-Fi and the TV can use Wi-Fi or Ethernet.

**Independent test** Use a compatible TV and a known playable MP4 from each of two unrelated sites.

1. **Given** a valid video link and two TVs, **when** I search and choose one, **then** I see the chosen TV and media host and both TVs remain idle until I press Cast.
2. **Given** my choice, **when** I cast, **then** only that TV receives the request and I can distinguish the TV accepting it from actual playback.
3. **Given** no compatible TV, **when** the search finishes, **then** I see how to check Wi-Fi and search again.

### User Story 2 - Share a video page (Priority: P2)

A viewer shares a page from a browser without needing to find the underlying file. This broadens the range of usable sites.

**Independent test** Share a page with two public MP4 sources and a page with no accessible video.

1. **Given** shared text containing a page link, **when** I look for video, **then** I can choose from the distinct supported sources on that page.
2. **Given** a protected or unsupported page, **when** no source is found, **then** I get an explanation and can try another link without changing TV playback.

### User Story 3 - Control playback (Priority: P3)

A viewer can pause, resume or stop the selected TV without finding its remote.

**Independent test** Send each control during a cast and disconnect the TV before repeating a command.

1. **Given** a cast, **when** I use a control, **then** only the selected TV receives that command.
2. **Given** a disconnected or incompatible TV, **when** a command fails, **then** I see a failure and can retry or search again.

### User Story 4 - Browse inside Mobile2TV (Priority: P1)

A viewer can navigate from a website to a video without switching apps.

**Independent test** Open a site, follow a link to a page with two MP4 sources, then look for videos.

1. **Given** an open page, **when** I look for videos, **then** I can choose from the current page’s public MP4 sources, including those loaded after the page opened.
2. **Given** an unsupported page, **when** I look for videos, **then** I can keep browsing, go back or return to the previous cast screen.
3. **Given** the browser is open, **when** I share another link to the app, **then** the shared link replaces the browsing session and neither page starts a cast.
4. **Given** a Storyblocks detail page with a public MP4 preview, **when** I search, **then** I can choose the primary watermarked preview without confusing it with related clips.

### User Story 5 - Stream through the phone (P1)

A viewer whose TV cannot open the original HTTPS link can use the phone as a local MP4 source. The viewer sees the route and can still choose direct playback before casting.

**Independent test** Cast an MP4 through the phone, seek from the TV, then stop. Confirm the temporary address stops serving the video.

### User Story 6 - Reuse the last cast link (P1)

Reopen Mobile2TV and find the last page or direct link ready to use. An incoming share takes precedence. Forget removes the saved link.

### Edge Cases

Handle duplicate TV announcements, identical TV names, expired links, missing Wi-Fi, inaccessible pages and changes to the link after selecting a video. A new share must never start playback automatically.

## Requirements

### Functional Requirements

- **FR-001** Accept pasted and shared HTTPS links. Reject malformed links and embedded credentials before contacting a source.
- **FR-002** Support directly playable MP4 links and standard video sources exposed in public pages. Show choices for multiple files and discard stale choices when the input changes.
- **FR-003** Find compatible TVs on demand, deduplicate repeated responses and identify TVs with the same name separately.
- **FR-004** Show the media host, destination and playback route. Require explicit confirmation via Cast before sending the link.
- **FR-005** Report request outcomes and offer pause, resume and stop for the selected TV. Show the failed action and available TV error code while retaining the selection for retry. Never claim playback solely from request acceptance.
- **FR-006** End searches and requests within finite time. Offer recovery for empty results, network errors or unsupported media without sharing session credentials.
- **FR-007** Keep just the last cast source in private app storage. Never log links or retain a list, device details, extracted media URLs or relay addresses.
- **FR-008** Offer in-app HTTPS browsing with address entry, back, close and an explicit search for videos. Never send browser cookies, page code or credentials to a TV.
- **FR-009** Open Storyblocks from the app or from a shared or pasted clip link. Guide the viewer to a clip detail page and keep preview watermarks intact.

- **FR-010** Default to a temporary HTTP relay on the phone’s Wi-Fi address, serving only the selected public HTTPS video to the selected TV. Offer direct mode. Report TV access and source failures separately from command results.
- **FR-011** Support HEAD, GET and single byte ranges for seekable MP4 sources. Shut down on Stop, failure to start, replacement, network loss, session expiry or controller disposal.

- **FR-012** Keep the TV connection open through short source interruptions. Retry temporary failures with limits, resume at the exact next byte and report progress. Never restart playback after Stop, switch TVs or merge incompatible responses.

- **FR-013** During a phone cast, show TV disconnects and the last playback time reported for this stream. Let the viewer authorize one automatic reconnect as part of Cast. Require a confirmed playback error on the same stream. Offer a manual retry for ambiguous stops or unsupported status.

- **FR-014** During a phone cast, keep the visible screen on and ask Android to keep Wi-Fi awake and connected. Show when protection is unavailable. Preserve user settings, release protection on teardown and report loss of the selected network without transferring the cast elsewhere.

- **FR-015** Restore one validated input on a fresh launch without fetching it, discovering devices or playing. For a relay, require accepted playback and video transfer or matching TV playback feedback. For direct casts use the Play acknowledgement. Editing, browsing and rejected casts leave the last link intact.

### Key Entities

A **source** is a submitted link with zero or more distinct candidate videos. A **TV** is a named local renderer with a network address. A **cast** associates one selected video and TV with the last command outcome.

## Success Criteria

### Measurable Outcomes

- **SC-001** In a controlled Wi-Fi test, show the compatible TV within 10 seconds in at least 4 of 5 searches.
- **SC-002** Start visible playback within 20 seconds of Cast for two known TV-compatible videos from different hosts.
- **SC-003** In five trials with two TVs, zero commands reach the unselected TV.
- **SC-004** A page with two supported videos offers exactly two choices. An unsupported page produces a recoverable outcome and zero TV commands.
- **SC-005** During one real cast, pause, resume and stop each have the expected visible effect.
- **SC-006** Navigate between two pages inside the app. A search on the second page offers only its supported videos. Without pressing Cast, the TV receives zero commands.
- **SC-007** On the Storyblocks test clip SBV-352540639, reach the same main preview from a shared link and from in-app browsing. Verify the watermark and matching clip on a compatible TV.

- **SC-008** Verify exact bytes and range offsets on a simulated TV. Deny other peers and paths. Confirm closure on Stop. Check real playback separately on Samsung UE55J6390.

- **SC-009** Interrupt a full download and a bounded seek. Verify the TV receives the original bytes once, retry limits are enforced, Stop cancels backoff and changed media is rejected.

- **SC-010** A simulated TV can stop reading for more than 20 seconds and receive the rest intact. Show a reset on the phone. Recover once from a confirmed mid-video error and request the last confirmed position. Never automatically restart after a normal stop, pause, end, changed media or loss of confirmation.

- **SC-011** Verify that casting through the phone holds Wi-Fi and screen protection through activity recreation. Confirm release on Stop, failed startup, source replacement and network loss. Direct playback never holds protection.

- **SC-012** Reopen after casting from a page and after a direct MP4 cast. Verify the original input, shared-link priority, failed-cast behavior and Forget across fresh instances.

## Assumptions

The TV supports remote playback and the source codec. Direct mode requires HTTPS and internet access on the TV. Relay mode requires a reachable phone on the local network. Initial scope excludes login-only or protected players, adaptive playlists, transcoding, subtitles and screen mirroring. Site-specific support requires representative links and testing.
