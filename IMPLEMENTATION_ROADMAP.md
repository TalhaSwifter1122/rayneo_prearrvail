# Implementation roadmap

## Before the glasses arrive

### Sprint 0 — backend contract (can be done now)
- Obtain existing MediaMTX publish configuration and stream naming rules.
- Obtain existing FastAPI snapshot endpoint, auth scheme and payload shape.
- Obtain existing WebSocket URL, auth scheme and actual event JSON.
- Confirm how the recognition worker subscribes to MediaMTX (RTSP/WebRTC/other).
- Test the live WHIP ingest endpoint using a known-good desktop publisher.
- Test the snapshot endpoint using a sample JPEG.
- Test WebSocket target events independently of the glasses.

### Sprint 1 — Android application foundation
- Build a Kotlin app module with configuration for API base URL, WHIP URL, WebSocket URL, device ID and mode.
- Implement lifecycle-safe service/session controller.
- Implement WebSocket reconnect with bounded exponential backoff.
- Implement event parsing, deduplication and TTS notification.
- Implement snapshot mode against the real API contract.
- Add structured logs and a diagnostics screen.

### Sprint 2 — live stream client
- Implement Camera2 capture and MediaCodec H.264 encoder using a Surface input.
- Implement WebRTC/WHIP publishing directly from the glasses to MediaMTX.
- Verify H.264 profile, resolution, frame rate, bitrate and keyframe interval with the current MediaMTX configuration.
- Add stream health monitoring and reconnect.
- Keep snapshot mode as a separate fallback.

### Sprint 3 — device presentation
- Import the correct Mercury SDK for the delivered firmware.
- Implement glasses launcher metadata, mirrored UI and temple gestures using documented APIs.
- Add a minimal target card and status state.
- Add ARDK/OpenXR only if spatially anchored overlays/head tracking are required.
- Test TTS/audio route on the actual glasses.

## After delivery: hardware validation checklist
- [ ] Record firmware / AIOS version.
- [ ] Connect Mac using USB-C and confirm `adb devices`.
- [ ] Confirm install/launch permissions and app launcher visibility.
- [ ] Enumerate Camera2 camera IDs and output formats.
- [ ] Capture and save a local JPEG.
- [ ] Verify microphone permission and capture route.
- [ ] Verify speaker / TextToSpeech output route.
- [ ] Import Mercury SDK and test dual-eye UI + temple gestures.
- [ ] Test snapshot mode against existing FastAPI.
- [ ] Test WebSocket event delivery and TTS.
- [ ] Test direct WHIP publish to MediaMTX.
- [ ] Verify recognition worker sees the stream.
- [ ] Run a 10-minute thermal / battery / frame-drop test.
- [ ] Test Wi-Fi loss, server restart and automatic recovery.

## Acceptance criteria for the first real device demo
1. App installs and launches directly on X3 Pro.
2. Snapshot mode uploads a camera image to the existing recognition API.
3. Existing backend returns a target event and the glasses announce it.
4. Live mode publishes a direct glasses-to-MediaMTX H.264 stream without a relay phone.
5. Existing recognition worker processes the stream and sends a target event.
6. Glasses show a compact result card and speak a non-repeating alert.
7. App reconnects after temporary Wi-Fi/server interruption.
