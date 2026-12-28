# WakeGuard (Android scaffold)

On-device driver drowsiness monitor. Kotlin + CameraX + MediaPipe Face Landmarker,
running in a camera-type foreground service so it keeps working with the app in the background.

## Setup
1. The model `face_landmarker.task` is already bundled in `app/src/main/assets/` (re-download with `./download_model.sh` if needed).
2. Open the folder in Android Studio (Koala or newer); let it sync and generate the Gradle wrapper.
3. Run on a physical device (the emulator's camera is not suitable for face tracking).

## Layout
| File | Role |
|---|---|
| `MonitorService.kt` | Foreground service: CameraX front camera -> MediaPipe -> engine -> alarm |
| `engine/DrowsinessEngine.kt` | Pure Kotlin: calibration, eye-closure timing, PERCLOS, yawn, nod, escalation |
| `engine/LandmarkMath.kt` | EAR / MAR / pitch proxy from the 478 landmarks |
| `AlarmPlayer.kt` | Tiered beeps on STREAM_ALARM + vibration |
| `MainActivity.kt` | Permissions, start/stop, live status |
| `MonitorBus.kt` | StateFlow from service to UI |

## Alert levels (defaults in `DrowsinessEngine.Config`)
- WARNING: eyes closed >= 0.8 s, PERCLOS >= 15 % over 60 s, head nod >= 1 s, yawn, face not visible >= 3 s
- ALARM: eyes closed >= 1.5 s
- CRITICAL: eyes closed >= 2.5 s (microsleep)

## Rules of the platform
- The service must be **started from a visible activity** (Android 11+ camera rule). Don't auto-start on boot.
- Android 14+ needs `FOREGROUND_SERVICE_CAMERA` (already in the manifest).
- Some OEMs (Xiaomi, Oppo, Samsung) kill background camera use aggressively: exempt the app from battery optimization.
- iOS does not allow background camera access; this scaffold is Android only.

## TODO / next steps
- Tune thresholds on real drivers (glasses, night, different camera angles).
- Replace the pitch proxy with the face transformation matrix (`setOutputFacialTransformationMatrixes(true)`).
- Persist trip logs (Room) and port the web app's analytics screen.
- Settings screen: sensitivity, alarm volume, calibration on demand.
- Safety: this is an assistive alert, not a guarantee. If drowsy, pull over.
