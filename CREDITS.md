# Credits & Acknowledgements

## Original inspiration

WakeGuard is based on the idea and the original web app created by **Mohammed Fahad**, shared in this LinkedIn post:

- **Post:** <https://lnkd.in/p/dG8Yp-sM>
- **Original author:** [Mohammed Fahad](paste-his-LinkedIn-profile-URL-here), Manager at Accenture
- **Posted:** late December 2026 (shown as "1d" when viewed on 29 Dec 2026)
- **Original web app:** <https://lnkd.in/g7W7MY6U>
- **Summary:** The author describes building a free, AI-assisted app that uses a smartphone camera to watch the driver's face and eyes for signs of drowsiness (prolonged eye closure, microsleep, frequent blinking, head nodding) and sounds a loud buzzer to prompt the driver to stop and rest. He invites developers and road-safety professionals to try it, give feedback and contribute ideas, and he notes that it is an early initiative, not a certified safety system.

Thank you to Mohammed Fahad for the idea and the inspiration. All credit for the original concept goes to him.

## What this project adds

This repository builds on that idea with:

- An **Android port** in Kotlin, using CameraX and a camera-type foreground service so monitoring continues in the background
- **On-device face tracking** with MediaPipe Face Landmarker (no video leaves the phone)
- A **drowsiness engine**: per-user calibration, eye-closure timing, PERCLOS, yawn and head-nod detection, and escalating alerts (warning, alarm, critical)
- **Low-light handling**: longer exposures, automatic brightening of dark frames, and a model-based blink signal
- **Recalibrate** and **Sensitivity** controls for users with naturally narrow or droopy eyelids
- CI that builds the APK with GitHub Actions

## Third-party components

| Component | Use | License |
|---|---|---|
| [MediaPipe Tasks Vision](https://ai.google.dev/edge/mediapipe) and the `face_landmarker.task` model (Google) | Face, eye and mouth landmarks, blink and jaw scores | Apache 2.0 |
| [AndroidX CameraX](https://developer.android.com/jetpack/androidx/releases/camera) | Camera capture and analysis | Apache 2.0 |
| [Material Components for Android](https://github.com/material-components/material-components-android) | UI components | Apache 2.0 |

## Development

- Maintained by [@zubiabdul](https://github.com/zubiabdul)
- Developed with AI assistance from Claude (Anthropic)

## Disclaimer

WakeGuard is an assistive alert tool, not a safety guarantee. It can miss detections, especially in poor lighting or when the camera view is blocked. If you feel drowsy, stop driving and rest.
