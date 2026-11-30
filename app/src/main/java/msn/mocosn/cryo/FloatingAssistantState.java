package msn.mocosn.cryo;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Thread-safe shared state between AppMonitor, optional YouTubeAccessibilityService,
 * FloatingOverlayService, and MainActivity.
 */
public final class FloatingAssistantState {

    public interface Listener {
        void onStateChanged();
    }

    private static volatile boolean serviceRunning = false;
    private static volatile boolean accessibilityActive = false;
    private static volatile boolean youtubeInForeground = false;
    private static volatile boolean viewingVideo = false;
    private static volatile String detectedTitle = "";
    private static volatile String detectedUrl = "";
    private static volatile long lastVideoDetectedAt = 0L;

    private static final Set<Listener> listeners = new CopyOnWriteArraySet<>();

    private FloatingAssistantState() {}

    public static void addListener(Listener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public static void removeListener(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public static boolean isServiceRunning() {
        return serviceRunning;
    }

    public static void setServiceRunning(boolean running) {
        if (serviceRunning != running) {
            serviceRunning = running;
            notifyListeners();
        }
    }

    public static boolean isAccessibilityActive() {
        return accessibilityActive;
    }

    public static void setAccessibilityActive(boolean active) {
        if (accessibilityActive != active) {
            accessibilityActive = active;
            if (!active) {
                viewingVideo = false;
                detectedTitle = "";
                detectedUrl = "";
            }
            notifyListeners();
        }
    }

    public static boolean isYoutubeInForeground() {
        return youtubeInForeground;
    }

    public static void setYoutubeInForeground(boolean inForeground) {
        if (youtubeInForeground != inForeground) {
            youtubeInForeground = inForeground;
            if (!inForeground) {
                viewingVideo = false;
            }
            notifyListeners();
        }
    }

    public static boolean isViewingVideo() {
        return viewingVideo;
    }

    public static String getDetectedTitle() {
        return detectedTitle != null ? detectedTitle : "";
    }

    public static String getDetectedUrl() {
        return detectedUrl != null ? detectedUrl : "";
    }

    public static long getLastVideoDetectedAt() {
        return lastVideoDetectedAt;
    }

    public static void updateVideoDetection(boolean isViewing, String title, String url) {
        String safeTitle = title != null ? title.trim() : "";
        String safeUrl = url != null ? url.trim() : "";

        boolean changed = viewingVideo != isViewing
                || (!safeTitle.isEmpty() && !safeTitle.equals(detectedTitle))
                || (!safeUrl.isEmpty() && !safeUrl.equals(detectedUrl));

        viewingVideo = isViewing;
        if (isViewing) {
            lastVideoDetectedAt = System.currentTimeMillis();
        }
        if (!safeTitle.isEmpty()) {
            detectedTitle = safeTitle;
        } else if (!isViewing) {
            detectedTitle = "";
        }
        if (!safeUrl.isEmpty()) {
            detectedUrl = safeUrl;
        } else if (!isViewing) {
            detectedUrl = "";
        }

        if (changed) {
            notifyListeners();
        }
    }

    private static void notifyListeners() {
        for (Listener listener : listeners) {
            try {
                listener.onStateChanged();
            } catch (Exception ignored) {}
        }
    }
}
