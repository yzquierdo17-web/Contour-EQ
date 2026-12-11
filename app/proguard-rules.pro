-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.contour.eq.**$$serializer { *; }
-keepclassmembers class com.contour.eq.** { *** Companion; }
-keepclasseswithmembers class com.contour.eq.** { kotlinx.serialization.KSerializer serializer(...); }

# Shizuku user service is created by class name
-keep class com.contour.eq.pro.ShellService { *; }
-keep class com.contour.eq.pro.IShellService { *; }
-keep class com.contour.eq.pro.IShellService$* { *; }
