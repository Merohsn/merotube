# Keep JNA & UniFFI generated classes and @Structure.FieldOrder annotations
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep @com.sun.jna.Structure$FieldOrder class * { *; }
-keep class uniffi.yt_core_ffi.** { *; }
-dontwarn java.awt.**
-dontwarn javax.swing.**

# The new-video check: WorkManager builds the worker by name and the check must keep
# its feed URL and Atom parser intact.
-keep class com.ytrust.android.notifications.** { *; }
-keepclassmembers class com.ytrust.android.notifications.** { *; }

# WorkManager: the worker is built by name and its implementation must survive shrinking.
-keep class androidx.work.** { *; }
-keep class androidx.startup.** { *; }
-dontwarn androidx.work.**
