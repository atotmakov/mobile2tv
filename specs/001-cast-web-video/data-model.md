# Session model

- Last link is a single replaceable, locally stored HTTPS input including its query. Use the original page when a video was selected from a page. Forget deletes the preference. An incoming share replaces the visible input without overwriting this value until the new cast succeeds.

- A phone cast owns one Wi-Fi lock and one Wi-Fi network request while streaming. Only the current activity owns the screen flag. All three are temporary. Stopped playback releases protection and an explicit reconnect reacquires it.

- Each TV request tracks a separate absolute byte offset, original range end, size, source validators and retry count in memory. Only successful writes advance the offset. Stop interrupts backoff and aborts the current source request.

- Relay mode starts with Cast. One in-memory session owns the Wi-Fi address, selected TV address, HTTPS source, random local path, active transfers and expiry. The local URI replaces the internet URI in the DLNA commands and timeout check. Only the selected renderer may read from the relay. Changes of source, renderer or network invalidate it. Stop also closes the stream if the TV does not acknowledge Stop.

- Input text → validated HTTPS URL → ordered unique MP4 choices → chosen media. Editing the input invalidates old choices.
- Browser state holds the start address, current page and a search generation. Navigation invalidates pending results. Close preserves the previous cast screen. Successful selection replaces its source choices. A new share discards the browsing session.
- Discovery response → local description URL → renderer (friendly name, control URL, AVTransport service type). Identify choices by control URL. Refresh clears the previous choice.
- An explicit cast sends SetAVTransportURI. A timeout enters a read-only confirmation step on that TV. Compare the returned CurrentURI to the selected URL in memory and immediately discard the response. Only an acknowledged set or exact match permits Play. Only enable controls on success. Pause and resume retain the session, Stop ends it. Errors retain a retry path. A fresh share clears the controller selection without stopping the TV.
