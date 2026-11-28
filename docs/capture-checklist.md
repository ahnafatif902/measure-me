# On-device capture checklist

This is the short version for a field test tomorrow. The full 30-subject study
lives in `stamford-collection-protocol.md`, and that one covers the whole
session. Print this page, work top to bottom, and use the protocol when you need
the study detail.

## Before the subject arrives (5 minutes)

1. Make sure the installed APK matches this checkout. If you are not sure,
   rebuild and reinstall:
   ```
   ./gradlew :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. Check the app with no subject in the room. It should open, reach the camera
   from Measure Now, and not say "keeps stopping". The card should show the
   three reference icons and the line "Hold an A4 sheet, wallet, or notebook
   flat against your chest and fill the frame." The upload icon at the bottom
   left should open the photo picker.
3. Clear the log, take one shot of anything with a person in it, then check for
   crashes:
   ```
   adb logcat -d | grep -c "FATAL EXCEPTION"   # want 0
   ```
4. Start the session log. It catches every measurement from here on:
   ```
   adb logcat -c
   adb logcat -v time HeightCalc:D *:S > field_heightcalc.log
   ```
5. Leave personal calibration off. You want raw numbers.
6. Bring an A4 sheet (21.0 by 29.7 cm), an A5 notebook (14.8 by 21.0 cm), a
   bi-fold wallet (about 11.0 cm), a tape for ground truth, and a stand.

## Room setup

Put the subject 2.5 to 3 m from the camera, against a textured or mid-tone
background. A bare white wall is the worst choice, because the sheet edges
disappear into it.

Stand the phone vertically at chest height, around 120 to 140 cm, with the lens
level. Use even light, keep glare off the held object, and don't backlight the
subject. Tape the spot where the subject stands so framing stays identical
between object trials.

## Framing rules for every shot

Get the whole body in, crown to both heels, with a little air above the head and
below the feet. Feet cut off means the frame is wrong and the app will say so.

The subject faces the camera, stands still, and keeps their elbows in against
the torso. The object is held flat against the chest in portrait orientation
with all four edges visible, because the detector reads the short edge. Hold it
at body depth, not out toward the lens. One object per shot, so no wallet tucked
inside the notebook.

## Shot list

Do A4 first, since it is the acceptance criterion. Then notebook, then wallet.

| Shot | Object | What the result should show |
|---|---|---|
| A1 | A4 (21.0 cm) | A4 accepted, no ambiguous warning, margin without the extra widening |
| A2 | A4, second run | Same as A1, within about 2 cm of it |
| N1 | A5 notebook (14.8 cm) | Classified as Notebook, 13.5 to 16.0 cm band |
| W1 | Wallet (about 11.0 cm) | Classified as Wallet, 9.5 to 12.5 cm band |
| F1 | No object | Ambiguous reference, 3D pose fallback, wider margin |

Log the HeightCalc lines after each shot, or read them off the result screen:
estimated width, classified object, `FallbackUsed`, final height, margin.

A shot counts as accepted when `FallbackUsed=false` and the classified object
matches what was actually held. Anything else still counts as data. Keep the
shot, note the warning, retake once if you have time, and never quietly drop a
fallback row.

## Ground truth

Once per subject. Shoes and socks off, heels together, back and heels against
the wall, head level. Bring a square down onto the crown and read to the nearest
0.5 cm. Write the number down before taking any app shot, never after.

## Export, two ways

Save each accepted shot from the result screen through Details, then Study data,
typing the tape height each time. After the last shot, export the CSV and pull
it:

```
adb pull /sdcard/Download/MeasureMe_Data ./field_results
```

Check the file has a header and, per row, `Auto_Classified_Object`,
`Estimated_Object_Width_cm`, `Reference_Width_Used_cm`, `FallbackUsed` and
`PitchAngle`. Then cross-check against the logcat copy:

```
python android/scripts/evaluate_accuracy.py field_results/.../measurements.csv
```

With five accepted rows or fewer the script warns that the numbers aren't
statistically meaningful. That warning is correct on a field day. Don't quote an
accuracy figure off three or five people.

## Right after the session

Stop the logcat with Ctrl+C and keep `field_heightcalc.log` beside the CSV.

Compute mean signed bias and per-object MAE over accepted rows only, meaning
`FallbackUsed=false` with a matching object. Fallback rows stay in their own
subset with the warning text attached. Report how many there were, and don't
blend them into the accepted numbers.

List every rejected or errored photo with the reason: feet cut off, sheet edge
hidden, arm extended, corrupt frame. The A4 check is verified on device once A1,
and ideally A2, shows the accepted A4 band with `FallbackUsed=false` and a width
inside 19.5 to 22.5 cm.

## When something goes wrong

| What you see | What to try |
|---|---|
| Ambiguous reference on an A4 shot | Sheet isn't flat, an edge is hidden, or it's tilted. Reseat it against the chest, fill more frame, retake. |
| No edges found on white | Move the subject or find a mid-tone backdrop. |
| Feet cut off | Step the camera back or raise it, then reframe. |
| Arm-extended rejection | Elbows in against the torso, retake. |
| App keeps stopping | `adb logcat -d \| grep -A 30 FATAL` and send the trace. Don't restart blind. |
