# Only for the "releaseTest" variant the emulator tests run: same as release, but keeps
# the AndroidX/Kotlin pieces the test framework calls into from outside the app.
-keep class androidx.tracing.** { *; }
-keep class androidx.compose.ui.** { *; }
-keep class androidx.compose.runtime.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.activity.** { *; }
-keep class androidx.core.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
