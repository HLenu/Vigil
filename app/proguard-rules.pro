# Keep kotlinx.serialization DTOs and Navigation Compose routes
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keep,includedescriptorclasses class dev.vigil.komari.**$$serializer { *; }
-keepclassmembers class dev.vigil.komari.ui.navigation.** { *; }
