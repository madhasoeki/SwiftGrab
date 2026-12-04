# Keep method/class names readable to protect youtubedl-android JNI & Jackson reflection
-dontobfuscate

# Preserve youtubedl-android, ffmpeg, and aria2c JNI / Python wrapper classes
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
-keep class com.yausername.aria2c.** { *; }

# Preserve Jackson annotations & reflective deserializers used by youtubedl-android
-keep class com.fasterxml.jackson.** { *; }

# Suppress optional/desktop/server references from transitive libraries
-dontwarn com.fasterxml.jackson.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.apache.commons.io.**
-dontwarn javax.naming.**
-dontwarn java.awt.**
