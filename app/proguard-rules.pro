# Keep @Keep annotated Firestore models and no-arg constructors
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class com.example.data.** {
    public <init>(...);
}
-keepclassmembers class com.example.friends.** {
    public <init>(...);
}

# Preserve generic signatures for Firestore CustomClassMapper
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations

# WorkManager Workers, RoomDatabase Impl (fixes room-runtime 2.6.1 R8 full-mode launch crash), & Update Receivers
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.example.update.UpdateInstallResultReceiver { *; }
-keep class com.example.update.UpdateDownloadCancelReceiver { *; }
-keep class com.example.notifications.MediaChatMessagingService { *; }
-keep class com.example.notifications.IncomingCallActionReceiver { *; }
-keep class com.example.notifications.IncomingCallRingingService { *; }
-keep class com.example.auth.PendingLogoutCleanupWorker { *; }

# Keep WebRTC native JNI classes
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Strip debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
