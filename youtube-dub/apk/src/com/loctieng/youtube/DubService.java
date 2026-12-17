package com.loctieng.youtube;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dịch vụ nền của bong bóng lồng tiếng:
 *  - Theo dõi MediaSession của YouTube để biết video đang phát, thời lượng, vị trí và trạng thái play/pause.
 *  - Tự nhận diện video trên máy chủ, tạo job dịch + đọc giọng AI, tải audio từng đoạn.
 *  - Giao cho DubAudioEngine phát audio tiếng Việt khớp timeline, xin audio focus để duck tiếng gốc khi đang đọc.
 *  - Cập nhật bong bóng nổi và bảng điều khiển (đổi giọng, thử lại, dừng).
 */
public class DubService extends Service implements OverlayBubble.Listener {
    public static final String ACTION_START = "com.loctieng.youtube.action.START";
    public static final String ACTION_STOP = "com.loctieng.youtube.action.STOP";
    public static final String ACTION_VOICE = "com.loctieng.youtube.action.VOICE";
    public static final String ACTION_SERVER_CHANGED = "com.loctieng.youtube.action.SERVER_CHANGED";
    public static final String DEFAULT_SERVER_URL = "http://127.0.0.1:3000";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_VOICE = "voice";
    public static final String EXTRA_RATE = "rate";

    public static final String PREFS = "dub_app";
    public static final String KEY_SERVER = "server_url";
    public static final String KEY_VOICE = "voice";
    public static final String KEY_RATE = "rate";
    public static final String KEY_BUBBLE_ENABLED = "bubble_enabled";
    public static final String KEY_SERVICE_RUNNING = "service_running";
    public static final String KEY_SERVICE_STATUS = "service_status";
    public static final String KEY_SERVICE_TITLE = "service_title";

