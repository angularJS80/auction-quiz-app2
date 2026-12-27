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
-keep class androidx.work.impl.WorkDatabase {
    *;
}
