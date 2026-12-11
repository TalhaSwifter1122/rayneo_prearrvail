# RayNeo X3 Pro — Pre-arrival development pack

The agreed target is a standalone Kotlin Android app installed directly on RayNeo X3 Pro. Production operation must not depend on a relay phone.

Backend and recognition: reuse the user's existing MediaMTX + FastAPI + recognition engine.
Capture modes: both live H.264 stream publishing and JPEG snapshot upload.
Result channel: existing WebSocket event channel, adapted to the real API contract.
Presentation: voice alerts plus RayNeo-specific UI; spatial AR requires ARDK/OpenXR integration.

Read `ARCHITECTURE_DECISION.md` and `IMPLEMENTATION_ROADMAP.md` for the complete plan.

## What can be prepared before delivery
- Kotlin application foundation and backend configuration.
- Snapshot HTTP upload and WebSocket event handling.
- TTS notification and event deduplication.
- Backend contract tests using an Android phone or desktop test publisher.
- Direct WHIP publishing implementation against the existing MediaMTX endpoint.
- Diagnostics, reconnect and session management.

## What must wait for the physical glasses
- Confirm firmware / AIOS version and ADB visibility.
- Verify Camera2 IDs and actual camera access from third-party apps.
- Import the matching proprietary Mercury SDK AAR for glasses-specific UI and temple controls.
- Verify microphone and speaker routing.
- Validate direct live publishing performance, thermal load and battery life.
- Integrate ARDK/OpenXR for spatial tracking if required.

## Important reality check
The existing Kotlin sample is a generic Android prototype. It is not yet a complete RayNeo X3 Pro app and does not yet implement direct WHIP publishing. The proprietary Mercury SDK is not bundled. The mock FastAPI backend does not perform real recognition. These items are explicitly tracked in the roadmap rather than being presented as finished functionality.