    // Các app video có MediaSession mà bong bóng theo dõi được: YouTube và TikTok (cùng biến thể).
    private static final Set<String> SUPPORTED_PACKAGES = new HashSet<>(java.util.Arrays.asList(
            "com.google.android.youtube",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.facebook.katana"));
    private static final String CHANNEL_ID = "dub_bubble_channel";
    private static final int NOTIF_ID = 4211;

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    public static boolean hasNotificationAccess(Context context) {
        try {
            String enabled = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
            if (enabled == null || enabled.isEmpty()) return false;
            ComponentName target = new ComponentName(context, DubNotificationListener.class);
            for (String token : enabled.split(":")) {
                ComponentName cn = ComponentName.unflattenFromString(token);
                if (cn != null && cn.equals(target)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static boolean hasOverlayAccess(Context context) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context);
    }

    public static String normalizeServerUrl(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.isEmpty()) return null;
        if (!value.matches("(?i)^https?://.*")) value = "http://" + value;
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        try {
            Uri uri = Uri.parse(value);
            String scheme = uri.getScheme();
            if (scheme == null) return null;
            scheme = scheme.toLowerCase();
            if (!scheme.equals("http") && !scheme.equals("https")) return null;
            if (uri.getHost() == null || uri.getHost().isEmpty()) return null;
            return scheme + "://" + value.substring(uri.getScheme().length() + 3);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isEphemeralTunnel(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(java.util.Locale.US);
        return u.contains(".lhr.life")
                || u.contains("localhost.run")
                || u.contains(".trycloudflare.com")
                || u.contains(".ngrok-free.app")
                || u.contains(".ngrok.io")
                || u.contains(".loca.lt")
                || u.contains(".serveo.net")
                || u.contains(".tunnel.pyjam.as");
    }

    public static final String[] VOICE_IDS = {
            "female", "male", "female-google", "female-high", "female-low", "male-high", "male-low"
    };
    public static final String[] VOICE_LABELS = {
            "Nữ — HoaiMy", "Nam — NamMinh", "Nữ — Google",
            "Nữ cao — HoaiMy", "Nữ trầm — HoaiMy", "Nam trẻ — NamMinh", "Nam trầm — NamMinh"
    };

    public static String normalizeVoice(String value) {
        if (value != null) {
            for (String id : VOICE_IDS) {
                if (id.equals(value)) return id;
            }
        }
        return "female";
    }

    public static String voiceLabelFor(String voiceId) {
        String id = normalizeVoice(voiceId);
        for (int i = 0; i < VOICE_IDS.length; i++) {
            if (VOICE_IDS[i].equals(id)) return VOICE_LABELS[i];
        }
        return VOICE_LABELS[0];
    }

    public static String nextVoice(String voiceId) {
        String id = normalizeVoice(voiceId);
        for (int i = 0; i < VOICE_IDS.length; i++) {
            if (VOICE_IDS[i].equals(id)) return VOICE_IDS[(i + 1) % VOICE_IDS.length];
        }
        return VOICE_IDS[0];
    }

    private static String resolveSourceForPackage(String pkg) {
        if (pkg != null && (pkg.contains("musically") || pkg.contains("trill"))) return "tiktok";
        if (pkg != null && pkg.contains("facebook")) return "facebook";
        return "youtube";
    }

    private static boolean isDigits(String value) {
        if (value == null || value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    public static double normalizeRate(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return 1.0;
        double clamped = Math.max(0.7, Math.min(1.5, value));
        return Math.round(clamped * 100.0) / 100.0;
    }

    private SharedPreferences prefs;
    private Handler mainHandler;
    private ExecutorService io;
    private ExecutorService downloads;
    private OverlayBubble bubble;
    private DubAudioEngine engine;
    private NotificationManager notificationManager;
    private MediaSessionManager mediaSessionManager;
    private ComponentName listenerComponent;

    private volatile boolean destroyed = false;

    // Cấu hình (chỉ đọc/ghi trên main thread)
    private String serverUrl = "";
    private String voice = "female";
    private double rate = 1.0;
    private DubApi api;

    // Phiên YouTube
    private MediaController ytController;
    private String activePackage = "";
    private MediaController.Callback ytCallback;
    private boolean controllerDead = false;
    private boolean permissionLost = false;
    private long sessionMissingSince = 0;
    private boolean hadActiveBubble = false;
    private volatile DubAudioEngine.Playback playback;
    // Mẫu vị trí thô của YouTube: mốc thời gian ta tự ghi nhận lần đầu thấy mỗi vị trí,
    // dùng làm gốc ngoại suy thay vì tin tuyệt đối getLastPositionUpdateTime().
    private long samplePosMs = -1;
    private long sampleFirstSeenMono = 0;
    private int sampleState = -1;
    private float sampleSpeed = -1f;
    private long sampleUpdateTime = 0;

    // Metadata hiện tại / video đang hoạt động
    private String metaTitle = "";
    private String metaArtist = "";
    private String metaMediaId = "";
    private String metaMediaUri = "";
    private double metaDurationSec = 0;
    private String metaSignature = "";

    private String activeTitle = "";
    private String activeArtist = "";
    private String activeMediaId = "";
    private String activeMediaUri = "";
    private String activeBase = "";
    private String activeSignature = "";
    private double activeDurationSec = 0;

    private String candidateTitle = "";
    private String candidateArtist = "";
    private String candidateMediaId = "";
    private String candidateMediaUri = "";
    private String candidateBase = "";
    private String candidateSignature = "";
    private double candidateDurationSec = 0;
    private long candidateAt = 0;

    // Tác vụ hiện tại
    private volatile DubApi.Job currentJob;
    private int epoch = 0;
    private String stage = ""; // "", "resolving", "creating", "voice"
    private String resolvingTitle = "";
    private String resolveNote = "";
    private int resolveRetryCount = 0;
    private String resolveRetrySig = "";
    private String errorMessage = "";
    private boolean jobPollingActive = false;
    private boolean pollInFlight = false;
    private int pollFailCount = 0;
    private String pendingVoiceJobId = "";

    // Chế độ video do người dùng chủ động chọn (chia sẻ / dán link)
    private boolean forcedFlow = false;
    private String forcedUrl = "";
    private String forcedTitle = "";

    private final Map<String, String> signatureToUrl = new HashMap<>();
    private final Set<String> downloading = new HashSet<>();
    private long lastPriorityAt = 0;
    private String lastPriorityKey = "";
    private long lastRetryAt = 0;
    private String lastRetryKey = "";
    private int voiceChangeSequence = 0;
    private boolean localFallbackInFlight = false;
    private long lastLocalProbeAt = 0;

    // UI
    private String lastUiKey = "";
    private String lastNotifText = "";
    private String lastExpandedErrorKey = "";
    private String savedStatus = "";
    private String savedTitle = "";
    private long lastHousekeepingAt = 0;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        mainHandler = new Handler(Looper.getMainLooper());
        prefs.edit().putBoolean(KEY_SERVICE_RUNNING, true).apply();

        serverUrl = normalizeServerUrl(prefs.getString(KEY_SERVER, ""));
        if (serverUrl == null || serverUrl.isEmpty()) {
            serverUrl = DEFAULT_SERVER_URL;
            prefs.edit().putString(KEY_SERVER, serverUrl).apply();
        }
        voice = normalizeVoice(prefs.getString(KEY_VOICE, "female"));
        rate = normalizeRate(prefs.getFloat(KEY_RATE, 1.0f));
        api = serverUrl.isEmpty() ? null : new DubApi(serverUrl);

        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        mediaSessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        listenerComponent = new ComponentName(this, DubNotificationListener.class);

        io = Executors.newFixedThreadPool(2);
        downloads = Executors.newSingleThreadExecutor();
        engine = new DubAudioEngine(this);
        engine.start();
        bubble = new OverlayBubble(this, this);

        createNotificationChannel();
        startForegroundCompat();
        mainHandler.post(monitorRunnable);
        mainHandler.post(housekeepingRunnable);
        if (isEphemeralTunnel(serverUrl)) {
            maybeFallbackToLocal();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            prefs.edit().putBoolean(KEY_BUBBLE_ENABLED, false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs.edit().putBoolean(KEY_BUBBLE_ENABLED, true).apply();

        if (intent != null && ACTION_VOICE.equals(action)) {
            final String v = intent.getStringExtra(EXTRA_VOICE);
            final float r = intent.getFloatExtra(EXTRA_RATE, (float) rate);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (v != null) changeVoice(v, r);
                }
            });
            return START_STICKY;
        }

        if (intent != null && ACTION_SERVER_CHANGED.equals(action)) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (!destroyed) applyServerConfigFromPrefs();
                }
            });
            return START_STICKY;
        }

        if (intent == null && !prefs.getBoolean(KEY_BUBBLE_ENABLED, true)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        final String forced = intent != null && intent.hasExtra(EXTRA_URL) ? intent.getStringExtra(EXTRA_URL) : null;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed) return;
                if (forced != null && !forced.trim().isEmpty()) {
                    setForcedUrl(forced.trim());
                } else {
                    refreshUi();
                }
            }
        });
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        running = false;
        prefs.edit().putBoolean(KEY_SERVICE_RUNNING, false).apply();
        mainHandler.removeCallbacksAndMessages(null);
        releaseController();
        if (bubble != null) bubble.hide();
        if (engine != null) engine.shutdown();
        if (io != null) io.shutdownNow();
        if (downloads != null) downloads.shutdownNow();
        stopForeground(true);
        super.onDestroy();
    }

    // ------------------------- Thông báo nền -------------------------

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Bong bóng lồng tiếng", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Duy trì bong bóng lồng tiếng YouTube");
            channel.setShowBadge(false);
            if (notificationManager != null) notificationManager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open, piFlags);

        Intent stopIntent = new Intent(this, DubService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIntent, piFlags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_bubble)
                .setContentTitle("Lồng tiếng video")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentIntent)
                .addAction(0, "Tắt bong bóng", stopPi);
        return builder.build();
    }

    private void startForegroundCompat() {
        String text = "Đang chờ video…";
        lastNotifText = text;
        Notification notification = buildNotification(text);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, notification);
        }
    }

    private void updateNotification(String text) {
        if (text == null) text = "";
        if (text.length() > 180) text = text.substring(0, 177) + "…";
        if (text.equals(lastNotifText)) return;
        lastNotifText = text;
        if (notificationManager != null && !destroyed) {
            try {
                notificationManager.notify(NOTIF_ID, buildNotification(text));
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------- Theo dõi YouTube MediaSession -------------------------

    private final Runnable monitorRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            try {
                monitorOnce();
            } catch (Throwable ignored) {
            }
            if (!destroyed) mainHandler.postDelayed(this, 300);
        }
    };

    private void monitorOnce() {
        if (!hasNotificationAccess(this)) {
            if (!permissionLost) {
                permissionLost = true;
                releaseController();
                playback = null;
                engine.setPlayback(null);
                resetCandidateState();
                refreshUi();
            }
            return;
        }
        permissionLost = false;
        if (mediaSessionManager == null) return;

        List<MediaController> sessions;
        try {
            sessions = mediaSessionManager.getActiveSessions(listenerComponent);
        } catch (Exception e) {
            return;
        }
        MediaController best = null;
        int bestScore = -1;
        if (sessions != null) {
            for (MediaController c : sessions) {
                try {
                    if (!SUPPORTED_PACKAGES.contains(c.getPackageName())) continue;
                    int score = 1;
                    PlaybackState st = c.getPlaybackState();
                    if (st != null) {
                        int state = st.getState();
                        if (state == PlaybackState.STATE_PLAYING) score = 4;
                        else if (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_BUFFERING
                                || state == PlaybackState.STATE_CONNECTING) score = 3;
                    }
                    MediaMetadata md = c.getMetadata();
                    if (md != null && !text(md, MediaMetadata.METADATA_KEY_TITLE).isEmpty()) score += 2;
                    if (score > bestScore) {
                        bestScore = score;
                        best = c;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        long now = SystemClock.elapsedRealtime();
        if (best == null) {
            if (sessionMissingSince == 0) sessionMissingSince = now;
            long grace = ytController != null ? 2500 : 3500;
            if (now - sessionMissingSince > grace && !sessionLostHandled) {
                releaseController();
                handleSessionLost();
            }
            return;
        }
        sessionMissingSince = 0;
        try {
            String pkg = best.getPackageName();
            if (pkg != null) activePackage = pkg;
        } catch (Exception ignored) {
        }
        if (ytController == null || controllerDead) {
            adoptController(best);
            return;
        }
        refreshController();
        refreshUi();
    }

    private boolean sessionLostHandled = false;

    private void adoptController(MediaController controller) {
        releaseController();
        ytController = controller;
        controllerDead = false;
        sessionLostHandled = false;
        sessionMissingSince = 0;
        ytCallback = new MediaController.Callback() {
            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                if (destroyed || ytController == null || permissionLost) return;
                refreshController();
            }

            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                if (destroyed || ytController == null || permissionLost) return;
                refreshController();
            }

            @Override
            public void onSessionDestroyed() {
                if (destroyed) return;
                controllerDead = true;
                handleControllerDestroyed();
            }
        };
        try {
            controller.registerCallback(ytCallback, mainHandler);
        } catch (Throwable ignored) {
        }
        refreshController();
        refreshUi();
    }

    private void handleControllerDestroyed() {
        releaseController();
        playback = null;
        engine.setPlayback(null);
        resetCandidateState();
        controllerDead = false;
        sessionMissingSince = SystemClock.elapsedRealtime();
        refreshUi();
    }

    private void releaseController() {
        activePackage = "";
        samplePosMs = -1;
        sampleFirstSeenMono = 0;
        sampleState = -1;
        sampleSpeed = -1f;
        sampleUpdateTime = 0;
        MediaController c = ytController;
        MediaController.Callback cb = ytCallback;
        ytController = null;
        ytCallback = null;
        controllerDead = false;
        if (c != null && cb != null) {
            try {
                c.unregisterCallback(cb);
            } catch (Throwable ignored) {
            }
        }
    }

    private void refreshController() {
        MediaController c = ytController;
        if (c == null) return;
        PlaybackState st = null;
        MediaMetadata md = null;
        try {
            st = c.getPlaybackState();
        } catch (Throwable ignored) {
        }
        try {
            md = c.getMetadata();
        } catch (Throwable ignored) {
        }
        long now = SystemClock.elapsedRealtime();
        if (md != null) extractMeta(md, now);
        int state = st != null ? st.getState() : PlaybackState.STATE_NONE;
        long pos = st != null ? Math.max(0, st.getPosition()) : 0;
        float speed = st != null ? st.getPlaybackSpeed() : 1.0f;
        if (speed <= 0.05f) speed = 1.0f;
        long updateTime = st != null ? st.getLastPositionUpdateTime() : 0;
        // Mốc cập nhật của MediaSession là thời điểm vị trí pos thực sự đúng. Dùng mốc này
        // khi nó còn mới để audio không bị trễ 100-300ms so với video. Nếu mốc cũ/không
        // nhất quán (một số ROM đóng băng timestamp dù pos vẫn chạy) thì tự ghi nhận mốc
        // theo lúc quan sát, đồng thời giữ nguyên mốc cũ khi pos không đổi để ngoại suy liền mạch.
        boolean changed = pos != samplePosMs || state != sampleState
                || Math.abs(speed - sampleSpeed) > 0.01f || sampleFirstSeenMono <= 0;
        if (changed) {
            long anchor = now;
            boolean fresh = updateTime > 0 && updateTime <= now + 80
                    && now - updateTime <= 2500;
            boolean independentlyMoved = pos != samplePosMs;
            boolean timestampChanged = updateTime != sampleUpdateTime;
            if (fresh && (!independentlyMoved || timestampChanged)) {
                anchor = updateTime;
            } else if (fresh && sampleFirstSeenMono <= 0) {
                anchor = updateTime;
            }
            samplePosMs = pos;
            sampleFirstSeenMono = anchor;
            sampleState = state;
            sampleSpeed = speed;
            sampleUpdateTime = updateTime;
        }
        DubAudioEngine.Playback pb = new DubAudioEngine.Playback(
                state, pos, sampleFirstSeenMono, speed, now, metaDurationSec);
        playback = pb;
        engine.setPlayback(pb);
    }

    private static String text(MediaMetadata md, String key) {
        try {
            CharSequence cs = md.getText(key);
            return cs == null ? "" : cs.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private void extractMeta(MediaMetadata md, long now) {
        String title = text(md, MediaMetadata.METADATA_KEY_TITLE);
        if (title.isEmpty()) title = text(md, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        String artist = text(md, MediaMetadata.METADATA_KEY_ARTIST);
        if (artist.isEmpty()) artist = text(md, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        android.media.MediaDescription desc = null;
        try {
            desc = md.getDescription();
            if (desc != null) {
                if (title.isEmpty() && desc.getTitle() != null) title = desc.getTitle().toString().trim();
                if (artist.isEmpty() && desc.getSubtitle() != null) artist = desc.getSubtitle().toString().trim();
            }
        } catch (Throwable ignored) {
        }
        if (title.isEmpty()) return;

        double durSec = 0;
        try {
            long durMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (durMs > 0) durSec = durMs / 1000.0;
        } catch (Throwable ignored) {
        }
        // Một số app (TikTok, Facebook, YouTube ReVanced…) công khai ID/URI video trong
        // MediaSession. Có được thì dùng link trực tiếp, khỏi dò tên dễ ra nhầm video.
        String mediaId = text(md, MediaMetadata.METADATA_KEY_MEDIA_ID);
        if (mediaId.isEmpty()) mediaId = text(md, "android.media.metadata.MEDIA_ID");
        if (mediaId.isEmpty() && desc != null) {
            try {
                if (desc.getMediaId() != null) mediaId = desc.getMediaId().trim();
            } catch (Throwable ignored) {
            }
        }
        String mediaUri = text(md, MediaMetadata.METADATA_KEY_MEDIA_URI);
        if (mediaUri.isEmpty()) mediaUri = text(md, "android.media.metadata.MEDIA_URI");
        if (mediaUri.isEmpty() && desc != null) {
            try {
                if (desc.getMediaUri() != null) mediaUri = desc.getMediaUri().toString().trim();
            } catch (Throwable ignored) {
            }
        }

        String base = title + "\n" + artist;
        boolean sameTitle = title.equals(metaTitle) && artist.equals(metaArtist)
                && mediaId.equals(metaMediaId) && mediaUri.equals(metaMediaUri);
        if (sameTitle && Math.abs(durSec - metaDurationSec) < 0.4) return;

        metaTitle = title;
        metaArtist = artist;
        metaMediaId = mediaId;
        metaMediaUri = mediaUri;
        if (!sameTitle) metaDurationSec = durSec;
        else if (durSec > 0) metaDurationSec = durSec;
        double effectiveDur = metaDurationSec;
        String sig = base + "|" + Math.round(effectiveDur);

        if (!activeBase.isEmpty() && base.equals(activeBase)) {
            if (activeDurationSec <= 0 && effectiveDur > 0) {
                activeDurationSec = effectiveDur;
                activeSignature = sig;
                metaSignature = sig;
                return;
            }
            if (effectiveDur <= 0 || activeDurationSec <= 0
                    || Math.abs(effectiveDur - activeDurationSec) <= 2.0) {
                metaSignature = sig;
                return;
            }
        }

        // Metadata mới: đợi 450ms cho ổn định rồi mới coi là đổi video
        candidateTitle = title;
        candidateArtist = artist;
        candidateMediaId = mediaId;
        candidateMediaUri = mediaUri;
        candidateBase = base;
        candidateDurationSec = effectiveDur;
        candidateSignature = sig;
        candidateAt = now;
        metaSignature = sig;
        mainHandler.removeCallbacks(candidateCheckRunnable);
        mainHandler.postDelayed(candidateCheckRunnable, 450);
    }

    private final Runnable candidateCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || candidateSignature.isEmpty()) return;
            if (!hasNotificationAccess(DubService.this) || ytController == null) return;
            long now = SystemClock.elapsedRealtime();
            long elapsed = now - candidateAt;
            if (elapsed < 430) {
                mainHandler.postDelayed(this, Math.max(30, 450 - elapsed));
                return;
            }
            String base = candidateBase;
            String sig = candidateSignature;
            if (base.isEmpty()) return;
            if (!activeBase.isEmpty() && base.equals(activeBase)) {
                if (activeDurationSec <= 0 || candidateDurationSec <= 0
                        || Math.abs(candidateDurationSec - activeDurationSec) <= 2.0) {
                    if (candidateDurationSec > 0 && activeDurationSec <= 0) {
                        activeDurationSec = candidateDurationSec;
                        activeSignature = sig;
                    }
                    return;
                }
            }
            String title = candidateTitle;
            String artist = candidateArtist;
            String mediaId = candidateMediaId;
            String mediaUri = candidateMediaUri;
            double dur = candidateDurationSec;
            resetCandidateState();
            onVideoChanged(title, artist, mediaId, mediaUri, dur, base, sig);
        }
    };

    private void resetCandidateState() {
        mainHandler.removeCallbacks(candidateCheckRunnable);
        candidateTitle = "";
        candidateArtist = "";
        candidateMediaId = "";
        candidateMediaUri = "";
        candidateBase = "";
        candidateSignature = "";
        candidateDurationSec = 0;
        candidateAt = 0;
    }

    private void clearMetaAndActive() {
        activeTitle = "";
        activeArtist = "";
        activeMediaId = "";
        activeMediaUri = "";
        activeBase = "";
        activeSignature = "";
        activeDurationSec = 0;
        metaTitle = "";
        metaArtist = "";
        metaMediaId = "";
        metaMediaUri = "";
        metaDurationSec = 0;
        metaSignature = "";
    }

    private void handleSessionLost() {
        sessionLostHandled = true;
        resetCandidateState();
        playback = null;
        engine.setPlayback(null);
        if (forcedFlow) {
            clearMetaAndActive();
            refreshUi();
            return;
        }
        resetForNewVideo();
        clearMetaAndActive();
        stage = "";
        resolvingTitle = "";
        resolveNote = "";
        engine.setPlayback(null);
        refreshUi();
    }

    private void onVideoChanged(String title, String artist, String mediaId, String mediaUri,
                                double durSec, String base, String sig) {
        metaTitle = title;
        metaArtist = artist;
        metaMediaId = mediaId == null ? "" : mediaId;
        metaMediaUri = mediaUri == null ? "" : mediaUri;
        metaDurationSec = durSec;
        metaSignature = sig;

        if (forcedFlow) {
            activeTitle = title;
            activeArtist = artist;
            activeMediaId = metaMediaId;
            activeMediaUri = metaMediaUri;
            activeBase = base;
            activeSignature = sig;
            activeDurationSec = durSec;
            if (currentJob != null && currentJob.duration > 0 && durSec > 0
                    && Math.abs(currentJob.duration - durSec) > 10) {
                cancelForcedAndResolve();
            } else {
                refreshUi();
            }
            return;
        }

        activeTitle = title;
        activeArtist = artist;
        activeMediaId = metaMediaId;
        activeMediaUri = metaMediaUri;
        activeBase = base;
        activeSignature = sig;
        activeDurationSec = durSec;
        if (!sig.equals(resolveRetrySig)) {
            resolveRetrySig = sig;
            resolveRetryCount = 0;
        }

        String cached = signatureToUrl.get(sig);
        if (cached != null && !cached.isEmpty()) {
            resetForNewVideo();
            stage = "creating";
            resolvingTitle = title;
            refreshUi();
            startCreateJob(cached, epoch);
        } else {
            beginResolveCurrent();
        }
    }

    private void cancelForcedAndResolve() {
        forcedFlow = false;
        forcedUrl = "";
        forcedTitle = "";
        beginResolveCurrent();
    }

    // ------------------------- Tạo / theo dõi tác vụ lồng tiếng -------------------------

    /** Đọc lại địa chỉ máy chủ vừa đổi trong app và làm lại tác vụ hiện tại nếu có. */
    private void applyServerConfigFromPrefs() {
        String loaded = normalizeServerUrl(prefs.getString(KEY_SERVER, ""));
        if (loaded == null || loaded.isEmpty()) loaded = DEFAULT_SERVER_URL;
        serverUrl = loaded;
        api = serverUrl.isEmpty() ? null : new DubApi(serverUrl);
        recoverAfterServerChange();
    }

    /**
     * Nếu máy chủ đang cấu hình không kết nối được (thường do link tunnel localhost.run hết hạn)
     * nhưng server youtube-dub chạy ngay trên điện thoại vẫn sống ở 127.0.0.1:3000 thì tự chuyển
     * sang địa chỉ cục bộ và làm lại tác vụ hiện tại.
     */
    private void maybeFallbackToLocal() {
        if (destroyed) return;
        if (serverUrl == null || serverUrl.isEmpty() || DEFAULT_SERVER_URL.equals(serverUrl)) return;
        long now = SystemClock.elapsedRealtime();
        if (localFallbackInFlight || now - lastLocalProbeAt < 2500) return;
        localFallbackInFlight = true;
        lastLocalProbeAt = now;
        final String targetAtStart = serverUrl;
        io.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    DubApi.Health h = new DubApi(DEFAULT_SERVER_URL).health();
                    ok = h != null && h.ok;
                } catch (Exception ignored) {
                }
                final boolean found = ok;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        localFallbackInFlight = false;
                        if (destroyed || !found) return;
                        if (!targetAtStart.equals(serverUrl)) return;
                        serverUrl = DEFAULT_SERVER_URL;
                        api = new DubApi(serverUrl);
                        prefs.edit().putString(KEY_SERVER, serverUrl).apply();
                        recoverAfterServerChange();
                    }
                });
            }
        });
    }

    private void recoverAfterServerChange() {
        errorMessage = "";
        if (currentJob != null && currentJob.url != null && !currentJob.url.isEmpty()) {
            final String url = currentJob.url;
            final String title = currentJob.title;
            resetForNewVideo();
            stage = "creating";
            resolvingTitle = title == null ? "" : title;
            refreshUi();
            startCreateJob(url, epoch);
        } else if (forcedFlow && !forcedUrl.isEmpty()) {
            resetForNewVideo();
            stage = "creating";
            resolvingTitle = forcedTitle.isEmpty() ? "Video YouTube" : forcedTitle;
            refreshUi();
            startCreateJob(forcedUrl, epoch);
        } else if (!activeBase.isEmpty()) {
            beginResolveCurrent();
        } else {
            refreshUi();
        }
    }

    private void resetForNewVideo() {
        epoch++;
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.removeCallbacks(resolveRetryRunnable);
        jobPollingActive = false;
        pollInFlight = false;
        pollFailCount = 0;
        pendingVoiceJobId = "";
        currentJob = null;
        engine.setJob(null);
        errorMessage = "";
        stage = "";
        resolveNote = "";
        lastPriorityKey = "";
        lastRetryKey = "";
        downloading.clear();
        lastExpandedErrorKey = "";
    }

    /** Link trực tiếp lấy từ MediaSession (ID/URI) nếu app đang phát có công khai. */
    private String directVideoUrlForActive() {
        String pkg = activePackage == null ? "" : activePackage;
        String id = activeMediaId == null ? "" : activeMediaId.trim();
        String uri = activeMediaUri == null ? "" : activeMediaUri.trim();
        if (pkg.contains("musically") || pkg.contains("trill")) {
            if (uri.startsWith("http") && uri.contains("tiktok")) return uri;
            if (isDigits(id) && id.length() >= 10) return "https://m.tiktok.com/v/" + id + ".html";
            return null;
        }
        if (pkg.contains("youtube")) {
            if (uri.startsWith("http") && (uri.contains("youtube.com") || uri.contains("youtu.be"))) return uri;
            if (id.matches("[A-Za-z0-9_-]{11}")) return "https://www.youtube.com/watch?v=" + id;
            return null;
        }
        if (pkg.contains("facebook")) {
            if (uri.startsWith("http") && (uri.contains("facebook.com") || uri.contains("fb.watch"))) return uri;
            if (isDigits(id) && id.length() >= 8) return "https://www.facebook.com/watch/?v=" + id;
            return null;
        }
        return null;
    }

    private final Runnable resolveRetryRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || activeBase.isEmpty()) return;
            beginResolveCurrent(true);
        }
    };

    private void beginResolveCurrent() {
        beginResolveCurrent(false);
    }

    private void beginResolveCurrent(boolean retry) {
        if (activeBase.isEmpty()) return;
        if (serverUrl.isEmpty() || api == null) {
            errorMessage = "Chưa cấu hình địa chỉ máy chủ. Mở app để nhập địa chỉ.";
            stage = "";
            refreshUi();
            return;
        }
        if (!retry && !activeSignature.equals(resolveRetrySig)) {
            resolveRetrySig = activeSignature;
            resolveRetryCount = 0;
        }
        resetForNewVideo();
        final int myEpoch = epoch;
        final String title = activeTitle;
        final String artist = activeArtist;
        final String base = activeBase;
        final String sig = activeSignature;
        final double dur = activeDurationSec;
        final String source = resolveSourceForPackage(activePackage);
        final String mediaId = activeMediaId == null ? "" : activeMediaId;
        final String mediaUri = activeMediaUri == null ? "" : activeMediaUri;

        // Ưu tiên link trực tiếp nếu MediaSession có ID/URI video: khỏi dò tên, không sai video.
        final String direct = directVideoUrlForActive();
        if (direct != null && !direct.isEmpty()) {
            if (!base.isEmpty() && !sig.isEmpty()) signatureToUrl.put(sig, direct);
            stage = "creating";
            resolvingTitle = title.isEmpty() ? "Video" : title;
            refreshUi();
            startCreateJob(direct, myEpoch);
            return;
        }

        stage = "resolving";
        resolvingTitle = activeTitle.isEmpty() ? metaTitle : activeTitle;
        refreshUi();
        final DubApi client = api;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final DubApi.Resolved resolved = client.resolve(title, artist, dur, source, mediaId, mediaUri);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            if (resolved.url == null || resolved.url.isEmpty()) {
                                failWith("Không tự nhận diện được video đang phát. Hãy bấm Chia sẻ → Lồng tiếng video hoặc dán link trong app.");
                                return;
                            }
                            if (!base.isEmpty() && !sig.isEmpty()) signatureToUrl.put(sig, resolved.url);
                            if (resolvingTitle.isEmpty() || "Video YouTube".equals(resolvingTitle)) {
                                resolvingTitle = resolved.title;
                            }
                            stage = "creating";
                            resolveNote = "";
                            refreshUi();
                            startCreateJob(resolved.url, myEpoch);
                        }
                    });
                } catch (final DubApi.ApiException e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            if (e.status == 0) maybeFallbackToLocal();
                            // YouTube đôi khi trả kết quả tìm kiếm thiếu/khác lúc; với lỗi 422
                            // (chưa khớp video) tự thử lại vài lần trước khi báo lỗi.
                            if (e.status == 422
                                    && ("youtube".equals(source) || "tiktok".equals(source))
                                    && resolveRetryCount < 2) {
                                resolveRetryCount++;
                                errorMessage = "";
                                stage = "resolving";
                                resolveNote = "Chưa khớp ngay, đang thử nhận diện lại ("
                                        + resolveRetryCount + "/2)…";
                                refreshUi();
                                mainHandler.postDelayed(resolveRetryRunnable, 3500L);
                                return;
                            }
                            failWith(e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void startCreateJob(final String url, final int myEpoch) {
        final DubApi client = api;
        if (client == null) {
            failWith("Chưa cấu hình địa chỉ máy chủ. Mở app để nhập địa chỉ.");
            return;
        }
        final String v = voice;
        final double r = rate;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final DubApi.Job job = client.createJob(url, v, r);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            attachJob(job, myEpoch);
                        }
                    });
                } catch (final DubApi.ApiException e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            if (e.status == 0) maybeFallbackToLocal();
                            failWith(e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void failWith(String message) {
        errorMessage = message == null || message.isEmpty() ? "Có lỗi xảy ra." : message;
        stage = "";
        refreshUi();
    }

    private void setForcedUrl(String url) {
        resetForNewVideo();
        resetCandidateState();
        forcedFlow = true;
        forcedUrl = url;
        forcedTitle = "";
        clearMetaAndActive();
        resolvingTitle = "Video";
        errorMessage = "";
        stage = "creating";
        if (serverUrl.isEmpty() || api == null) {
            stage = "";
            errorMessage = "Chưa cấu hình địa chỉ máy chủ. Mở app để nhập địa chỉ.";
            refreshUi();
            return;
        }
        refreshUi();
        startCreateJob(url, epoch);
    }

    private boolean shouldPollJob(DubApi.Job job) {
        if (job == null) return false;
        return "analyzing".equals(job.status) || "ready".equals(job.status);
    }

    private void attachJob(final DubApi.Job job, final int myEpoch) {
        if (job == null) {
            failWith("Máy chủ không trả về tác vụ.");
            return;
        }
        if (forcedFlow && activeDurationSec > 0 && job.duration > 0
                && Math.abs(job.duration - activeDurationSec) > 10) {
            forcedFlow = false;
            forcedUrl = "";
            forcedTitle = "";
            beginResolveCurrent();
            return;
        }
        currentJob = job;
        stage = "";
        errorMessage = "";
        pollFailCount = 0;
        lastPriorityKey = "";
        lastRetryKey = "";
        lastExpandedErrorKey = "";
        if (forcedFlow && job.title != null && !job.title.isEmpty()) forcedTitle = job.title;
        resolvingTitle = "";
        engine.setJob(job);
        cleanupCacheAsync(job.id);
        boolean voiceMismatch = !voice.equals(job.voice) || Math.abs(rate - job.rate) > 0.001;
        if (voiceMismatch) {
            if ("analyzing".equals(job.status)) {
                pendingVoiceJobId = job.id;
            } else {
                performVoiceChange(job.id, job.title, myEpoch);
                return;
            }
        }
        jobPollingActive = shouldPollJob(job);
        mainHandler.removeCallbacks(pollRunnable);
        if (jobPollingActive) schedulePoll(700);
        refreshUi();
        housekeeping();
    }

    private void updateJob(final DubApi.Job fresh) {
        if (fresh == null) return;
        currentJob = fresh;
        jobPollingActive = shouldPollJob(fresh);
        if (!jobPollingActive) mainHandler.removeCallbacks(pollRunnable);

        if (pendingVoiceJobId.equals(fresh.id) && !"analyzing".equals(fresh.status)) {
            pendingVoiceJobId = "";
            if (("ready".equals(fresh.status) || "done".equals(fresh.status))
                    && (!voice.equals(fresh.voice) || Math.abs(rate - fresh.rate) > 0.001)) {
                performVoiceChange(fresh.id, fresh.title, epoch);
                return;
            }
        }
        if ("error".equals(fresh.status) && pendingVoiceJobId.equals(fresh.id)) {
            pendingVoiceJobId = "";
        }
        if (forcedFlow && activeDurationSec > 0 && fresh.duration > 0
                && Math.abs(fresh.duration - activeDurationSec) > 10) {
            forcedFlow = false;
            forcedUrl = "";
            forcedTitle = "";
            beginResolveCurrent();
            return;
        }
        refreshUi();
        housekeeping();
    }

    private void schedulePoll(long delay) {
        mainHandler.removeCallbacks(pollRunnable);
        if (jobPollingActive && currentJob != null && !destroyed) {
            mainHandler.postDelayed(pollRunnable, delay);
        }
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || !jobPollingActive || currentJob == null || pollInFlight) return;
            final DubApi.Job job = currentJob;
            final String id = job.id;
            final int myEpoch = epoch;
            final DubApi client = api;
            if (client == null) return;
            pollInFlight = true;
            io.execute(new Runnable() {
                @Override
                public void run() {
                    DubApi.Job fresh = null;
                    String err = null;
                    int status = 0;
                    try {
                        fresh = client.getJob(id);
                    } catch (DubApi.ApiException e) {
                        err = e.getMessage();
                        status = e.status;
                    }
                    final DubApi.Job fjob = fresh;
                    final String ferr = err;
                    final int fstatus = status;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch || currentJob == null
                                    || !id.equals(currentJob.id)) {
                                return;
                            }
                            pollInFlight = false;
                            if (fjob != null) {
                                pollFailCount = 0;
                                if (errorMessage.startsWith("Mất kết nối máy chủ")) errorMessage = "";
                                updateJob(fjob);
                            } else {
                                if (fstatus == 404 || fstatus == 410) {
                                    jobPollingActive = false;
                                    failWith(ferr != null && !ferr.isEmpty()
                                            ? ferr : "Không tìm thấy tác vụ. Hãy thử lại.");
                                    return;
                                }
                                pollFailCount++;
                                if (fstatus == 0) maybeFallbackToLocal();
                                if (pollFailCount >= 3) {
                                    errorMessage = "Mất kết nối máy chủ, đang thử lại…";
                                    stage = "";
                                    refreshUi();
                                }
                            }
                            if (jobPollingActive) schedulePoll(1200);
                        }
                    });
                }
            });
        }
    };

    // ------------------------- Đổi giọng / thử lại / dừng -------------------------

    private void changeVoice(String newVoice, float newRate) {
        String v = normalizeVoice(newVoice);
        double r = normalizeRate(newRate);
        boolean sameConfig = v.equals(voice) && Math.abs(r - rate) < 0.001;
        voice = v;
        rate = r;
        prefs.edit().putString(KEY_VOICE, voice).putFloat(KEY_RATE, (float) rate).apply();
        if (sameConfig) {
            refreshUi();
            return;
        }
        if (currentJob == null) {
            refreshUi();
            return;
        }
        if ("error".equals(currentJob.status)) {
            refreshUi();
            return;
        }
        if ("analyzing".equals(currentJob.status)) {
            pendingVoiceJobId = currentJob.id;
            refreshUi();
            return;
        }
        if (voice.equals(currentJob.voice) && Math.abs(rate - currentJob.rate) < 0.001) {
            refreshUi();
            return;
        }
        performVoiceChange(currentJob.id, currentJob.title, epoch);
    }

    private void performVoiceChange(final String jobId, final String title, int ignoredEpoch) {
        final DubApi client = api;
        if (client == null) {
            failWith("Chưa cấu hình địa chỉ máy chủ. Mở app để nhập địa chỉ.");
            return;
        }
        resetForNewVideoKeepCurrentJob();
        stage = "voice";
        resolvingTitle = title == null ? "" : title;
        refreshUi();
        final int myEpoch = epoch;
        final String v = voice;
        final double r = rate;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final DubApi.Job job = client.changeVoice(jobId, v, r);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            attachJob(job, myEpoch);
                        }
                    });
                } catch (final DubApi.ApiException e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            stage = "";
                            errorMessage = e.getMessage();
                            if (currentJob != null) {
                                jobPollingActive = shouldPollJob(currentJob);
                                if (jobPollingActive) schedulePoll(1500);
                            }
                            refreshUi();
                        }
                    });
                }
            }
        });
    }

    /** Tăng epoch, dừng poll cũ nhưng vẫn giữ currentJob để phát tiếp trong lúc đổi giọng. */
    private void resetForNewVideoKeepCurrentJob() {
        epoch++;
        mainHandler.removeCallbacks(pollRunnable);
        jobPollingActive = false;
        pollInFlight = false;
        pollFailCount = 0;
        pendingVoiceJobId = "";
        errorMessage = "";
        stage = "";
        lastExpandedErrorKey = "";
    }

    private void retryNow() {
        if (serverUrl.isEmpty() || api == null) {
            errorMessage = "Chưa cấu hình địa chỉ máy chủ. Mở app để nhập địa chỉ.";
            refreshUi();
            return;
        }
        if (currentJob == null) {
            if (!forcedUrl.isEmpty()) {
                resetForNewVideo();
                stage = "creating";
                resolvingTitle = forcedTitle.isEmpty() ? "Video YouTube" : forcedTitle;
                refreshUi();
                startCreateJob(forcedUrl, epoch);
                return;
            }
            if (!activeBase.isEmpty()) {
                beginResolveCurrent();
                return;
            }
            return;
        }
        final DubApi.Job job = currentJob;
        if ("error".equals(job.status)) {
            String url = job.url;
            if (url == null || url.isEmpty()) url = forcedUrl;
            if (url == null || url.isEmpty()) return;
            String title = job.title;
            resetForNewVideo();
            stage = "creating";
            resolvingTitle = title == null ? "Video YouTube" : title;
            refreshUi();
            startCreateJob(url, epoch);
            return;
        }
        if (job.chunks != null && !job.chunks.isEmpty()) {
            int idx = engine.getCurrentChunkIndex();
            if (idx < 0) idx = 0;
            if (idx >= job.chunks.size()) idx = job.chunks.size() - 1;
            DubApi.Chunk chunk = job.chunks.get(idx);
            if ("error".equals(chunk.status)) {
                errorMessage = "";
                queueChunkRetry(job.id, chunk.index, true);
            } else if ("pending".equals(chunk.status)) {
                queuePriority(job.id, chunk.index, true);
            }
        }
        refreshUi();
    }

    private void queuePriority(final String jobId, final int index, boolean force) {
        long now = SystemClock.elapsedRealtime();
        String key = jobId + ":" + index;
        if (!force && key.equals(lastPriorityKey) && now - lastPriorityAt < 5000) return;
        lastPriorityKey = key;
        lastPriorityAt = now;
        final DubApi client = api;
        if (client == null) return;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    client.requestPriority(jobId, index);
                } catch (DubApi.ApiException ignored) {
                }
            }
        });
    }

    private void queueChunkRetry(final String jobId, final int index, boolean force) {
        long now = SystemClock.elapsedRealtime();
        String key = jobId + ":" + index;
        if (!force && key.equals(lastRetryKey) && now - lastRetryAt < 15000) return;
        lastRetryKey = key;
        lastRetryAt = now;
        final DubApi client = api;
        if (client == null) return;
        final int myEpoch = epoch;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final DubApi.Job fresh = client.retryChunk(jobId, index);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || myEpoch != epoch) return;
                            if (fresh != null) updateJob(fresh);
                            else refreshUi();
                        }
                    });
                } catch (DubApi.ApiException ignored) {
                }
            }
        });
    }

    private void stopEverything() {
        prefs.edit().putBoolean(KEY_BUBBLE_ENABLED, false).apply();
        stopSelf();
    }

    // ------------------------- Tải trước audio + ưu tiên đoạn đang xem -------------------------

    private final Runnable housekeepingRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            try {
                housekeeping();
            } catch (Throwable ignored) {
            }
            if (!destroyed) mainHandler.postDelayed(this, 1000);
        }
    };

    private void housekeeping() {
        DubApi.Job job = currentJob;
        if (job == null || job.chunks == null || job.chunks.isEmpty()) {
            refreshUi();
            return;
        }
        if ("error".equals(job.status)) {
            refreshUi();
            return;
        }
        int idx = engine.getCurrentChunkIndex();
        if (idx < 0) idx = 0;
        if (idx >= job.chunks.size()) idx = job.chunks.size() - 1;
        DubApi.Chunk cur = job.chunks.get(idx);
        if ("pending".equals(cur.status)) {
            queuePriority(job.id, cur.index, false);
        } else if ("error".equals(cur.status)) {
            queueChunkRetry(job.id, cur.index, false);
        }
        final DubApi client = api;
        if (client == null) {
            refreshUi();
            return;
        }
        int end = Math.min(idx + 2, job.chunks.size() - 1);
        for (int k = idx; k <= end; k++) {
            final DubApi.Chunk c = job.chunks.get(k);
            if (!"done".equals(c.status)) continue;
            final File file = engine.chunkFile(job.id, c.index);
            if (file.exists() && file.length() > 0) continue;
            final String key = job.id + ":" + c.index;
            if (downloading.contains(key)) continue;
            downloading.add(key);
            final String jobId = job.id;
            final int chunkIndex = c.index;
            downloads.execute(new Runnable() {
                @Override
                public void run() {
                    boolean failed = false;
                    try {
                        client.downloadChunk(jobId, chunkIndex, file);
                    } catch (DubApi.ApiException ignored) {
                        failed = true;
                    }
                    final boolean downloadFailed = failed;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            downloading.remove(key);
                            if (downloadFailed) maybeFallbackToLocal();
                            refreshUi();
                        }
                    });
                }
            });
        }
        refreshUi();
    }

    private void cleanupCacheAsync(final String keepJobId) {
        final File root = new File(getCacheDir(), DubAudioEngine.CACHE_DIR_NAME);
        final String keepName = DubAudioEngine.safeName(keepJobId);
        downloads.execute(new Runnable() {
            @Override
            public void run() {
                File[] children = root.listFiles();
                if (children == null) return;
                for (File child : children) {
                    if (!child.isDirectory()) {
                        child.delete();
                        continue;
                    }
                    if (child.getName().equals(keepName)) {
                        File[] files = child.listFiles();
                        if (files != null) {
                            for (File f : files) {
                                if (f.getName().endsWith(".part")) f.delete();
                            }
                        }
                    } else {
                        deleteRecursive(child);
                    }
                }
            }
        });
    }

    private static void deleteRecursive(File file) {
        if (file == null) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        file.delete();
    }

    // ------------------------- Giao diện bong bóng + trạng thái -------------------------

    private static String formatRate(double r) {
        double rounded = Math.round(r * 100.0) / 100.0;
        if (Math.abs(rounded - Math.rint(rounded)) < 0.001) {
            return ((int) Math.rint(rounded)) + ".0x";
        }
        return rounded + "x";
    }

    private String voiceLabel() {
        return voiceLabelFor(voice);
    }

    private String metaLine(DubApi.Job job) {
        StringBuilder sb = new StringBuilder();
        if (job != null) {
            if (job.language != null && !job.language.isEmpty() && !"unknown".equals(job.language)) {
                sb.append(job.language.toUpperCase()).append(" → VI");
            } else {
                sb.append("Đang phát hiện ngôn ngữ");
            }
            sb.append(" • ").append(job.done).append("/").append(job.total).append(" đoạn");
            sb.append(" • ").append(voiceLabel());
            sb.append(" • ").append(formatRate(rate));
        } else if (!metaArtist.isEmpty()) {
            sb.append(metaArtist);
        }
        return sb.toString();
    }

    private String languageMeta(DubApi.Job job) {
        if (job == null) return "";
        StringBuilder sb = new StringBuilder();
        if (job.language != null && !job.language.isEmpty() && !"unknown".equals(job.language)) {
            sb.append(job.language.toUpperCase()).append(" → Tiếng Việt");
        } else {
            sb.append("Đang phát hiện ngôn ngữ…");
        }
        sb.append(" • ").append(voiceLabel());
        return sb.toString();
    }

    private String displayTitle(DubApi.Job job, String forcedName) {
        if (job != null && job.title != null && !job.title.isEmpty()) return job.title;
        if (!metaTitle.isEmpty()) return metaTitle;
        if (forcedFlow && !forcedName.isEmpty()) return forcedName;
        if (!activeTitle.isEmpty()) return activeTitle;
        if (!resolvingTitle.isEmpty()) return resolvingTitle;
        return "Lồng tiếng video";
    }

    private void refreshUi() {
        if (destroyed) return;
        boolean hasAccess = hasNotificationAccess(this);
        DubApi.Job job = currentJob;
        boolean hasSession = playback != null || ytController != null;
        boolean hasChunks = job != null && job.chunks != null && !job.chunks.isEmpty();

        int idx = 0;
        DubApi.Chunk currentChunk = null;
        if (hasChunks) {
            idx = engine.getCurrentChunkIndex();
            if (idx < 0) idx = 0;
            if (idx >= job.chunks.size()) idx = job.chunks.size() - 1;
            currentChunk = job.chunks.get(idx);
        }

        String forcedName = !forcedTitle.isEmpty() ? forcedTitle : "Video YouTube";
        boolean pendingCandidate = !candidateSignature.isEmpty();
        boolean visible = forcedFlow || job != null || !stage.isEmpty() || !errorMessage.isEmpty()
                || hasSession || !hasAccess || serverUrl.isEmpty();

        String title = "Lồng tiếng video";
        String status;
        String meta = "";
        String label = "…";
        int color = OverlayBubble.COLOR_BLUE;
        boolean showRetry = false;
        boolean errorState = false;

        if (serverUrl.isEmpty() || api == null) {
            errorState = true;
            label = "!";
            color = OverlayBubble.COLOR_RED;
            title = displayTitle(job, forcedName);
            status = "Chưa cấu hình địa chỉ máy chủ. Mở app để nhập địa chỉ.";
        } else if (!hasAccess) {
            errorState = true;
            label = "!";
            color = OverlayBubble.COLOR_RED;
            title = displayTitle(job, forcedName);
            status = "Chưa bật quyền Truy cập thông báo. Mở app Lồng tiếng video để bật rồi quay lại.";
        } else if (!errorMessage.isEmpty()) {
            errorState = true;
            showRetry = true;
            label = "!";
            color = OverlayBubble.COLOR_RED;
            title = displayTitle(job, forcedName);
            status = errorMessage;
            meta = metaLine(job);
        } else if ("resolving".equals(stage)) {
            title = resolvingTitle.isEmpty() ? (metaTitle.isEmpty() ? "Video" : metaTitle) : resolvingTitle;
            status = resolveNote.isEmpty() ? "Đang nhận diện video…" : resolveNote;
            label = "…";
            color = OverlayBubble.COLOR_BLUE;
            meta = metaArtist;
        } else if ("creating".equals(stage)) {
            title = !resolvingTitle.isEmpty() ? resolvingTitle
                    : (!metaTitle.isEmpty() ? metaTitle : displayTitle(job, forcedName));
            status = "Đang tạo tác vụ lồng tiếng…";
            label = "…";
            color = OverlayBubble.COLOR_BLUE;
            meta = hasChunks ? metaLine(job) : (job != null ? languageMeta(job) : "");
        } else if ("voice".equals(stage)) {
            title = !resolvingTitle.isEmpty() ? resolvingTitle : displayTitle(job, forcedName);
            status = "Đang đổi giọng đọc…";
            label = "…";
            color = OverlayBubble.COLOR_BLUE;
            meta = metaLine(job);
        } else if (job != null) {
            title = (job.title != null && !job.title.isEmpty()) ? job.title
                    : (metaTitle.isEmpty() ? "Video YouTube" : metaTitle);
            if ("analyzing".equals(job.status)) {
                status = (job.analysisMessage != null && !job.analysisMessage.isEmpty())
                        ? job.analysisMessage : "Đang phân tích video… (ngôn ngữ, phụ đề)";
                label = "…";
                color = OverlayBubble.COLOR_BLUE;
                meta = languageMeta(job);
            } else if ("error".equals(job.status)) {
                errorState = true;
                showRetry = true;
                label = "!";
                color = OverlayBubble.COLOR_RED;
                status = (job.error != null && !job.error.isEmpty())
                        ? job.error : "Có lỗi khi phân tích video.";
                meta = languageMeta(job);
            } else if (currentChunk == null) {
                boolean allDone = job.total > 0;
                status = allDone ? "Đã lồng tiếng xong toàn bộ video." : "Đang chuẩn bị…";
                label = allDone ? "VI" : "…";
                color = allDone ? OverlayBubble.COLOR_GREEN : OverlayBubble.COLOR_BLUE;
                meta = metaLine(job);
            } else if ("done".equals(currentChunk.status)) {
                File file = engine.chunkFile(job.id, currentChunk.index);
                boolean fileReady = file.exists() && file.length() > 0;
                boolean downloadingNow = downloading.contains(job.id + ":" + currentChunk.index);
                boolean playing = playback != null && playback.state == PlaybackState.STATE_PLAYING;
                if (!fileReady && (downloadingNow || playing || forcedFlow)) {
                    status = "Đang tải audio tiếng Việt cho đoạn " + (idx + 1) + "…";
                    label = "…";
                    color = OverlayBubble.COLOR_BLUE;
                } else {
                    boolean allDone = job.total > 0 && job.done >= job.total;
                    status = allDone
                            ? "Đã lồng tiếng xong toàn bộ video."
                            : "Đang đọc tiếng Việt… (" + job.done + "/" + job.total + " đoạn xong)";
                    label = "VI";
                    color = OverlayBubble.COLOR_GREEN;
                }
                meta = metaLine(job);
            } else if ("error".equals(currentChunk.status)) {
                errorState = true;
                showRetry = true;
                label = "!";
                color = OverlayBubble.COLOR_RED;
                String detail = (currentChunk.error == null || currentChunk.error.isEmpty())
                        ? "Không xử lý được." : currentChunk.error;
                status = "Lỗi đoạn " + (idx + 1) + ": " + detail + " Bấm Thử lại.";
                meta = metaLine(job);
            } else {
                int pct = job.total > 0 ? Math.round(100f * job.done / job.total) : 0;
                String verb = "processing".equals(currentChunk.status)
                        ? "Đang dịch & đọc giọng AI đoạn " : "Đang chờ xử lý đoạn ";
                status = verb + (idx + 1) + "/" + Math.max(1, job.total) + "… ("
                        + job.done + "/" + job.total + " đoạn xong)";
                label = pct + "%";
                color = OverlayBubble.COLOR_AMBER;
                meta = metaLine(job);
            }
        } else if (hasSession) {
            title = metaTitle.isEmpty() ? "Video" : metaTitle;
            status = (pendingCandidate || metaTitle.isEmpty())
                    ? "Đang nhận diện video…" : "Đang chờ thông tin video…";
            label = "…";
            color = OverlayBubble.COLOR_BLUE;
            meta = metaArtist;
        } else if (forcedFlow) {
            title = forcedName;
            status = "Đang chuẩn bị lồng tiếng…";
            label = "…";
            color = OverlayBubble.COLOR_BLUE;
        } else {
            status = "Đang chờ video…";
            label = "…";
            color = OverlayBubble.COLOR_SLATE;
        }

        if (visible) hadActiveBubble = true;

        String voiceKey = "male".equals(voice) ? "male" : "female";
        String uiKey = (visible ? "1" : "0") + "|" + label + "|" + color + "|" + title + "|"
                + status + "|" + meta + "|" + voiceKey + "|" + showRetry;
        if (uiKey.equals(lastUiKey)) return;
        lastUiKey = uiKey;

        if (visible) {
            bubble.show();
            bubble.setBubble(label, color);
            bubble.setPanel(title, status, meta, voiceKey, showRetry);
        } else {
            bubble.hide();
        }

        String errorKey = errorState ? status : "";
        if (errorState && !errorKey.isEmpty() && !errorKey.equals(lastExpandedErrorKey)) {
            lastExpandedErrorKey = errorKey;
            bubble.setExpanded(true);
        } else if (!errorState) {
            lastExpandedErrorKey = "";
        }

        if (!status.equals(savedStatus)) {
            savedStatus = status;
            prefs.edit().putString(KEY_SERVICE_STATUS, status).apply();
        }
        if (!title.equals(savedTitle)) {
            savedTitle = title;
            prefs.edit().putString(KEY_SERVICE_TITLE, title).apply();
        }
        String notifText = title.isEmpty() || "Lồng tiếng video".equals(title)
                ? status : title + " — " + status;
        updateNotification(notifText);
    }

    @Override
    public void onVoiceSelected(final String newVoice) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed) changeVoice(newVoice, (float) rate);
            }
        });
    }

    @Override
    public void onRetryRequested() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed) retryNow();
            }
        });
    }

    @Override
    public void onOpenAppRequested() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed) return;
                try {
                    Intent open = new Intent(DubService.this, MainActivity.class);
                    open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    open.putExtra(MainActivity.EXTRA_OPEN_PASTE, true);
                    startActivity(open);
                } catch (Exception ignored) {
                }
            }
        });
    }

    @Override
    public void onStopRequested() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed) stopEverything();
            }
        });
    }
}
