# ML Kit pose detection & selfie segmentation ship models through reflective loaders.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_pose** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_segmentation** { *; }

# Google AI Edge LiteRT JNI bridges.
-keep class com.google.ai.edge.litert.** { *; }

# kotlinx.serialization keeps generated serializers on the companion.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.discflightschool.** {
    *** Companion;
}
-keepclasseswithmembers class com.discflightschool.** {
    kotlinx.serialization.KSerializer serializer(...);
}
