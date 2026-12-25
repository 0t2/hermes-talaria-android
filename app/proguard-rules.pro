# LiteRT's native code creates and reads its Java classes by name.
-keep class org.tensorflow.lite.** { *; }

# ML Kit, which Google's code scanner is built on, finds its parts by the class names listed in
# the manifest and makes them by reflection. Without this R8 drops their constructors: the parts
# go missing, the scanner is handed null, and the app crashes as the scanner starts.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# A widget's button names its class, which Glance makes by reflection. Glance's own rule keeps the
# class but not its constructor, so the button would do nothing.
-keepclassmembers class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
