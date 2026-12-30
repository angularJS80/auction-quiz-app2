# Project specific ProGuard rules for 365 Auction Quiz

# Preserve line numbers and source file names for deobfuscation and crash analysis
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Protect WebView JavaScript Interface methods and classes from being stripped or renamed by R8
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.auctionquiz.app.bridge.** {
    *;
}

# Preserve data models and JSON payload classes used across the Web-Android bridge
-keep class com.auctionquiz.app.data.** {
    *;
}
-keep class com.auctionquiz.app.billing.** {
    *;
}
-keep class com.android.billingclient.** {
    *;
}
-keep class com.auctionquiz.app.notifications.PushMessage* {
    *;
}
-keep class com.auctionquiz.app.network.NetworkStatus {
    *;
}
-keep class com.auctionquiz.app.ui.LaunchTarget {
    *;
}
-keep class com.auctionquiz.app.ui.screens.JsDialogState {
    *;
}

# R8 Full Mode compatibility for Room / WorkManager (used transitively by Google Mobile Ads)
# room-runtime 2.2.5 ships `-keep class * extends androidx.room.RoomDatabase` without `{ <init>(); }`,
# causing R8 Full Mode to strip WorkDatabase_Impl.<init>() and hollow out its DAO methods.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.impl.WorkDatabase {
    *;
}
-keep class androidx.work.impl.WorkDatabase_Impl {
    *;
}
-keep class androidx.work.impl.WorkDatabase_Impl$* {
    *;
}
-keep class androidx.work.impl.model.**_Impl {
    *;
}
-keep class * extends androidx.work.InputMerger {
    <init>();
}
-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.startup.Initializer {
    <init>();
    *** create(android.content.Context);
}
-keep class * implements androidx.savedstate.SavedStateRegistry$AutoRecreated {
    <init>();
}
-keep class kotlinx.coroutines.CoroutineExceptionHandler {
    *;
}
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory {
    *;
}
