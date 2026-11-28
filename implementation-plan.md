# Implementation Plan: Real Computer-Vision Pipeline for A4 Sheet Height Measurement

## Overview
Replace the mock measurement shell with a real, honest computer-vision pipeline for a subject holding an A4 sheet, and refine the camera experience with live document lock, measurement overlays, and co-planarity rejection.

## Key Requirements
- No fake success, dummy heights, or hardcoded result values
- Strict instruction: "Hold the A4 sheet flat against your body. Keep all four corners visible."
- Reject when sheet appears too large relative to torso or pose shows extended arms
- Implement `DocumentDetector` with OpenCV `findContours`, `approxPolyDP`, four-corner filtering, A4 ratio `1.414` in both orientations
- Require the same rectangle in 3 consecutive frames before locking
- Measure crown → lowest visible heel/toe Euclidean distance and the A4 short edge
- Reject heights outside `120–230 cm` as bad detections
- Camera UI: green quadrilateral around the sheet, vertical crown→feet measurement line, visible `Locked` state
- Do not add external 3D motion-capture or alternative pose libraries

## File-by-File Implementation Plan

### 1. A4Detector.kt (Enhanced)
**Current State**: Basic OpenCV contour detector with portrait-only validation
**Changes Needed**:
- Add support for landscape orientation detection
- Update aspect ratio validation to accept both portrait (1.414) and landscape (1/1.414)
- Improve corner detection with better sub-pixel refinement
- Add tolerance for finger occlusion at corners
- Update validation to accept both orientations as valid A4 sheets

**Key Changes**:
```kotlin
// New constants for both orientations
const val A4_ASPECT_PORTRAIT = 1.414
const val A4_ASPECT_LANDSCAPE = 1.0 / A4_ASPECT_PORTRAIT

// Update validation logic to accept both orientations
fun isValidA4Ratio(ratio: Double): Boolean {
    return ratio >= A4_ASPECT_LANDSCAPE && ratio <= A4_ASPECT_PORTRAIT
}
```

### 2. ReferenceGeometry.kt (Enhanced)
**Current State**: Portrait-only A4 validation with wall-plane assumptions
**Changes Needed**:
- Support both portrait and landscape A4 sheet orientations
- Use the A4 short edge (21 cm) as the reference measurement in both orientations
- Update `validateWall` to detect orientation and apply appropriate validation
- Add orientation detection logic
- Update `solveWall` to work with both orientations

**Key Changes**:
```kotlin
// Update validation to handle both orientations
fun validateWall(corners: List<Px>): WallCheck {
    // ... existing code ...
    
    // Detect orientation and apply appropriate validation
    val isPortrait = verticalLen > horizontalLen
    
    if (isPortrait) {
        // Portrait validation (existing logic)
        if (ratio < calibration.portraitRatioMin || ratio > calibration.portraitRatioMax) {
            return WallCheck.Reject.NOT_A4
        }
    } else {
        // Landscape validation - use short edge as reference
        val landscapeRatio = horizontalLen / verticalLen
        if (landscapeRatio < calibration.landscapeRatioMin || landscapeRatio > calibration.landscapeRatioMax) {
            return WallCheck.Reject.NOT_A4
        }
    }
    
    // Return the short edge width for both orientations
    val shortEdgePx = if (isPortrait) horizontalLen else verticalLen
    return WallCheck.Ok(widthPx = shortEdgePx, heightPx = max(horizontalLen, verticalLen))
}
```

### 3. PreviewRefAnalyzer.kt (Enhanced)
**Current State**: State machine for live detection with 5-frame lock
**Changes Needed**:
- Update lock requirement from 5 to 3 consecutive frames
- Add co-planarity rejection logic (detect extended arms)
- Improve state machine for better user experience
- Add orientation detection to state

