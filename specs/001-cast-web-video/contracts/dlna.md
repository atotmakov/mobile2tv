# DLNA control contract

Source recovery stays inside one TV HTTP request. Retry transient source failures with bounded backoff. A resumed transfer must start at the first missing byte, retain the original end offset, and match the file length and available validators. Never emit a second response header, repeat a DLNA command for a source retry, or retry a failed write to the TV. Allow two minutes per blocked video write. Report a reset or timeout on the current GET and accept fresh requests. Stop cancels pending attempts.

During an active phone cast, poll GetTransportInfo with a five-second delay. For playing or paused media use GetPositionInfo and accept a timestamp only when TrackURI matches this session. Keep whole seconds in memory. Unsupported or ambiguous responses do not authorize commands.

The viewer may include one automatic reconnect when tapping Cast. Require consecutive observations of PLAYING with OK status and a valid positive position more than 15 seconds before the known end, then STOPPED with ERROR_OCCURRED. Recheck that error and require one exact GetMediaInfo CurrentURI before sending the same temporary URI and Play. Never auto-reconnect after an ordinary stop, app Pause, changed source or session teardown. Manual reconnect is an explicit cast request. When a position is available, request Seek with Unit REL_TIME and Target HH:MM:SS after Play. Report a rejected seek and keep Stop available during recovery.

In phone mode both CurrentURI and DIDL resource use the same temporary local HTTP address ending in .mp4. Only accept GET or HEAD from the renderer IP on the exact path. Return MP4, length when known, and range information for partial responses. Never return origin redirects, cookies, links or error pages to the TV. Direct mode uses the original URL.

Send SSDP M-SEARCH to 239.255.255.250 port 1900 for MediaRenderer:1 with MX 2. Ignore missing or mismatched LOCATION. Fetch the description without redirects. Match AVTransport service and resolve its controlURL against URLBase or the description URL.

POST SOAP 1.1 with quoted SOAPACTION containing service type, # and action. Use InstanceID 0 throughout. SetAVTransportURI includes XML-escaped CurrentURI and escaped DIDL-Lite video/mp4 metadata. On explicit UPnP 402 or 714 for that action, retry once with empty metadata for the same URI on the selected TV.

Never repeat a timed-out command. After a SetAVTransportURI timeout, ask the same TV for GetMediaInfo once with a three-second limit. Only proceed to Play when the set action succeeded or a successful GetMediaInfo response has one CurrentURI exactly matching the selected link including its query. Do not show or persist the response URI. Never play when confirmation is ambiguous.

Play uses Speed 1. Pause and Stop have no additional arguments. Resume uses Play. Treat transport errors, SOAP faults and missing expected responses as failures. Show the action and available numeric error code without raw device text or URLs. A response acknowledges a command only.
