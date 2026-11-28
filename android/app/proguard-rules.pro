# Consumer keep rules for the two native libraries.
#
# There are deliberately NO keep rules for our own pipeline, capture or detect
# packages: R8 may rename, inline and prune them. The tuned wall calibration
# lives in a single class with instance fields (WallCalibration) so it cannot
# be inlined into every call site.
#
# Never ship app/build/outputs/mapping/release/mapping.txt.

# MediaPipe Tasks reaches some classes from native code / reflection.
-keep class com.google.mediapipe.** { *; }

# OpenCV's Java classes register native methods by class name.
-keep class org.opencv.** { *; }

# Optional MediaPipe proto / annotation-processor types referenced by the
# library but not needed at runtime. Suppressing these lets R8 finish without
# keeping any of our own code.
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
-dontwarn javax.annotation.processing.**
-dontwarn javax.lang.model.**
