# Keep component names referenced by the manifest and accessibility configuration.
-keep public class * extends android.app.Service { *; }
-keep public class * extends android.app.Activity { *; }
-keep public class * extends android.accessibilityservice.AccessibilityService { *; }
-keep class com.example.jarvisroamie.MainActivity { *; }
-keep class com.example.jarvisroamie.JarvisOverlayService { *; }
-keep class com.example.jarvisroamie.JarvisAccessibilityService { *; }
-keep class com.example.jarvisroamie.ScreenExplainActivity { *; }
-keep class com.example.jarvisroamie.ScreenCaptureService { *; }
-keepattributes SourceFile,LineNumberTable
