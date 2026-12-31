# OmniCam ProGuard rules.
# Hilt, CameraX, and Kotlinx Serialization ship their own consumer rules;
# the keeps below pin the app's own model graph (M12 hardening) so the
# release build never strips/obfuscates the serialized profile schema
# used by the diagnostics JSON export.

# Keep the full profile/settings model graph intact.
-keep class org.omnicam.profiler.model.** { *; }
-keep class org.omnicam.profiler.Quirk* { *; }
-keep class org.omnicam.profiler.QuirksFile* { *; }
-keep class org.omnicam.settings.model.** { *; }
-keep class org.omnicam.camera.ManualControlState { *; }
-keep class org.omnicam.camera.ProCaptureResult { *; }

# kotlinx.serialization generated serializers referenced reflectively.
-keepattributes Signature, InnerClasses, EnclosingMethod
