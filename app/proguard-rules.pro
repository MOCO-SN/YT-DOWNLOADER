# Add project specific ProGuard/R8 rules here.
# By default, the flags in this file are appended to flags specified
# in the Android SDK's proguard-android-optimize.txt.
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Preserve Java-to-Python callback method invoked by Chaquopy
-keep interface msn.mocosn.cryo.MainActivity$DownloadCallback {
    public void onProgress(int);
}
-keepclassmembers class * implements msn.mocosn.cryo.MainActivity$DownloadCallback {
    public void onProgress(int);
}

# Preserve FFmpegKit & MediaMuxerHelper accessed from Python (Chaquopy)
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**
-keep class msn.mocosn.cryo.MediaMuxerHelper { *; }
