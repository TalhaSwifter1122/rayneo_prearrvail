# RayNeo Target Detection phone companion

This React Native app is the Android phone companion for the glasses test. It
checks FastAPI health, listens for events on `/ws/targets`, displays the latest
glasses frame with detection boxes, lists the latest 50 events, and speaks
`target_matched` alerts using the phone's text-to-speech engine.

The glasses application remains native Kotlin in `../glasses_android/`. The
glasses and phone must be on the same Wi-Fi and use the same FastAPI backend
URL. The glasses upload sampled JPEGs to the backend; the phone loads the
backend's latest frame and receives recognition events from it. The Mac backend
must remain running and does the detection/matching.

## Requirements

- Node.js 22.11 or newer
- JDK 17
- Android Studio and Android SDK Platform 37 / Build Tools 37
- An Android phone or emulator; for a physical phone, enable USB debugging

## Run on Android

Start the backend separately (see `../backend/README.md`), and make sure the
phone and glasses can reach its LAN IP address. Enter the same backend URL in
both apps. Then, from this directory:

```bash
npm ci
npm run android
```

The initial backend URL in the app is a placeholder (`http://192.168.1.100:8000`);
replace it with the address of your backend. For a manually built debug APK:

```bash
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For a standalone local-test APK with the JavaScript bundle included:

```bash
cd android
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The release build currently uses the project's debug signing key and is for
testing only, not Play Store distribution.

The app uses cleartext HTTP for trusted local-network development. Use
HTTPS/WSS and authentication for any non-local deployment.

## Stream and events

The app checks `GET /health`, then opens `WS /ws/targets`. On each
`person_detection` event it loads `GET /api/latest-frame` and overlays the
normalized person boxes. `target_matched` highlights the matched face, is
displayed, and spoken; other JSON object events appear in the list without a
voice alert. The event list is kept in memory and capped at 50 entries. The
preview updates at the glasses' current sampling rate (about one frame per
second), not as smooth video.
