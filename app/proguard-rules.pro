-keep public class com.tinghe.music.MainActivity
-keep public class com.tinghe.music.PlaybackService
-keep class com.whl.quickjs.** {
    *;
}
-keep class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
}
-dontwarn org.json.**
-dontwarn com.whl.quickjs.**
