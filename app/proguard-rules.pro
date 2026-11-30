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

# Preserve no-arg constructors for RoomDatabase subclasses (e.g. WorkManager's WorkDatabase_Impl),
# instantiated reflectively by Room.getGeneratedImplementation. room-runtime 2.2.5 omits <init>()
# in its consumer rules, causing R8 full mode to strip the constructor.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}

# Preserve no-arg constructors for WorkManager InputMerger subclasses (e.g. OverwritingInputMerger),
# instantiated reflectively by InputMerger.fromClassName under R8 full mode.
-keep class * extends androidx.work.InputMerger {
    <init>();
}
