
package msn.mocosn.cryo;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

public final class AppMonitor {

    private AppMonitor() {}

    public static boolean hasUsageAccess(Context context) {
        AppOpsManager appOps =
                (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);

        if (appOps == null) return false;

        int mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                context.getPackageName()
        );

        return mode == AppOpsManager.MODE_ALLOWED;
    }

    public static void requestUsageAccess(Context context) {
        Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static String getForegroundPackage(Context context) {

        if (!hasUsageAccess(context)) return null;

        UsageStatsManager manager =
                (UsageStatsManager) context.getSystemService(
                        Context.USAGE_STATS_SERVICE
                );

        if (manager == null) return null;

        long end = System.currentTimeMillis();
        long start = end - 60_000L; // Last 60 seconds

        UsageEvents events = manager.queryEvents(start, end);

        if (events == null) return null;

        String latestPackage = null;
        long latestTime = 0;

        UsageEvents.Event event = new UsageEvents.Event();

        while (events.hasNextEvent()) {
            events.getNextEvent(event);

            int type = event.getEventType();

            boolean resumed;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resumed = type == UsageEvents.Event.ACTIVITY_RESUMED;
            } else {
                resumed = type == UsageEvents.Event.MOVE_TO_FOREGROUND;
            }

            if (resumed && event.getTimeStamp() >= latestTime) {
                latestTime = event.getTimeStamp();
                latestPackage = event.getPackageName();
            }
        }

        return latestPackage;
    }

    public static boolean isPackageForeground(
            Context context,
            String packageName
    ) {
        return packageName != null &&
                packageName.equals(getForegroundPackage(context));
    }

    public static boolean isYouTubeForeground(Context context) {
        return isPackageForeground(
                context,
                "com.google.android.youtube"
        );
    }
}
