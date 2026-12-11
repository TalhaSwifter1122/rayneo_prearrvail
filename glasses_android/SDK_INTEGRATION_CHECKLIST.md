# RayNeo X3 Pro SDK integration checklist

The public Qualcomm/RayNeo X3 Pro development guide describes native Android and Unity ARDK routes. The Mercury SDK is needed for RayNeo-specific binocular UI / temple interaction. Do not guess package names or APIs before obtaining the current SDK/manual.

When the glasses arrive:
- [ ] Record Settings > General > About Device OS/firmware version.
- [ ] Enable developer mode / ADB using the official current instructions.
- [ ] Connect USB-C and verify `adb devices`.
- [ ] Run `adb shell getprop ro.build.version.release`.
- [ ] Run `adb shell pm list packages` and inspect installed RayNeo system apps.
- [ ] Test whether the app installs and launches from the glasses app launcher.
- [ ] Enumerate Camera2 camera IDs and supported output sizes.
- [ ] Test preview/capture and microphone permission.
- [ ] Import the Mercury SDK AAR supplied for this firmware into `app/libs/`.
- [ ] Use the SDK's documented base activity / dual-eye display and temple touch APIs.
- [ ] Add ARDK only if spatial tracking / 6DoF anchoring is required.

Do not assume that an ordinary phone Activity will automatically render correctly across both optical displays.
