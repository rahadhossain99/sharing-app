# Keep Jholok data models, enums, and ViewModel
-keep class com.jholok.share.model.** { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}
-keep class org.json.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn androidx.camera.**
