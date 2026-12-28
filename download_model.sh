#!/usr/bin/env bash
# Downloads the MediaPipe Face Landmarker model into the app's assets.
set -e
curl -L -o app/src/main/assets/face_landmarker.task \
  https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task
