# MeasureMe against seanmiles/HeightEstimator

This page exists so the comparison can be checked rather than believed. Every
row is either a fact from the other project's README or source, or a number this
repository produces with a command. Where neither exists, the row says not
measured.

Sources on the other side:

- README: <https://github.com/seanmiles/HeightEstimator#readme>
- `487Project/main.cpp` for the input prompts and paper dimensions
- `487Project/PaperDetector.cpp` for the contour search
- `487Project/HeightCalculator.cpp` for the pixel ratio and its 0.9 factor
- `487Project/487Project.vcxproj` and `OpenCV_Debug.props` for the Windows and
  OpenCV 4.1.2 setup

## The two programs

| | MeasureMe | HeightEstimator |
|---|---|---|
| Form | Android app on device | Windows C++ in Visual Studio |
| Input | Shutter burst, or the Android photo picker | Type a filename into a console prompt, then pick units and overlay |
| Reference detection | OpenCV quad search plus MediaPipe pose, automatic | OpenCV contours inside the HOG person box, automatic |
| Reference objects | A4 21.0 cm, notebook 14.8 cm, wallet 11.0 cm, picked automatically | One fixed sheet, 8.5 by 11 in |
| Output | Height, margin, ambiguity warning, method warning | One number |
| Uncertainty | Margin widens by 5 cm when the reference is ambiguous, and pose-only fallback is labelled on screen | None in the README or source |
| Validation output | CSV in Downloads, 18 columns, photo saved beside it | None found in the repo |
| Accuracy claim | None | None, and the example outputs run from exact to 17.8 cm low and 12.7 cm high, plus one "Paper Not Found" |

## Measured here

| What | Result | How |
|---|---|---|
| Unit tests | 127 passed | `cd android && ./gradlew :app:testDebugUnitTest` |
| Classifier, 15 cm and 21 cm | Notebook and A4 | `ReferenceSelectionTest` |
| Camera crash from 2026-10-29 | Fixed. `Modifier.weight(0f)` on the shutter threw `IllegalArgumentException` on first composition | See below |
| Camera screen entries after the fix | 5 of 5 survived, no fatal exceptions | Loop `am start`, tap Measure Now, check `pidof` |
| Upload path | Picker opens, selection returns a URI, pipeline produces a result | Manual, Xiaomi Android 14 |
| Study row and CSV export | Row written and exported with the fallback flag set | Study data dialog, then Export CSV |
| CSV columns | 18 | `VALIDATION_CSV_HEADER` |
| Debug APK | 82.4 MB | `ls -l android/app/build/outputs/apk/debug/app-debug.apk` |

## Image audit, 2026-10-29

Qualified images found: zero. No public set with a held reference object, a full
body in frame and an independently verified stadiometer height was available.
Every candidate is therefore inconclusive rather than a data point.

| Candidate | Source | Why it didn't qualify |
|---|---|---|
| HeightEstimator sample photos | Repository | Labels aren't verified heights, no capture protocol, not stadiometer measured |
| Liu et al. 2018, PLOS ONE and Harvard Dataverse `10.7910/DVN/JH9A5K` | Peer reviewed, 31 adults, 744 photos | Sheet placed beside the subject rather than held, height by laser rangefinder, the UNSW copy is metadata only and Dataverse returned 403 |
| World Bank checkerboard pilot | Project report | Describes a plan, no public download or licence |
| sbarrington/height_weight_estimation_data | GitHub | CSVs only, photos not published, ground truth not stadiometer |
| BodyM | AWS Open Data, CC BY-NC 4.0 | Silhouettes, no reference object held |

The harness that turns a filled CSV into MAE, RMSE and bias is
`android/scripts/evaluate_accuracy.py`. It parses this app's own export format,
checked against a real one-row export that correctly printed the "N=1, not
statistically meaningful" warning.

## Things not measured, so don't claim them

There is no accuracy figure against verified heights. The audit above found zero
qualified images and there is no stadiometer ground truth for this app, so no
MAE, no RMSE and no "95 to 98%" claim appears here. The script computes those
numbers the moment a filled CSV exists.

No timing comparison against the desktop project was run. No comparison on arbitrary photos exists either. Both programs use a pixel ratio at
their core, and neither has a published benchmark.

Where MeasureMe actually pulls ahead is in use: reference selection without
typing anything, three reference classes, a stated uncertainty, and a
machine-readable audit trail. Both share the same geometric weakness, which is
that the reference has to sit at the person's depth. MeasureMe at least says so
on screen when the reference looks wrong.

## The crash that got fixed

```
java.lang.IllegalArgumentException: invalid weight 0.0; must be greater than zero
  at androidx.compose.foundation.layout.RowScopeInstance.weight(Row.kt:231)
  at com.measureme.app.ui.screens.CameraScreenKt$CameraOverlay$1$2.invoke(CameraScreen.kt:321)
```

The shutter button passed `Modifier.weight(0f)` to hold its width in a `Row`.
Compose rejects zero weight, so the camera screen died every time it opened. The
build passed. The JVM tests passed. Neither ever composed that screen. The
shutter now carries no weight and the flexible sides take `weight(1f)`.
