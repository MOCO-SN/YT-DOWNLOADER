package msn.mocosn.cryo;

import android.accessibilityservice.AccessibilityService;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Optional best-effort AccessibilityService that:
 * 1) Detects YouTube foreground transitions without waiting for polling.
 * 2) Best-effort detects whether a video player / Shorts player is open and extracts
 *    visible video title or YouTube URL if present in the UI tree.
 *
 * Window content is ONLY inspected when the active event comes from a YouTube package.
 */
public class YouTubeAccessibilityService extends AccessibilityService {

    private static final int MAX_DEPTH = 16;
    private static final int MAX_NODES = 220;

    private static final Set<String> PLAYER_VIEW_ID_HINTS = new HashSet<>(Arrays.asList(
            "player_view",
            "watch_player",
            "watch_while_time_bar_view",
            "time_bar_current_time",
            "time_bar_duration",
            "player_control_play_pause_replay_button",
            "fullscreen_button",
            "reel_watch_player",
            "shorts_player_view",
            "reel_player_page_container",
            "player_fragment_container"
    ));

    private static final Set<String> TITLE_VIEW_ID_HINTS = new HashSet<>(Arrays.asList(
            "video_title",
            "watch_metadata_title",
            "reel_main_title",
            "shorts_video_title",
            "title"
    ));

    private static final Pattern YT_URL_PATTERN = Pattern.compile(
            "(https?://(?:www\\.|m\\.)?(?:youtube\\.com/(?:watch\\?[^\\s]*v=|shorts/|embed/)|youtu\\.be/)[a-zA-Z0-9_-]{11}[^\\s]*)"
    );

    private long lastInspectMs = 0L;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        FloatingAssistantState.setAccessibilityActive(true);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();

        // Ignore transient system UI / keyboard overlays so the button doesn't flicker
        if ("com.android.systemui".equals(pkg)
                || "android".equals(pkg)
                || pkg.contains("inputmethod")
                || pkg.contains("keyboard")
                || pkg.equals(getPackageName())) {
            return;
        }

        if (!AppMonitor.isYouTubePackage(pkg)) {
            if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                FloatingAssistantState.setYoutubeInForeground(false);
            }
            return;
        }

        FloatingAssistantState.setYoutubeInForeground(true);

        long now = System.currentTimeMillis();
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && now - lastInspectMs < 450L) {
            return;
        }
        lastInspectMs = now;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        try {
            InspectionResult result = new InspectionResult();
            traverse(root, 0, result);
            FloatingAssistantState.updateVideoDetection(
                    result.hasPlayer,
                    result.title,
                    result.url
            );
        } catch (Exception ignored) {
        } finally {
            try {
                root.recycle();
            } catch (Exception ignored) {}
        }
    }

    private void traverse(AccessibilityNodeInfo node, int depth, InspectionResult result) {
        if (node == null || depth > MAX_DEPTH || result.visitedCount >= MAX_NODES) {
            return;
        }
        result.visitedCount++;

        if (node.isVisibleToUser()) {
            String viewId = node.getViewIdResourceName();
            if (!TextUtils.isEmpty(viewId)) {
                String shortId = extractShortId(viewId);
                if (PLAYER_VIEW_ID_HINTS.contains(shortId)) {
                    result.hasPlayer = true;
                }
                if (TextUtils.isEmpty(result.title) && TITLE_VIEW_ID_HINTS.contains(shortId)) {
                    CharSequence text = node.getText();
                    if (!TextUtils.isEmpty(text)) {
                        String candidate = text.toString().trim();
                        if (isPlausibleVideoTitle(candidate)) {
                            result.title = candidate;
                        }
                    }
                }
            }

            if (TextUtils.isEmpty(result.url)) {
                CharSequence text = node.getText();
                if (!TextUtils.isEmpty(text)) {
                    Matcher m = YT_URL_PATTERN.matcher(text.toString());
                    if (m.find()) {
                        result.url = m.group(1);
                    }
                }
            }
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount && result.visitedCount < MAX_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                traverse(child, depth + 1, result);
                try {
                    child.recycle();
                } catch (Exception ignored) {}
            }
        }
    }

    private String extractShortId(String fullId) {
        int slash = fullId.lastIndexOf('/');
        return (slash >= 0 && slash + 1 < fullId.length()) ? fullId.substring(slash + 1) : fullId;
    }

    private boolean isPlausibleVideoTitle(String candidate) {
        if (candidate.length() < 3 || candidate.length() > 200) return false;
        String lower = candidate.toLowerCase();
        return !lower.equals("home")
                && !lower.equals("shorts")
                && !lower.equals("subscriptions")
                && !lower.equals("you")
                && !lower.equals("youtube")
                && !lower.equals("share");
    }

    @Override
    public void onInterrupt() {
        FloatingAssistantState.setAccessibilityActive(false);
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        FloatingAssistantState.setAccessibilityActive(false);
        return super.onUnbind(intent);
    }

    private static final class InspectionResult {
        int visitedCount = 0;
        boolean hasPlayer = false;
        String title = "";
        String url = "";
    }
}
