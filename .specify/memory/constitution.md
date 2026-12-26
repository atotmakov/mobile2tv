<!-- Sync impact report
2.0.0 narrows the session-only rule to allow the viewer to return to the last cast.
Reviewed 001 spec, plan, data model, wire contract and tasks. Device data stays in memory.
-->
# Mobile2TV Constitution

## Core Principles

### I. The viewer chooses
Only an explicit cast action may change playback. Show the destination and source before sending media. Never select a different TV silently.

### II. Keep viewing private
Keep at most one viewer-facing HTTPS source link in private app storage so the viewer can reuse it on launch. Let the viewer forget it. Keep device details, discovered media addresses and local relay URLs in memory only. Never log URLs, cookies or device identities. Explain before casting whether the TV receives the original URL or a temporary local URL. A phone relay must be limited to the selected TV, video and session.

### III. Respect access controls
Support media made available for direct playback. Never export browser credentials or bypass protected playback. Explain unsupported cases in plain language.

### IV. Bound network activity
Discovery MUST be user initiated, time limited and local. Treat all incoming descriptions, links and service addresses as untrusted. Keep network work off the UI thread.

### V. Verify playback claims
Test parsing and control messages with deterministic fixtures. Separate accepted commands from visible playback. Document physical device evidence before claiming compatibility.

## Product boundaries
Mobile2TV is a phone controller for compatible DLNA renderers. No account or hosted backend is required. Changes to data retention or media routing require an explicit spec update.

## Delivery workflow
Use a numbered Spec Kit feature, plan, acceptance checks and tasks. Review these principles before implementation and at validation. Keep unverified device tests open.

## Governance
Changes require a rationale, review of existing specs and an updated version and date. Major versions remove or redefine principles, minor versions add requirements, patches clarify wording.

**Version** 2.0.0 | **Ratified** 2026-12-19 | **Last amended** 2026-12-26
