# Stamford data collection protocol

**Date:** Friday. **Subjects:** 30. **Build:** current debug APK, verified
before the first subject. Personal calibration off.

This is a measurement study, and not every photo will use the paper reference.
When the sheet is missed the model falls back to MediaPipe's 3D pose. Those rows
have to be marked and kept out of the A4 accuracy subset. Keep personal
calibration off so every estimate is raw and comparable. Don't retune the model
at the field site. Collect, record, analyse later.

## Before the first subject (about 10 minutes)

1. Install the build you intend to measure with.
   ```
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. Run one staged photo and confirm both HeightCalc lines appear. They prove the
   logging format on the phone is the one this protocol assumes.
   ```
   adb logcat -s HeightCalc
   ```
   You want a `studycsv` line that ends with the classification, the estimated
   width and the final width used, plus a summary line carrying `FallbackUsed`
   and `Margin`. With no calibration stored, the calibrated and raw heights are
   the same, which is the state the study runs in.
3. Charge the phone past 80%. Bring a stadiometer if you can borrow one,
   otherwise a rigid metric tape and a flat square for the head. Also bring the
   printed protocol, a pen, a clipboard, a fresh white A4 sheet per subject and a
   stand if you have one.

## Room setup

Pick a mid-tone or textured background so the white edge of the sheet shows up.
Avoid pure white walls, glare and strong backlight. Even light with some edge
contrast is what you want.

Tape two marks on the floor. The stand line goes where the whole body fits
comfortably in frame. The camera line sits about 2.5 m in front of it, centred on
the stand, phone vertical and the lens at chest height around 120 to 140 cm.

Practise once on a colleague: capture, result, log line. If the arm-extension
rejection fires, coach the pose until it doesn't. Elbows against the torso and
the sheet at chest height is the shape that works.

## Each subject, about 3 to 4 minutes

1. Assign the ID, `S01` through `S30`, and write it down first.
2. Measure ground truth. Shoes and socks off, heels together, back and heels to
   the wall, head level in the Frankfurt plane. Lower a square onto the crown and
   read to the nearest 0.5 cm.
3. Pose the subject. Facing the camera, standing naturally and still, holding a
   white A4 sheet flat against the chest in portrait orientation with elbows in.
   Frame crown through both heels with a little air above and below, and keep the
   paper fully visible.
4. Capture. Measure Now, then shoot from the camera line.
5. Wait for the result. If the photo is rejected or the sheet is obscured, coach
   and retake, and note the retake. A height alone does not mean A4 was used.
   Check `FallbackUsed` before this row goes into the A4 subset.
6. Log both HeightCalc lines. Record the estimate, the margin, the classified
   object, the estimated width, the width actually used and `FallbackUsed`. In
   the `studycsv` row, field 5 is the reference ratio height where -1 means no
   valid ratio, field 7 is the agreement warning, field 8 is `FallbackUsed`,
   field 9 is the classified object, field 10 is the estimated width and field
   11 is the width used.
7. For the A4 accuracy subset, take only rows with `FallbackUsed=false` whose
   object is A4. Keep fallback rows in a separate diagnostic set. Don't silently
   drop them, and record the warning and any retakes.

## The capture command

Clear the buffer first, then stream the whole session into one file. Every
subject appends to the same log.

```bash
adb logcat -c
adb logcat -v time HeightCalc:D *:S > friday_heightcalc.log
```

`HeightCalc:D *:S` hides every other tag, and `-v time` stamps each line. The
analyzer writes two lines per successful measurement. The first is
`studycsv,...` with the classification, the estimated physical width and the
width used after the fallback flag. The second is the readable summary with
`FinalHeight`, `Margin`, `FallbackUsed` and the warning text. The old
`WorldLandmark Height` probe is not emitted on this path, so don't wait for it
when checking that logging works.

Set the subject ID before each measurement, either from the Personal calibration
row on the result screen or with `--es debug_subject_id S01` in a debug launch
intent. It gets stamped into every `studycsv` line and shows `UNSET` otherwise.

Keep the calibration factor off during collection so the displayed estimate
equals the raw pose height. If a factor gets set by accident the CSV still keeps
the raw height in field 3, but record the incident and don't mix calibrated
values into the raw summary.

Leave the terminal running all session, stop it with Ctrl+C at the end, and keep
`friday_heightcalc.log` with the table. It is the audit copy of every number.

The column order is fixed, one line per successful photo:

```
studycsv,Subject_ID,Raw_PoseHeight,Calibrated_PoseHeight,ReferenceRatioHeight,Final_UI_Height,Agreement_Warning,FallbackUsed,Auto_Classified_Object,Estimated_Object_Width_cm,Final_Width_Used_cm
studycsv,S01,156.1157,156.1157,-1.0000,156,false,true,Ambiguous,25.0000,0.0
```

`FallbackUsed=true` means the displayed estimate did not come from an accepted
reference scale, so keep it out of the A4 subset. The summary line gives the
reason in its `warning` field and carries the margin. Keep both lines.
`ClassifiedObject=A4` on its own proves nothing. Check `FallbackUsed=false`.

Those `studycsv` lines are already CSV, so no regex is needed:

```python
import re, csv
rows = []
for line in open("friday_heightcalc.log"):
    m = re.search(r"studycsv,(.+)", line)
    if m:
        rows.append(m.group(1).split(","))
with open("friday_results.csv", "w", newline="") as f:
    w = csv.writer(f)
    w.writerow(["Subject_ID", "Raw_PoseHeight", "Calibrated_PoseHeight",
                "ReferenceRatioHeight", "Final_UI_Height", "Agreement_Warning",
                "FallbackUsed", "Auto_Classified_Object",
                "Estimated_Object_Width_cm", "Final_Width_Used_cm"])
    w.writerows(rows)
```

## Data table

Delta means app estimate minus ground truth, so a positive number reads tall.

```markdown
| Subject | Tape GT (cm) | App (cm) | Margin (cm) | Object | Est width (cm) | Width used (cm) | Fallback | Delta (cm) | Notes |
|---------|--------------|----------|-------------|--------|----------------|-----------------|----------|------------|-------|
| S01     |              |          |             |        |                |                 |          |            |       |
| S02     |              |          |             |        |                |                 |          |            |       |
| S03     |              |          |             |        |                |                 |          |            |       |
```

Copy that block into your notes file and extend it to S30.

## After collection, same day

Compute mean delta, standard deviation and max absolute delta separately for
accepted A4 rows and fallback rows. Combining the two methods hides exactly the
thing you are trying to measure.

Don't retune the model on site. The app estimate is the raw estimate while
calibration is off, and the ground truth plus the logged method flags are what
the later analysis needs.

Report the sample counts per method, mean delta, standard deviation, max
absolute delta, agreement warnings, and the reasons for any rejection.

## When something goes wrong

| Symptom | What to do |
|---|---|
| `FallbackUsed=true` | Keep it in the diagnostic set, not the A4 subset. Note the warning and margin. Improve contrast, get all edges visible, retake if the protocol allows. |
| Paper blends into the wall | Move to a textured or mid-tone background with soft shadow. Avoid glare and pure white behind the subject. |
| Paper partly hidden or the wrong object | Swap in a fresh white A4, hold it fully visible and flat at chest height. |
| Feet cut off | Step back or reframe until crown and both heels are inside the image. |
| `adb: no devices` | Re-plug USB, run `adb devices`, accept the prompt on the phone. |
| Log file empty | Run `adb devices` first, then re-check the sanity lines from the setup section. |
