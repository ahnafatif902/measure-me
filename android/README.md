# MeasureMe Android

Turns one full-body photo into a height estimate, on the phone. There is no
backend, no account and no upload.

A warning that belongs at the top. Every result is an estimate with a stated
margin, usually plus or minus 3 to 15 cm. The app never claims better than 92%
confidence, because a single photo cannot support it.

## What runs

```
CameraX burst (5 frames)
      |
      v
ImageCaptureModule       decode, EXIF rotate, downscale to 1440 px
      |
      v
PoseAnalyzer             MediaPipe PoseLandmarker, IMAGE mode, bundled model
      |                  per frame: pose, sheet corners, anchors, quality
      v
GeometryEngine.solve     median of the burst, then one solve
      |                  world landmarks give the metric height
      |                  the A4 ratio is the coplanarity check
      v
ResultScreen             172 cm, margin, reference used, warnings
```

The burst is pipelined. Frame 1 is being decoded and measured while the camera
is still exposing frame 2, which is what keeps the shutter feeling immediate on
a mid-range phone. The pose model is created when the viewfinder binds rather
than on the shutter tap, so the tap never pays the model load.

The A4 sheet is a check, not the ruler. MediaPipe's metric world landmarks give
the height, and the sheet's pixel ratio only says whether the person and the
sheet were at the same depth. When the sheet is missing or unreadable the app
still measures, marks the result as the 3D fallback, and widens the margin
instead of refusing.

## Reference objects

The classifier picks one of three, in this order of preference.

| Object | Short edge | Accepted band |
|---|---|---|
| A4 sheet | 21.0 cm | 19.5 to 22.5 cm |
| A5 notebook | 14.8 cm | 13.5 to 16.0 cm |
| Wallet | 11.0 cm | 9.5 to 12.5 cm |

Anything outside those bands is reported as ambiguous, which widens the margin.
A curled sheet is refused outright, because the aspect ratio is no longer
trustworthy and a reading from it would be dishonest.

## Build

The Gradle wrapper lives in `android/`, not at the repo root.

```bash
cd android
./gradlew :app:assembleDebug
```

The APK lands at `app/build/outputs/apk/debug/app-debug.apk` and is about 82 MB.
That is normal: the pose model and the OpenCV native libraries ship inside it.

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant com.measureme.app android.permission.CAMERA
```

## Tests

```bash
cd android
./gradlew :app:testDebugUnitTest
```

The JVM suite covers the geometry, the sheet gate, the paper tiers and the lock
machine. If a calibrated constant moves, move the fixture rather than the
assertion, or you will hide a real behaviour change.

## Debug hooks

Debug builds read extras from the launch intent. Release builds ignore them.

```bash
# open straight on a screen: camera, loading, error, result
adb shell am start -n com.measureme.app/.MainActivity --es debug_screen camera

# run the real pipeline on a file
adb shell am start -n com.measureme.app/.MainActivity --es debug_photo /sdcard/test.jpg

# replay the pipelined burst on one file, decoded five times
adb shell am start -n com.measureme.app/.MainActivity --es debug_burst /sdcard/test.jpg

# skip the pipeline and show a fixed 172 cm result
adb shell am start -n com.measureme.app/.MainActivity --es debug_result 1
adb shell am start -n com.measureme.app/.MainActivity --es debug_result 1 --ei debug_height 180
```

The last one exists so the result screen's count-up can be checked by eye
without hunting for a photo the sheet gate will accept.

## Study data

After a successful result, open Details, then Study data. Type the tape height
and save. That writes one row plus the photo, and the export button drops a CSV
in `Downloads/MeasureMe_Data`. The CSV carries the raw pose height, the
calibrated height, the reference ratio height, the classification, the widths
used, `FallbackUsed` and the shutter pitch, so an analysis can tell which
measurement method produced each row.
