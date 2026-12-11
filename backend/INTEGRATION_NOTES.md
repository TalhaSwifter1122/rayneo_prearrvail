# Plug in the existing recognition backend

The sample backend uses OpenCV HOG for generic person boxes and YuNet/SFace for
consent-based, single-target face matching. It is a local demo, not a production
identity service. Replace `match_enrolled_target(jpeg)` and its in-memory
enrollment flow with your approved recognition service when integrating the
production backend.

Suggested adapter responsibilities:
- Validate frame dimensions and size.
- Attach a device/session ID and monotonically increasing frame sequence.
- Call the existing target detector.
- Apply a confidence threshold and duplicate-event suppression.
- Return a normalized event payload.
- Broadcast only approved event fields to connected glasses clients.

For your existing MediaMTX setup, keep the transport and recognition concerns separate:
- Glasses app -> H.264 stream -> MediaMTX
- Recognition worker -> consumes stream / frames
- FastAPI -> WebSocket events -> glasses app

Do not put long-running model inference inside the FastAPI request handler if it blocks the event loop. Use an async worker/queue or your existing inference service.
