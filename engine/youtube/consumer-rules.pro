# Keep kotlinx.serialization models used in engine:youtube
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.videotranscript.engine.youtube.**$$serializer { *; }
-keepclassmembers class dev.videotranscript.engine.youtube.** {
    *** Companion;
}
-keepclasseswithmembers class dev.videotranscript.engine.youtube.** {
    kotlinx.serialization.KSerializer serializer(...);
}
