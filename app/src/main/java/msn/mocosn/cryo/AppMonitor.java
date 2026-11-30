package msn.mocosn.cryo;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityManager;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Utility for checking overlay/usage/accessibility permissions and detecting
 * whether YouTube is currently in the foreground.
 */
public final class AppMonitor {

    public static final Set<String> YOUTUBE_PACKAGES = new HashSet<>(Arrays.asList(
            "com.google.android.youtube",
            "com.android.youtube.premium",
            "app.revanced.android.youtube",
            "com.vanced.android.youtube"
    ));

    private AppMonitor() {}

    public static boolean isYouTubePackage(String packageName) {
        return packageName != null && YOUTUBE_PACKAGES.contains(packageName);
    }

    public static boolean hasOverlayPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        return Settings.canDrawOverlays(context);
    }

    public static void requestOverlayPermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + context.getPackageName())
            );
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        }
    }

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

    public static boolean isAccessibilityEnabled(Context context) {
        if (FloatingAssistantState.isAccessibilityActive()) {
            return true;
        }

        ComponentName expected = new ComponentName(context, YouTubeAccessibilityService.class);

        // 1. Check via AccessibilityManager (handles all OEM component formats)
        try {
            AccessibilityManager am =
                    (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                List<AccessibilityServiceInfo> enabledList =
                        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (enabledList != null) {
                    for (AccessibilityServiceInfo info : enabledList) {
                        if (info != null && info.getResolveInfo() != null
                                && info.getResolveInfo().serviceInfo != null) {
                            ServiceInfo si = info.getResolveInfo().serviceInfo;
                            if (expected.getPackageName().equals(si.packageName)
                                    && expected.getClassName().equals(si.name)) {
                                return true;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        // 2. Fallback: parse ENABLED_ACCESSIBILITY_SERVICES normalizing short & full ComponentNames
        try {
            String enabledServices = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (TextUtils.isEmpty(enabledServices)) {
                return false;
            }
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabledServices);
            while (splitter.hasNext()) {
                String entry = splitter.next();
                ComponentName parsed = ComponentName.unflattenFromString(entry);
                if (expected.equals(parsed)
                        || entry.equalsIgnoreCase(expected.flattenToString())
                        || entry.equalsIgnoreCase(expected.flattenToShortString())) {
                    return true;
                }
            }
        } catch (Exception ignored) {}

        return false;
    }

    public static void requestAccessibilitySettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static String getForegroundPackage(Context context) {
        if (!hasUsageAccess(context)) return null;

        UsageStatsManager manager =
                (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        if (manager == null) return null;

        long end = System.currentTimeMillis();
        long start = end - 120_000L; // Last 2 minutes of transition events

        UsageEvents events = manager.queryEvents(start, end);
        String latestPackage = null;
        long latestTime = 0;

        if (events != null) {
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
        }

        if (latestPackage != null) {
            return latestPackage;
        }

        // Fallback if user has stayed in the same app longer than the event window
        List<UsageStats> stats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                end - 3_600_000L,
                end
        );
        if (stats != null) {
            long newestUsed = 0;
            for (UsageStats stat : stats) {
                if (stat.getLastTimeUsed() > newestUsed) {
                    newestUsed = stat.getLastTimeUsed();
                    latestPackage = stat.getPackageName();
                }
            }
        }

        return latestPackage;
    }

    public static boolean isPackageForeground(Context context, String packageName) {
        return packageName != null && packageName.equals(getForegroundPackage(context));
    }

    public static boolean isYouTubeForeground(Context context) {
        return isYouTubePackage(getForegroundPackage(context));
    }
}
