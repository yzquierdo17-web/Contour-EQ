-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.contour.eq.**$$serializer { *; }
-keepclassmembers class com.contour.eq.** { *** Companion; }
-keepclasseswithmembers class com.contour.eq.** { kotlinx.serialization.KSerializer serializer(...); }

# Shizuku user service is created by class name
-keep class com.contour.eq.pro.ShellService { *; }
-keep class com.contour.eq.pro.IShellService { *; }
-keep class com.contour.eq.pro.IShellService$* { *; }

# Keep Contour's own code un-renamed: crash reports stay readable and nothing of ours
# can be broken by shrinking. Libraries are still optimised.
-keep class com.contour.eq.** { *; }
-keepattributes SourceFile,LineNumberTable
