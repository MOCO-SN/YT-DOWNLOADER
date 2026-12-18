package msn.mocosn.cryo;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Foreground service that manages the draggable floating Moco YouTube Downloader button.
 * - Shows automatically when YouTube opens in the foreground.
 * - Hides automatically when YouTube exits the foreground.
 * - Supports dragging with edge snapping.
 * - Opens a mini downloader popup when tapped.
 * - Reflects optional best-effort video detection from YouTubeAccessibilityService.
 */
public class FloatingOverlayService extends Service implements FloatingAssistantState.Listener {

    public static final String ACTION_START = "msn.mocosn.cryo.ACTION_FLOATING_START";
    public static final String ACTION_STOP = "msn.mocosn.cryo.ACTION_FLOATING_STOP";

    public static final String PREFS_NAME = "moco_floating_prefs";
    public static final String KEY_FLOATING_ENABLED = "floating_enabled";
    private static final String KEY_POS_X = "floating_pos_x";
    private static final String KEY_POS_Y = "floating_pos_y";

    private static final String SERVICE_CHANNEL_ID = "moco_floating_assistant";
    private static final int SERVICE_NOTIFICATION_ID = 3001;

    private static final String DOWNLOAD_CHANNEL_ID = "yt_download_channel";
    private static final int MINI_DOWNLOAD_NOTIFICATION_ID = 2003;
    private static final int MINI_DOWNLOAD_COMPLETE_ID = 2004;

    private static final long POLL_INTERVAL_MS = 800L;

    private static final String[] VIDEO_LABELS = {"Best", "1080p", "720p", "480p", "360p"};
    private static final String[] VIDEO_VALUES = {
            "highest (Best Available)",
            "1080p (Full HD)",
            "720p (HD)",
            "480p",
            "360p"
    };

    private static final String[] AUDIO_LABELS = {"320k", "192k", "128k"};
    private static final String[] AUDIO_VALUES = {
            "320 kbps (High Quality)",
            "192 kbps (Standard)",
            "128 kbps (Medium)"
    };

    private static final Pattern YT_URL_PATTERN = Pattern.compile(
            "(https?://(?:www\\.|m\\.)?(?:youtube\\.com/(?:watch\\?[^\\s]*v=|shorts/|embed/)|youtu\\.be/)[a-zA-Z0-9_-]{11}[^\\s]*)"
    );
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile(
            "(?:v=|/|youtu\\.be/|shorts/|embed/)([0-9A-Za-z_-]{11})"
    );

    private WindowManager windowManager;
    private LayoutInflater themedInflater;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private View floatingView;
    private View floatingVideoDot;
    private WindowManager.LayoutParams floatingParams;
    private boolean floatingAttached = false;

    private View miniPopupView;
    private WindowManager.LayoutParams miniPopupParams;
    private boolean miniPopupAttached = false;

    // Mini popup views
    private TextView miniDetectionBadge;
    private LinearLayout miniDetectedBanner;
    private TextView miniDetectedText;
    private EditText miniUrlInput;
    private MaterialButton miniBtnFetch;
    private LinearLayout miniPreviewLayout;
    private ImageView miniThumbnail;
    private TextView miniVideoTitle;
    private RadioGroup miniFormatGroup;
    private LinearLayout miniQualityContainer;
    private LinearLayout miniProgressContainer;
    private TextView miniProgressText;
    private LinearProgressIndicator miniProgressBar;
    private MaterialButton miniBtnDownload;

    private boolean isAudioMode = false;
    private int selectedQualityIndex = 0;
    private String fetchedTitle = "";
    private String fetchedVideoId = "";
    private volatile boolean isMiniDownloading = false;
    private volatile int miniProgress = 0;
    private String miniDownloadTitle = "";
    private String miniDownloadFormat = "";

    private boolean monitoringActive = false;
    private boolean currentYouTubeVisible = false;
    private String lastHandledAutoUrl = "";

    private PyObject pyModule;

