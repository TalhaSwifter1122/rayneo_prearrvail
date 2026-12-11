# Architecture decision — RayNeo X3 Pro, existing backend, both modes

Decision date: 2026-12-03

## Product target

A standalone Kotlin Android application installed and launched directly on RayNeo X3 Pro. A phone is not part of the normal runtime path. An Android phone may be used temporarily for pre-arrival testing of backend endpoints and event handling.

## Reuse the existing backend

Do not create a second recognition engine or duplicate MediaMTX/FastAPI services.

The current target recognition engine remains the source of truth. The glasses app is a capture, transport, control and presentation client.

## Runtime topology

```text
RayNeo X3 Pro — standalone Kotlin app
  ├─ Camera capture
  ├─ H.264 hardware encode (live mode)
  ├─ JPEG still capture (snapshot mode)
  ├─ Microphone / voice-command input (after device API validation)
  ├─ WebSocket event client
  └─ Glasses UI / audio / AR presentation
          |
          | Live mode: WebRTC WHIP publish (preferred, pending Android client validation)
          | Snapshot mode: HTTPS multipart JPEG upload
          v
Existing MediaMTX
  └─ stream path: rayneo/<device-or-session-id>
          |
          v
Existing FastAPI / recognition worker
  ├─ consumes the MediaMTX stream
  ├─ runs the existing target-recognition engine
  ├─ emits normalized target events
  └─ exposes the existing WebSocket event channel
          |
          v
RayNeo app
  ├─ speaks a concise alert
  └─ renders a compact target result in the glasses display
```

## Two capture modes

### A. Live detection mode
- Capture video from the glasses camera.
- Encode H.264 using the hardware MediaCodec encoder.
- Publish directly from the glasses to MediaMTX using WHIP/WebRTC, if the Android WHIP publisher implementation is validated on X3 Pro.
- Backend recognition worker consumes the MediaMTX stream.
- FastAPI sends match events to the glasses over WebSocket.

MediaMTX WHIP publish URL pattern:
`https://<mediamtx-host>:8889/<stream-path>/whip`
(or `http://` for trusted local development only).

MediaMTX documents WHIP publishing and H.264 support. This does not itself prove that an Android WHIP client is included in the current app; that client must be implemented and tested.

### B. Snapshot detection mode
- Capture a JPEG still from the glasses camera.
- Upload it to the existing FastAPI image endpoint.
- The existing recognition service processes it.
- Results arrive over the existing WebSocket channel (or the response if the existing API is synchronous).

Do not assume `/api/frame` or `/ws/glasses` are the production routes. Those are demo routes in this starter. Replace them with the user's actual existing backend routes after reviewing their API contract.

### C. Auto mode
- Prefer live detection when the WHIP session is healthy.
- If live publishing fails or the user chooses low-bandwidth mode, fall back to periodic/on-demand JPEG snapshots.
- Avoid silently running both at full rate; that duplicates server inference and wastes battery/data. Auto mode must coordinate a single active recognition path unless the backend explicitly supports parallel streams.

## Key decision: no relay phone in production

RayNeo's public VideoShowCase sample uses a glasses-to-relay-phone-to-cloud design. It uses Camera2 and MediaCodec on the glasses, then sends encoded RTP over TCP to the phone; the phone relays/pushes to cloud. That is a useful reference for camera/encoder and device transport, but it is not our desired production topology.

Our target is direct glasses-to-MediaMTX publishing. This removes the phone from the runtime path, but puts network publishing and reconnect handling on the glasses. Validate thermal load, battery, uplink stability and frame rate on the real device before calling it production-ready.

## RayNeo SDK / AR decision

- Use native Kotlin/Android APIs for camera, microphone, MediaCodec, network and app lifecycle where exposed by the shipped firmware.
- Use RayNeo Mercury SDK for glasses-specific mirrored UI, temple touch input and launcher integration when required.
- Use RayNeo ARDK / Unity OpenXR only for spatial features such as head tracking, SLAM or anchored 3D content. A simple 2D status card does not need to be described as spatial AR.
- Do not invent SDK class names or package APIs. Integrate against the exact SDK version and sample supplied for the delivered firmware.

## Recognition event contract

Normalize existing backend messages to this shape (adapt field names to the real server contract):

```json
{
  "event": "target_matched",
  "event_id": "evt_123",
  "session_id": "session_123",
  "target_id": "enrolled_target_123",
  "display_label": "Approved target",
  "confidence": 0.96,
  "timestamp": "2026-12-03T09:00:00Z"
}
```

The glasses app should:
- validate the event type and required fields;
- deduplicate by `event_id` or a backend-issued event identifier;
- apply a cooldown to avoid repeating the same spoken alert;
- display only the minimum approved information;
- log connection state and errors without storing unnecessary image/identity data.

## Security and privacy
- Use HTTPS/WSS and authenticated stream publishing outside a trusted local test network.
- Issue a short-lived per-device/session credential; do not hardcode production secrets in the APK.
- Use consented and lawfully authorized target data and recognition workflows.
- Define retention and access controls for uploaded images and video.

## Known unknowns before physical delivery
1. Exact X3 Pro firmware / AIOS version.
2. Camera2 IDs, facing, supported resolutions and whether the camera is accessible to a third-party app.
3. Exact Mercury SDK AAR and version.
4. Whether a native Android WHIP/WebRTC publisher can run within the device's thermal/battery budget.
5. Which AR output mode and input gestures are exposed by the installed SDK.