**Key Changes**:
```kotlin
// Update lock frame requirement
companion object {
    const val FRAME_STRIDE = 3
    const val LOCK_FRAMES = 3  // Changed from 5
    const val UNLOCK_FRAMES = 2
}

// Add co-planarity check
private fun isCoPlanar(pose: PoseLandmarkList): Boolean {
    // Check if arms are extended (elbow-wrist distance too large)
    val leftElbow = pose.getLandmark(PoseLandmark.LEFT_ELBOW)
    val leftWrist = pose.getLandmark(PoseLandmark.LEFT_WRIST)
    val rightElbow = pose.getLandmark(PoseLandmark.RIGHT_ELBOW)
    val rightWrist = pose.getLandmark(PoseLandmark.RIGHT_WRIST)
    
    // Extended arm threshold (in pixels)
    val extendedArmThreshold = 150.0
    
    val leftArmExtended = leftElbow?.let { elbow ->
        leftWrist?.let { wrist ->
            val distance = sqrt(
                (wrist.x - elbow.x).pow(2) + (wrist.y - elbow.y).pow(2)
            )
            distance > extendedArmThreshold
        } ?: false
    } ?: false
    
    val rightArmExtended = rightElbow?.let { elbow ->
        rightWrist?.let { wrist ->
            val distance = sqrt(
                (wrist.x - elbow.x).pow(2) + (wrist.y - elbow.y).pow(2)
            )
            distance > extendedArmThreshold
        } ?: false
    } ?: false
    
    // Reject if either arm is extended
    return !leftArmExtended && !rightArmExtended
}
```

### 4. WallCalibration.kt (Enhanced)
**Current State**: Calibration values for wall-mounted sheets
**Changes Needed**:
- Add landscape orientation calibration parameters
- Update plausibility range to 120-230 cm (was 120-235)
- Add co-planarity validation parameters

**Key Changes**:
```kotlin
// Add landscape orientation parameters
@JvmField val landscapeRatioMin: Double = 0.65  // 1/1.54
@JvmField val landscapeRatioMax: Double = 0.80  // 1/1.25

// Update plausibility range
@JvmField val plausibleHeightMinCm: Double = 120.0
@JvmField val plausibleHeightMaxCm: Double = 230.0  // Changed from 235

// Add co-planarity parameters
@JvmField val maxArmExtensionPx: Double = 150.0
```

### 5. PoseAnalyzer.kt (Enhanced)
**Current State**: Pose analysis with world landmarks
**Changes Needed**:
- Add crown to heel/toe measurement logic
- Implement co-planarity check
- Update error handling for extended arms

**Key Changes**:
```kotlin
// Add crown to heel/toe measurement
fun measureHeight(pose: PoseLandmarkList, a4WidthPx: Double): Double {
    val crown = pose.getLandmark(PoseLandmark.NOSE)
    val leftHeel = pose.getLandmark(PoseLandmark.LEFT_HEEL)
    val rightHeel = pose.getLandmark(PoseLandmark.RIGHT_HEEL)
    val leftFootIndex = pose.getLandmark(PoseLandmark.LEFT_FOOT_INDEX)
    val rightFootIndex = pose.getLandmark(PoseLandmark.RIGHT_FOOT_INDEX)
    
    // Find the lowest visible point (heel or toe)
    val lowestPoint = listOfNotNull(leftHeel, rightHeel, leftFootIndex, rightFootIndex)
        .minByOrNull { it.y }
    
    if (crown == null || lowestPoint == null) {
        throw MeasureMeException.PoseDetectionFailed("Missing landmarks")
    }
    
    val crownLowestDistance = sqrt(
        (lowestPoint.x - crown.x).pow(2) + (lowestPoint.y - crown.y).pow(2)
    )
    
    // Calculate height using A4 short edge as reference
    val heightCm = ReferenceGeometry.A4_SHORT_CM * (crownLowestDistance / a4WidthPx)
    
    // Validate height is within plausible range
    if (heightCm < WallCalibration.current.plausibleHeightMinCm || 
        heightCm > WallCalibration.current.plausibleHeightMaxCm) {
        throw MeasureMeException.InvalidHeightRange(heightCm)
    }
    
    return heightCm
}
```

### 6. CameraScreen.kt (Enhanced)
**Current State**: Camera UI with shutter binding
**Changes Needed**:
- Update instruction text to "Hold the A4 sheet flat against your body. Keep all four corners visible."
- Add green quadrilateral overlay for detected A4 sheet
- Add vertical crown→feet measurement line
- Show "Locked" state when document is locked
- Disable shutter when co-planarity violation detected

