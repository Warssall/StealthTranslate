-keep class com.stealthtranslate.** { *; }
-keep class org.vosk.** { *; }
-keep class cz.adaptech.tesseract4android.** { *; }
-dontwarn org.vosk.**

# JNA (Vosk native bridge) resolves symbols reflectively.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