    public static boolean isEnabledInPrefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_FLOATING_ENABLED, false);
    }

    public static void setEnabledInPrefs(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_FLOATING_ENABLED, enabled)
                .apply();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        Context themedContext = new ContextThemeWrapper(this, R.style.Theme_MyApplication);
        themedInflater = LayoutInflater.from(themedContext);

        ensureNotificationChannels();
        FloatingAssistantState.addListener(this);
        FloatingAssistantState.setServiceRunning(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setEnabledInPrefs(this, false);
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        startForegroundCompat();
        setEnabledInPrefs(this, true);
        startMonitoring();
        evaluateVisibility();
        return START_STICKY;
    }

    private void startForegroundCompat() {
        Notification notification = buildServiceNotification("Waiting for YouTube...");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    SERVICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            );
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, notification);
        }
    }

    private Notification buildServiceNotification(String statusText) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, FloatingOverlayService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle("Moco Floating Downloader")
                .setContentText(statusText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openPending)
                .addAction(0, "Turn Off", stopPending)
                .build();
    }

    private void updateServiceNotification(String statusText) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED) {
            try {
                NotificationManagerCompat.from(this)
                        .notify(SERVICE_NOTIFICATION_ID, buildServiceNotification(statusText));
            } catch (SecurityException ignored) {}
        }
    }

    private void ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;

            NotificationChannel serviceChannel = new NotificationChannel(
                    SERVICE_CHANNEL_ID,
                    "Moco Floating Assistant",
                    NotificationManager.IMPORTANCE_LOW
            );
            serviceChannel.setDescription("Monitors when YouTube opens to show the floating Moco button");
            serviceChannel.setShowBadge(false);
            nm.createNotificationChannel(serviceChannel);

            NotificationChannel downloadChannel = new NotificationChannel(
                    DOWNLOAD_CHANNEL_ID,
                    "Download Progress",
                    NotificationManager.IMPORTANCE_LOW
            );
            downloadChannel.setDescription("Shows download progress for videos and music");
            downloadChannel.enableVibration(false);
            downloadChannel.setShowBadge(false);
            nm.createNotificationChannel(downloadChannel);
        }
    }

    private void startMonitoring() {
        if (monitoringActive) return;
        monitoringActive = true;
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.post(pollRunnable);
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!monitoringActive) return;
            evaluateVisibility();
            mainHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private void evaluateVisibility() {
        if (!AppMonitor.hasOverlayPermission(this)) {
            hideOverlays();
            return;
        }

        boolean youtubeActive;
        if (AppMonitor.hasUsageAccess(this)) {
            String fg = AppMonitor.getForegroundPackage(this);
            youtubeActive = AppMonitor.isYouTubePackage(fg);
            FloatingAssistantState.setYoutubeInForeground(youtubeActive);
        } else {
            youtubeActive = FloatingAssistantState.isAccessibilityActive()
                    && FloatingAssistantState.isYoutubeInForeground();
        }

        if (youtubeActive != currentYouTubeVisible) {
            currentYouTubeVisible = youtubeActive;
            if (youtubeActive) {
                showFloatingButton();
                updateServiceNotification("Active on YouTube • Tap Moco bubble to download");
            } else {
                hideOverlays();
                updateServiceNotification("Waiting for YouTube...");
            }
        } else if (youtubeActive) {
            updateVideoIndicator();
        }
    }

    @Override
    public void onStateChanged() {
        mainHandler.post(() -> {
            if (!monitoringActive) return;
            if (FloatingAssistantState.isAccessibilityActive()) {
                boolean yt = FloatingAssistantState.isYoutubeInForeground();
                if (yt != currentYouTubeVisible && !AppMonitor.hasUsageAccess(this)) {
                    currentYouTubeVisible = yt;
                    if (yt) {
                        showFloatingButton();
                        updateServiceNotification("Active on YouTube • Tap Moco bubble to download");
                    } else {
                        hideOverlays();
                        updateServiceNotification("Waiting for YouTube...");
                    }
                }
            }
            updateVideoIndicator();
            updateMiniPopupDetectionUi();
        });
    }

    private void showFloatingButton() {
        if (floatingAttached || !AppMonitor.hasOverlayPermission(this)) return;

        if (floatingView == null) {
            floatingView = themedInflater.inflate(R.layout.view_floating_button, null);
            floatingVideoDot = floatingView.findViewById(R.id.floatingVideoDot);
            setupFloatingTouch(floatingView);
        }

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int bubblePx = dpToPx(64);
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        int savedX = prefs.getInt(KEY_POS_X, dm.widthPixels - bubblePx);
        int savedY = prefs.getInt(KEY_POS_Y, dm.heightPixels / 3);

        floatingParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        floatingParams.gravity = Gravity.TOP | Gravity.START;
        floatingParams.x = clamp(savedX, 0, Math.max(0, dm.widthPixels - bubblePx));
        floatingParams.y = clamp(savedY, dpToPx(24), Math.max(dpToPx(24), dm.heightPixels - bubblePx - dpToPx(48)));

        try {
            windowManager.addView(floatingView, floatingParams);
            floatingAttached = true;
            floatingView.setScaleX(0.6f);
            floatingView.setScaleY(0.6f);
            floatingView.setAlpha(0f);
            floatingView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(200)
                    .start();
            updateVideoIndicator();
        } catch (Exception ignored) {}
    }

    private void hideFloatingButton() {
        if (floatingAttached && floatingView != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Exception ignored) {}
            floatingAttached = false;
        }
    }

    private void hideOverlays() {
        closeMiniDownloaderPopup();
        hideFloatingButton();
    }

    private void updateVideoIndicator() {
        if (floatingVideoDot != null) {
            floatingVideoDot.setVisibility(
                    FloatingAssistantState.isViewingVideo() ? View.VISIBLE : View.GONE
            );
        }
    }

    private void setupFloatingTouch(View view) {
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        view.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;
            private boolean isDragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (!floatingAttached || floatingParams == null) return false;
                DisplayMetrics dm = getResources().getDisplayMetrics();
                int width = v.getWidth() > 0 ? v.getWidth() : dpToPx(64);
                int height = v.getHeight() > 0 ? v.getHeight() : dpToPx(64);

                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = floatingParams.x;
                        initialY = floatingParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        isDragging = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (!isDragging && Math.hypot(dx, dy) > touchSlop) {
                            isDragging = true;
                        }
                        if (isDragging) {
                            floatingParams.x = clamp((int) (initialX + dx), 0, Math.max(0, dm.widthPixels - width));
                            floatingParams.y = clamp(
                                    (int) (initialY + dy),
                                    dpToPx(24),
                                    Math.max(dpToPx(24), dm.heightPixels - height - dpToPx(48))
                            );
                            try {
                                windowManager.updateViewLayout(v, floatingParams);
                            } catch (Exception ignored) {}
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                        if (!isDragging) {
                            openMiniDownloaderPopup();
                        } else {
                            snapToEdge(v, width, dm.widthPixels);
                        }
                        return true;

                    default:
                        return false;
                }
            }
        });
    }

    private void snapToEdge(View view, int viewWidth, int screenWidth) {
        if (!floatingAttached || floatingParams == null) return;
        int startX = floatingParams.x;
        int targetX = (startX + viewWidth / 2 < screenWidth / 2)
                ? 0
                : Math.max(0, screenWidth - viewWidth);

        ValueAnimator animator = ValueAnimator.ofInt(startX, targetX);
        animator.setDuration(180);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(anim -> {
            if (!floatingAttached || floatingParams == null) return;
            floatingParams.x = (int) anim.getAnimatedValue();
            try {
                windowManager.updateViewLayout(view, floatingParams);
            } catch (Exception ignored) {}
        });
        animator.start();

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putInt(KEY_POS_X, targetX)
                .putInt(KEY_POS_Y, floatingParams.y)
                .apply();
    }

    private void openMiniDownloaderPopup() {
        if (miniPopupAttached || !AppMonitor.hasOverlayPermission(this)) return;

        if (miniPopupView == null) {
            miniPopupView = themedInflater.inflate(R.layout.view_mini_downloader, null);
            bindMiniPopupViews(miniPopupView);
        }

        miniPopupParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        miniPopupParams.gravity = Gravity.CENTER;
        miniPopupParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

        try {
            windowManager.addView(miniPopupView, miniPopupParams);
            miniPopupAttached = true;
            hideFloatingButton();
            syncMiniPopupStateOnOpen();
        } catch (Exception ignored) {}
    }

    private void closeMiniDownloaderPopup() {
        if (miniPopupAttached && miniPopupView != null) {
            try {
                windowManager.removeView(miniPopupView);
            } catch (Exception ignored) {}
            miniPopupAttached = false;
        }
        if (currentYouTubeVisible && monitoringActive) {
            showFloatingButton();
        }
    }

    private void bindMiniPopupViews(View root) {
        View backdrop = root.findViewById(R.id.miniBackdrop);
        View card = root.findViewById(R.id.miniPopupCard);
        ImageButton btnClose = root.findViewById(R.id.miniBtnClose);
        TextView btnOpenApp = root.findViewById(R.id.miniBtnOpenApp);
        ImageButton btnPaste = root.findViewById(R.id.miniBtnPaste);

        miniDetectionBadge = root.findViewById(R.id.miniDetectionBadge);
        miniDetectedBanner = root.findViewById(R.id.miniDetectedBanner);
        miniDetectedText = root.findViewById(R.id.miniDetectedText);
        miniUrlInput = root.findViewById(R.id.miniUrlInput);
        miniBtnFetch = root.findViewById(R.id.miniBtnFetch);
        miniPreviewLayout = root.findViewById(R.id.miniPreviewLayout);
        miniThumbnail = root.findViewById(R.id.miniThumbnail);
        miniVideoTitle = root.findViewById(R.id.miniVideoTitle);
        miniFormatGroup = root.findViewById(R.id.miniFormatGroup);
        miniQualityContainer = root.findViewById(R.id.miniQualityContainer);
        miniProgressContainer = root.findViewById(R.id.miniProgressContainer);
        miniProgressText = root.findViewById(R.id.miniProgressText);
        miniProgressBar = root.findViewById(R.id.miniProgressBar);
        miniBtnDownload = root.findViewById(R.id.miniBtnDownload);

        backdrop.setOnClickListener(v -> closeMiniDownloaderPopup());
        card.setOnClickListener(v -> {
            // Consume clicks inside the popup card so they don't dismiss the backdrop
        });
        btnClose.setOnClickListener(v -> closeMiniDownloaderPopup());

        backdrop.setFocusableInTouchMode(true);
        backdrop.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                closeMiniDownloaderPopup();
                return true;
            }
            return false;
        });

        btnOpenApp.setOnClickListener(v -> {
            String url = miniUrlInput.getText() != null ? miniUrlInput.getText().toString().trim() : "";
            Intent launch = new Intent(this, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (!url.isEmpty()) {
                launch.setAction(Intent.ACTION_SEND);
                launch.setType("text/plain");
                launch.putExtra(Intent.EXTRA_TEXT, url);
            }
            closeMiniDownloaderPopup();
            startActivity(launch);
        });

        btnPaste.setOnClickListener(v -> {
            String clipUrl = readYouTubeUrlFromClipboard(true);
            if (!clipUrl.isEmpty()) {
                miniUrlInput.setText(clipUrl);
                miniUrlInput.setSelection(clipUrl.length());
                fetchMiniVideoInfo(clipUrl);
            } else {
                Toast.makeText(this, "Clipboard does not contain a link", Toast.LENGTH_SHORT).show();
            }
        });

        miniBtnFetch.setOnClickListener(v -> {
            String raw = miniUrlInput.getText() != null ? miniUrlInput.getText().toString().trim() : "";
            if (raw.isEmpty()) {
                Toast.makeText(this, "Paste or enter a YouTube link first", Toast.LENGTH_SHORT).show();
                return;
            }
            String clean = extractYouTubeUrl(raw);
            miniUrlInput.setText(clean);
            fetchMiniVideoInfo(clean);
        });

        miniFormatGroup.setOnCheckedChangeListener((group, checkedId) -> {
            isAudioMode = (checkedId == R.id.miniRadioMp3);
            selectedQualityIndex = isAudioMode ? 1 : 0; // default 192k for MP3, Best for MP4
            renderQualityChips();
        });

        miniBtnDownload.setOnClickListener(v -> startMiniDownload());

        renderQualityChips();
    }

    private void syncMiniPopupStateOnOpen() {
        updateMiniPopupDetectionUi();

        // Sync download state if a mini download is currently active
        if (isMiniDownloading) {
            miniProgressContainer.setVisibility(View.VISIBLE);
            miniProgressBar.setProgressCompat(miniProgress, false);
            miniProgressText.setText("Downloading (" + miniProgress + "%) • " + miniDownloadTitle);
            miniBtnDownload.setEnabled(false);
            miniBtnDownload.setText("Downloading...");
        } else {
            miniProgressContainer.setVisibility(View.GONE);
            miniBtnDownload.setEnabled(true);
            miniBtnDownload.setText("Download");
        }

        // Best-effort auto-fill: detected URL from screen first, otherwise YouTube URL on clipboard
        String detectedUrl = FloatingAssistantState.getDetectedUrl();
        String existingText = miniUrlInput.getText() != null ? miniUrlInput.getText().toString().trim() : "";

        if (!detectedUrl.isEmpty() && !detectedUrl.equals(lastHandledAutoUrl)) {
            lastHandledAutoUrl = detectedUrl;
            miniUrlInput.setText(detectedUrl);
            miniUrlInput.setSelection(detectedUrl.length());
            fetchMiniVideoInfo(detectedUrl);
        } else if (existingText.isEmpty()) {
            // Focusable window can read clipboard on Android 10+
            mainHandler.postDelayed(() -> {
                if (!miniPopupAttached || miniUrlInput == null) return;
                String current = miniUrlInput.getText() != null ? miniUrlInput.getText().toString().trim() : "";
                if (!current.isEmpty()) return;
                String clipYt = readYouTubeUrlFromClipboard(false);
                if (!clipYt.isEmpty()) {
                    miniUrlInput.setText(clipYt);
                    miniUrlInput.setSelection(clipYt.length());
                    fetchMiniVideoInfo(clipYt);
                }
            }, 120L);
        }
    }

    private void updateMiniPopupDetectionUi() {
        if (!miniPopupAttached || miniDetectionBadge == null) return;

        boolean viewingVideo = FloatingAssistantState.isViewingVideo();
        String title = FloatingAssistantState.getDetectedTitle();

        if (viewingVideo) {
            miniDetectionBadge.setText("Video detected (best-effort)");
            miniDetectionBadge.setBackgroundColor(Color.parseColor("#D2E5CE"));
            miniDetectionBadge.setTextColor(Color.parseColor("#0F2B48"));

            miniDetectedBanner.setVisibility(View.VISIBLE);
            if (!title.isEmpty()) {
                miniDetectedText.setText("Watching: " + title);
            } else {
                miniDetectedText.setText("Video player active in YouTube");
            }
        } else if (FloatingAssistantState.isAccessibilityActive()) {
            miniDetectionBadge.setText("YouTube active • No video player detected");
            miniDetectionBadge.setBackgroundColor(Color.parseColor("#EAEFE6"));
            miniDetectionBadge.setTextColor(Color.parseColor("#5E6C62"));
            miniDetectedBanner.setVisibility(View.GONE);
        } else {
            miniDetectionBadge.setText("YouTube active");
            miniDetectionBadge.setBackgroundColor(Color.parseColor("#EAEFE6"));
            miniDetectionBadge.setTextColor(Color.parseColor("#5E6C62"));
            miniDetectedBanner.setVisibility(View.GONE);
        }
    }

    private void renderQualityChips() {
        if (miniQualityContainer == null) return;
        miniQualityContainer.removeAllViews();

        String[] labels = isAudioMode ? AUDIO_LABELS : VIDEO_LABELS;
        if (selectedQualityIndex < 0 || selectedQualityIndex >= labels.length) {
            selectedQualityIndex = 0;
        }

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = new TextView(miniQualityContainer.getContext());
            chip.setText(labels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setPadding(dpToPx(12), dpToPx(7), dpToPx(12), dpToPx(7));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            if (i > 0) {
                lp.setMarginStart(dpToPx(6));
            }
            chip.setLayoutParams(lp);

            boolean selected = (i == selectedQualityIndex);
            if (selected) {
                chip.setBackgroundResource(R.drawable.bg_chip_selected);
                chip.setTextColor(Color.WHITE);
            } else {
                chip.setBackgroundResource(R.drawable.bg_resolution_chip);
                chip.setTextColor(Color.parseColor("#0F2B48"));
            }

            chip.setOnClickListener(v -> {
                selectedQualityIndex = index;
                renderQualityChips();
            });

            miniQualityContainer.addView(chip);
        }
    }

    private PyObject ensurePythonModule() {
        if (pyModule != null) return pyModule;
        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(getApplicationContext()));
        }
        pyModule = Python.getInstance().getModule("app");
        return pyModule;
    }

    private void fetchMiniVideoInfo(String url) {
        if (TextUtils.isEmpty(url)) return;
        final String cleanUrl = extractYouTubeUrl(url);
        final String fastId = extractVideoId(cleanUrl);

        if (!fastId.isEmpty() && miniPreviewLayout != null) {
            String fastThumb = "https://i.ytimg.com/vi/" + fastId + "/hqdefault.jpg";
            miniPreviewLayout.setVisibility(View.VISIBLE);
            miniVideoTitle.setText("Fetching video info...");
            Glide.with(getApplicationContext())
                    .load(fastThumb)
                    .centerCrop()
                    .placeholder(R.drawable.ic_thumbnail_placeholder)
                    .error(R.drawable.ic_thumbnail_placeholder)
                    .into(miniThumbnail);
        }

        if (miniBtnFetch != null) {
            miniBtnFetch.setEnabled(false);
            miniBtnFetch.setText("...");
        }

        new Thread(() -> {
            try {
                PyObject mod = ensurePythonModule();
                Python py = Python.getInstance();
                PyObject infoObj = mod.callAttr("get_video_info", cleanUrl);
                Map<PyObject, PyObject> info = infoObj.asMap();

                PyObject errKey = py.getBuiltins().get("str").call("error");
                if (info.containsKey(errKey) && info.get(errKey) != null) {
                    String err = info.get(errKey).toString();
                    mainHandler.post(() -> {
                        if (miniBtnFetch != null) {
                            miniBtnFetch.setEnabled(true);
                            miniBtnFetch.setText("Fetch");
                        }
                        Toast.makeText(this, "Error: " + err, Toast.LENGTH_SHORT).show();
                    });
                    return;
                }

                PyObject titleKey = py.getBuiltins().get("str").call("title");
                PyObject thumbKey = py.getBuiltins().get("str").call("thumbnail");
                String title = (info.containsKey(titleKey) && info.get(titleKey) != null)
                        ? info.get(titleKey).toString()
                        : "YouTube Video";
                String thumb = (info.containsKey(thumbKey) && info.get(thumbKey) != null)
                        ? info.get(thumbKey).toString()
                        : ("https://i.ytimg.com/vi/" + fastId + "/hqdefault.jpg");

                fetchedTitle = title;
                fetchedVideoId = fastId;

                mainHandler.post(() -> {
                    if (miniBtnFetch != null) {
                        miniBtnFetch.setEnabled(true);
                        miniBtnFetch.setText("Fetch");
                    }
                    if (miniPreviewLayout != null) {
                        miniPreviewLayout.setVisibility(View.VISIBLE);
                        miniVideoTitle.setText(title);
                        Glide.with(getApplicationContext())
                                .load(thumb)
                                .centerCrop()
                                .placeholder(R.drawable.ic_thumbnail_placeholder)
                                .error(R.drawable.ic_thumbnail_placeholder)
                                .into(miniThumbnail);
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (miniBtnFetch != null) {
                        miniBtnFetch.setEnabled(true);
                        miniBtnFetch.setText("Fetch");
                    }
                    Toast.makeText(this, "Fetch error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    private void startMiniDownload() {
        if (isMiniDownloading) return;

        String rawUrl = miniUrlInput.getText() != null ? miniUrlInput.getText().toString().trim() : "";
        if (rawUrl.isEmpty()) {
            Toast.makeText(this, "Paste a YouTube link first", Toast.LENGTH_SHORT).show();
            return;
        }
        String url = extractYouTubeUrl(rawUrl);

        if (!hasStoragePermission()) {
            Toast.makeText(this, "Grant storage permission in the app first", Toast.LENGTH_LONG).show();
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            closeMiniDownloaderPopup();
            startActivity(i);
            return;
        }

        final String fileType = isAudioMode ? "mp3" : "mp4";
        final String[] values = isAudioMode ? AUDIO_VALUES : VIDEO_VALUES;
        final String qualityChoice = values[clamp(selectedQualityIndex, 0, values.length - 1)];

        String currentVideoId = extractVideoId(url);
        boolean matchesFetched = !fetchedTitle.isEmpty()
                && !currentVideoId.isEmpty()
                && currentVideoId.equals(fetchedVideoId);
        String detectedUrlId = extractVideoId(FloatingAssistantState.getDetectedUrl());
        boolean matchesDetected = !FloatingAssistantState.getDetectedTitle().isEmpty()
                && !currentVideoId.isEmpty()
                && currentVideoId.equals(detectedUrlId);

        String chosenTitle = matchesFetched
                ? fetchedTitle
                : (matchesDetected ? FloatingAssistantState.getDetectedTitle() : "");
        if (chosenTitle.isEmpty()) {
            chosenTitle = "YouTube Media (" + (isAudioMode ? "Audio" : "Video") + ")";
        }

        miniDownloadTitle = chosenTitle;
        miniDownloadFormat = (isAudioMode ? "Audio (MP3)" : "Video (MP4)") + " • " + qualityChoice;
        miniProgress = 0;
        isMiniDownloading = true;

        saveDownloadMetadata(miniDownloadTitle, fileType, qualityChoice);

        if (miniProgressContainer != null) {
            miniProgressContainer.setVisibility(View.VISIBLE);
            miniProgressBar.setProgressCompat(0, false);
            miniProgressText.setText("Starting download...");
        }
        if (miniBtnDownload != null) {
            miniBtnDownload.setEnabled(false);
            miniBtnDownload.setText("Downloading...");
        }

        showMiniDownloadNotification(0);

        final String titleArg = chosenTitle;
        new Thread(() -> {
            try {
                PyObject mod = ensurePythonModule();
                mod.callAttr("init_storage");

                MainActivity.DownloadCallback callback = progress -> mainHandler.post(() -> {
                    miniProgress = progress;
                    if (miniPopupAttached && miniProgressBar != null && miniProgressText != null) {
                        miniProgressBar.setProgressCompat(progress, true);
                        miniProgressText.setText(progress < 100
                                ? "Downloading... " + progress + "%"
                                : "Finalizing media...");
                    }
                    showMiniDownloadNotification(progress);
                });

                PyObject result = mod.callAttr(
                        "download_video",
                        url,
                        fileType,
                        qualityChoice,
                        callback,
                        titleArg
                );
                String message = result != null ? result.toString() : "Download complete";
                boolean success = !message.startsWith("Error:");

                mainHandler.post(() -> {
                    isMiniDownloading = false;
                    NotificationManagerCompat.from(this).cancel(MINI_DOWNLOAD_NOTIFICATION_ID);
                    showMiniCompleteNotification(success, message);

                    if (miniPopupAttached && miniProgressContainer != null && miniBtnDownload != null) {
                        miniProgressContainer.setVisibility(View.GONE);
                        miniBtnDownload.setEnabled(true);
                        miniBtnDownload.setText("Download");
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    isMiniDownloading = false;
                    NotificationManagerCompat.from(this).cancel(MINI_DOWNLOAD_NOTIFICATION_ID);
                    showMiniCompleteNotification(false, "Error: " + e.getMessage());

                    if (miniPopupAttached && miniProgressContainer != null && miniBtnDownload != null) {
                        miniProgressContainer.setVisibility(View.GONE);
                        miniBtnDownload.setEnabled(true);
                        miniBtnDownload.setText("Download");
                    }
                    Toast.makeText(this, "Download Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void showMiniDownloadNotification(int progress) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                10,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, DOWNLOAD_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle(miniDownloadTitle)
                .setContentText(progress + "% • " + miniDownloadFormat)
                .setProgress(100, progress, progress <= 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent);

        try {
            NotificationManagerCompat.from(this).notify(MINI_DOWNLOAD_NOTIFICATION_ID, builder.build());
        } catch (SecurityException ignored) {}
    }

    private void showMiniCompleteNotification(boolean success, String message) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                11,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, DOWNLOAD_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_download)
                .setContentTitle(success ? "Download Complete" : "Download Failed")
                .setContentText(success ? miniDownloadTitle : message)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setOngoing(false)
                .setContentIntent(pendingIntent);

        try {
            NotificationManagerCompat.from(this).notify(MINI_DOWNLOAD_COMPLETE_ID, builder.build());
        } catch (SecurityException ignored) {}
    }

    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO)
                    == PackageManager.PERMISSION_GRANTED
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void saveDownloadMetadata(String title, String fileType, String quality) {
        if (title == null || title.isEmpty() || quality == null) return;
        try {
            SharedPreferences prefs = getSharedPreferences("download_history_meta", MODE_PRIVATE);
            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(title, quality);
            editor.putString(title + "." + fileType, quality);
            String safe = title.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            editor.putString(safe, quality);
            editor.putString(safe + "." + fileType, quality);
            String safeNoUnderscore = title.replaceAll("[\\\\/:*?\"<>|]", "").trim();
            editor.putString(safeNoUnderscore, quality);
            editor.putString(safeNoUnderscore + "." + fileType, quality);
            editor.apply();
        } catch (Exception ignored) {}
    }

    private String readYouTubeUrlFromClipboard(boolean allowAnyUrl) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(this);
            if (TextUtils.isEmpty(text)) return "";
            String raw = text.toString().trim();
            Matcher yt = YT_URL_PATTERN.matcher(raw);
            if (yt.find()) {
                return yt.group(1);
            }
            if (allowAnyUrl) {
                return raw;
            }
        } catch (Exception ignored) {}
        return "";
    }

    private String extractYouTubeUrl(String text) {
        if (text == null) return "";
        Matcher yt = YT_URL_PATTERN.matcher(text);
        if (yt.find()) {
            return yt.group(1);
        }
        return text.trim();
    }

    private String extractVideoId(String url) {
        if (url == null) return "";
        Matcher m = VIDEO_ID_PATTERN.matcher(url);
        return m.find() ? m.group(1) : "";
    }

    private int dpToPx(int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                dp,
                getResources().getDisplayMetrics()
        ));
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void stopSelfCleanly() {
        monitoringActive = false;
        mainHandler.removeCallbacksAndMessages(null);
        hideOverlays();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        monitoringActive = false;
        mainHandler.removeCallbacksAndMessages(null);
        FloatingAssistantState.removeListener(this);
        FloatingAssistantState.setServiceRunning(false);
        hideOverlays();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
