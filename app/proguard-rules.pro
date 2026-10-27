# Keep attributes used by runtime reflection in the native-backed libraries.
-keepattributes *Annotation*
-keepattributes Signature

# Keep MediaPipe / LiteRT-LM classes that are reached through JNI.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.android.gms.tflite.** { *; }

# MediaPipe's retrieval AAR references optional graph/profiler protos that it does not package.
# The app uses the retrieval/embedding path, not these graph template APIs.
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
