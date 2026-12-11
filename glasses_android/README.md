# Android smart-glasses test app

This is a native Android proof-of-concept being tested on a Vuzix M4000. It uses
Android Camera2 to show the camera preview and supports a consent-based, single
target face-matching demo against the local FastAPI backend. **ENROLL** captures one face; **START** samples a 1280x720 JPEG about once per
second; matching frames draw a face box and can trigger a spoken alert.
**CLEAR** removes the enrollment. Active controls are highlighted. On Vuzix
devices, the Vuzix speech service provides hands-free commands while the app is
in the foreground: “enroll target,” “start matching” or “start detection,”
“stop matching” or “stop detection,” “clear target,” and “voice commands off.”
Use the **VOICE ON/OFF** button to enable or disable listening. The app itself
does not upload microphone audio; recognition is handled by the device speech
service. The backend keeps only the face embedding in memory, not the uploaded
images.

## Build

- Install JDK 17 and Android Studio / Android SDK (API 35).
- Open this `glasses_android/` folder in Android Studio.
- Let Gradle sync, then Build > Build APK(s).
- Enable developer mode / ADB on the glasses using Vuzix's current instructions.
- Connect the glasses over USB and install the debug APK from Android Studio.

CLI alternative (after installing Gradle):

```bash
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The camera and networking path use standard Android APIs; hands-free commands
use the Vuzix Speech Recognition SDK and require its device service. Device
firmware may require additional developer configuration. Grant Camera and
Microphone permissions when prompted. Voice listening starts while the app is
in the foreground and stops when it is backgrounded.

## Configure backend

Run the backend and enter a reachable URL in the app, e.g. `http://192.168.1.20:8000`.
Connect the glasses and phone to the same Wi-Fi and enter the same backend URL
in both apps. The phone companion displays the latest uploaded frame and
detection/match results; detection still runs on the backend. With the
consenting target alone, well-lit, centered, and close enough for a clear face,
tap **ENROLL TARGET**, then **START MATCHING**. Re-enroll after restarting the
backend. For a remote server use HTTPS/WSS; cleartext HTTP is enabled only to
make LAN development easier.

Matching runs locally on the configured backend. Do not use this test flow
without the person's informed consent. The demo app is not a secure biometric
system and should only be used on a trusted network.

## Important hardware limits

- This POC uses standard Android Camera2 APIs and the Vuzix speech SDK; it does
  not use Vuzix spatial/ARDK rendering APIs.
- The current screen is a basic 2D app/status view, not spatial/anchored AR.
  Vuzix-specific display APIs may be needed to optimize the UI for the M400
  monocular display. Spatial overlays are not implemented.
- Camera selection is automatic (prefers a back-facing camera). Verify the
  selected camera on the actual glasses; adjust `openCamera()` if needed.
- The app uploads sampled preview JPEGs (about 1 fps) for a simple test. It is
  not a production H.264/WebRTC stream.
- The app must be tested on the physical X3 Pro. Emulator testing cannot verify
  camera routing, display behavior, thermal load, or audio routing.