**Key Changes**:
```kotlin
// Update instruction text
private val instructionText = "Hold the A4 sheet flat against your body. Keep all four corners visible."

// Add overlay for A4 sheet detection
@Composable
fun A4SheetOverlay(quad: List<Px>, isLocked: Boolean) {
    Canvas(modifier = Modifier.fillSize()) {
        // Draw green quadrilateral around detected sheet
        drawQuad(
            points = quad.map { Offset(it.x, it.y) },
            color = if (isLocked) Color.Green else Color.LightGreen,
            strokeWidth = 3.dp.toPx()
        )
    }
}

// Add measurement line overlay
@Composable
fun HeightMeasurementLine(crown: Px, feet: Px, isLocked: Boolean) {
    Canvas(modifier = Modifier.fillSize()) {
        drawLine(
            start = Offset(crown.x, crown.y),
            end = Offset(feet.x, feet.y),
            color = if (isLocked) Color.Red else Color.LightRed,
            strokeWidth = 2.dp.toPx()
        )
    }
}
```

### 7. ResultScreen.kt (Enhanced)
**Current State**: Displays hardcoded "175 cm · ±3 cm"
**Changes Needed**:
- Display real measurement with calculated margin
- Remove hardcoded values
- Update to show measurement from real analysis

**Key Changes**:
```kotlin
@Composable
fun ResultScreen(
    heightCm: Double,
    marginCm: Double,
    onMeasureAgain: () -> Unit
) {
    Column(
        modifier = Modifier.fillSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "${String.format("%.1f", heightCm)} cm · ±${String.format("%.1f", marginCm)} cm",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold
        )
        
        // Range bar visualization
        HeightRangeBar(heightCm, marginCm)
        
        Button(onClick = onMeasureAgain) {
            Text("Measure again")
        }
    }
}
```

### 8. ErrorScreen.kt (Enhanced)
**Current State**: Contains wall-specific copy
**Changes Needed**:
- Update error messages for A4 sheet holding
- Add specific error for extended arms
- Update rejection messages

**Key Changes**:
```kotlin
sealed class MeasureMeException {
    // ... existing exceptions ...
    
    class ExtendedArmsException : MeasureMeException("Hold the paper flat against your body.")
    class CoPlanarityViolationException : MeasureMeException("Sheet must be held flat against your body.")
}
```

### 9. Types.kt (Enhanced)
**Current State**: Basic landmark types
**Changes Needed**:
- Add elbow and wrist indices for arm extension checks
- Update landmark topology for heel/toe detection

**Key Changes**:
```kotlin
object PoseLandmark {
    // ... existing indices ...
    
    // Add elbow and wrist indices for arm extension checks
    const val LEFT_ELBOW = 13
    const val RIGHT_ELBOW = 14
    const val LEFT_WRIST = 15
    const val RIGHT_WRIST = 16
    
    // Add heel and toe indices
    const val LEFT_HEEL = 31
    const val RIGHT_HEEL = 32
    const val LEFT_FOOT_INDEX = 27
    const val RIGHT_FOOT_INDEX = 28
}
```

## Implementation Order

1. **Phase 1: Core Detection Enhancement**
   - Update A4Detector to handle both orientations
   - Enhance ReferenceGeometry for short-edge measurement
   - Update WallCalibration with new parameters

2. **Phase 2: Live Camera Experience**
   - Modify PreviewRefAnalyzer for 3-frame lock
   - Add co-planarity rejection logic
   - Update camera UI with overlays

3. **Phase 3: Measurement Pipeline**
   - Enhance PoseAnalyzer for crown→heel/toe measurement
   - Update ResultScreen with real measurements
   - Refine error handling

4. **Phase 4: Testing and Validation**
   - Update WorldHeightTest.kt with new test cases
   - Test both portrait and landscape orientations
   - Validate co-planarity rejection logic

## Testing Strategy

1. **Unit Tests**:
   - Update A4Detector tests for both orientations
   - Add ReferenceGeometry tests for landscape validation
   - Test co-planarity detection logic

2. **Integration Tests**:
   - Test full measurement pipeline with real images
   - Validate lock/unlock behavior
   - Test error handling scenarios

3. **Manual Testing**:
   - Test with both portrait and landscape sheets
   - Validate co-planarity rejection
   - Test measurement accuracy

## Success Criteria

- [ ] No more hardcoded "175 cm" values
- [ ] Real measurements using A4 short edge reference
- [ ] 3-frame lock requirement implemented
- [ ] Co-planarity rejection working
- [ ] Both portrait and landscape orientations supported
- [ ] Heights outside 120-230 cm range rejected
- [ ] UI shows green quadrilateral and measurement line
- [ ] "Locked" state visible when document is locked
- [ ] Instruction text updated to "Hold the A4 sheet flat against your body. Keep all four corners visible."