# Credits & Acknowledgements

## Original inspiration

WakeGuard is based on the idea shared in this LinkedIn post:

- **Post:** <https://lnkd.in/p/dG8Yp-sM>
- **Original author:** _[Author name](paste-their-LinkedIn-profile-URL-here)_
- **Posted:** _[date]_
- **What the post was about (in your own words):** _[1-2 sentences]_

Thank you to the original author for the idea and the inspiration. All credit for the original concept goes to them.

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
