# RayNeo X3 Pro Target Detection — pre-arrival project

This is a pre-arrival Android/Kotlin prototype and integration pack. It is aligned to the selected architecture:

- Backend: reuse existing MediaMTX + FastAPI + target-recognition engine.
- Streaming: both direct live video and JPEG snapshots.
- Runtime: standalone Kotlin app installed on RayNeo X3 Pro; no phone relay in production.
- Results: WebSocket events, voice alerts and glasses UI/AR presentation.

## Read these first
1. `ARCHITECTURE_DECISION.md` — agreed topology and protocol decisions.
2. `IMPLEMENTATION_ROADMAP.md` — pre-arrival work and post-delivery hardware validation.
3. `backend/EXISTING_BACKEND_HANDOFF.md` — exact backend details needed to wire the app to your real services.
4. `PRE_ARRIVAL_PLAN.md` — scope and known limitations.
5. `glasses_android/SDK_INTEGRATION_CHECKLIST.md` — RayNeo-specific integration checklist.

## What's in the current prototype
- Kotlin Android starter activity.
- Camera2 preview and periodic JPEG upload prototype.
- WebSocket target-event listener.
- Android TextToSpeech alert.
- FastAPI local person-detection and consent-based single-target face-matching
  demo backend with a synthetic `/api/test-match` event.
- Optional React Native phone-side test/dashboard app in `phone_react_native/`.

## What is not complete yet
- It is not yet a tested X3 Pro APK.
- The current Android code is a generic Camera2 + JPEG/WebSocket prototype, not a complete WHIP live publisher.
- The proprietary RayNeo Mercury SDK is not bundled.
- The real existing backend routes/auth/event schema have not yet been connected.
- Production identity recognition is not included; the local demo supports
  single-target face matching only with the participant's informed consent.
- The current 2D UI is not a spatially anchored AR overlay.

## Development sequence
First validate the real backend endpoints and event contract. Then finish the Android networking/event layer and snapshot mode. In parallel, implement direct WHIP publishing to MediaMTX. When the glasses arrive, validate camera access and import the correct Mercury SDK for the installed firmware.

## Run the mock backend for early integration tests
```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn main:app --host 0.0.0.0 --port 8000
```

Health check:
```bash
curl http://127.0.0.1:8000/health
```

Synthetic event:
```bash
curl -X POST http://127.0.0.1:8000/api/test-match
```

The mock backend is only for testing event delivery. Replace its routes with your real backend contract before deployment.

## Run the React Native phone companion

The companion is a separate React Native project; the RayNeo glasses app remains
native Kotlin. Install Node.js 22.11 or newer, Android Studio / Android SDK, and
JDK 17. From the project root:

```bash
cd phone_react_native
npm install
npm run android
```

Set the same FastAPI base URL in the companion and glasses app. With both
devices on the same Wi-Fi, the glasses upload sampled frames to the backend and
the phone companion displays the latest frame and detection/match events. The
Mac backend must stay running; this prototype previews snapshots at about one
frame per second, not smooth video.
