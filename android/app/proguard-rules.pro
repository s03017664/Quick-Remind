# Keep Kotlin Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.npl.quickremind.data.**$$serializer { *; }
-keepclassmembers class com.npl.quickremind.data.** { *** Companion; }
-keep,includedescriptorclasses class com.npl.quickremind.nlp.**$$serializer { *; }
-keepclassmembers class com.npl.quickremind.nlp.** { *** Companion; }
