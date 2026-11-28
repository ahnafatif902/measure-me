# MeasureMe 📏

**An Android app that estimates height from a single photo using MediaPipe 3D pose, OpenCV, and Z-depth parallax correction. No LiDAR or ARCore required.**

## The Problem
Single-image height estimation is ill-posed. A 150 cm person close to the lens and a 190 cm person farther away can produce the same silhouette. Without something known in the scene, scale is ambiguous. Most apps solve this using LiDAR or ARCore, which excludes low-end Android devices.

## The Solution
MeasureMe uses classical computer vision and geometry to estimate height from a single photo. It requires no specialized hardware, only a standard phone camera and a reference object (A4 sheet, notebook, or wallet).

### Architecture
- **Multi-Frame Capture:** Grabs a 5-frame burst to eliminate motion jitter.
- **Z-Depth Parallax Correction:** Uses MediaPipe's 3D world landmarks to calculate the exact depth difference between the reference object and the subject's feet, correcting the parallax error.
- **Statistical Fusion Engine:** Blends the 2D reference-object measurement (A4/Notebook/Wallet) with the 3D pose estimate using a confidence-weighted mean.
- **Graceful Degradation:** If the reference object fails detection (e.g., bent paper), the app falls back to 3D pose only, widens the error margin, and shows a clear warning.

## App Preview

| Start | Camera | Result (cm) | Result (ft) | Error |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/assets/start.png" width="220" /> | <img src="docs/assets/camera.png" width="220" /> | <img src="docs/assets/result_cm.png" width="220" /> | <img src="docs/assets/result_ft.png" width="220" /> | <img src="docs/assets/error.png" width="220" /> |

## How this was built
I architected the pipeline, derived the Z-depth parallax math, wrote the TDD test cases (184 passing), and conducted the field validation. I used AI coding agents to generate boilerplate and accelerate development. The AI typed the code; I engineered the system and validated it against ground truth.

## Quick Start
```bash
# Clone the repo
git clone https://github.com/ahnafatif902/measure-me.git

# Build the debug APK
cd android
./gradlew :app:assembleDebug
```
