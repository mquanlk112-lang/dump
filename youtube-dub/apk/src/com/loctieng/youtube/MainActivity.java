package com.loctieng.youtube;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Màn hình cài đặt: máy chủ, quyền, giọng đọc, bật/tắt bong bóng + nhận link chia sẻ từ YouTube. */
public class MainActivity extends Activity {
    private static final int REQ_NOTIF = 1001;
    public static final String EXTRA_OPEN_PASTE = "open_paste";

    // Giao diện kiểu Meta + Discord: thanh đầu tối kiểu Discord, nội dung nền sáng + card trắng kiểu Meta.
    private static final int BG = 0xFFF0F2F5;
    private static final int CARD = 0xFFFFFFFF;
    private static final int TEXT = 0xFF1C1E21;
    private static final int MUTED = 0xFF65676B;
    private static final int ACCENT = 0xFF0866FF;
    private static final int SIDEBAR = 0xFF15171C;
    private static final int SIDEBAR_TEXT = 0xFFF5F6F8;
    private static final int SIDEBAR_MUTED = 0xFFA3A7AF;
    private static final int BORDER = 0xFFDDE1E6;
    private static final int BTN_BG = 0xFFE4E6EB;
    private static final int BTN_TEXT = 0xFF1C1E21;
    private static final int OK_GREEN = 0xFF1F7A3D;
    private static final int WARN_AMBER = 0xFFB26A00;
    private static final int ERR_RED = 0xFFC62828;

    private SharedPreferences prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean destroyed = false;

    private String serverUrl = "";
    private String voice = "female";
    private double rate = 1.0;
    private boolean pendingStart = false;
    private String pendingForcedUrl = null;
    private String promptedFor = "";
    private String serverCheckState = "Chưa kiểm tra";
    private boolean serverCheckOk = false;
    private boolean checkingServer = false;
    private int healthCheckSeq = 0;

    private TextView tvServer;
    private TextView tvServerCheck;
    private TextView tvOverlayState;
    private TextView tvListenerState;
    private TextView tvNotifState;
    private TextView btnOverlay;
    private TextView btnListener;
    private TextView btnNotif;
    private LinearLayout notifRow;
    private final Map<String, TextView> voiceButtons = new HashMap<>();
    private TextView btnRate10;
    private TextView btnRate11;
    private TextView btnRate125;
    private TextView btnToggle;
    private TextView tvServiceState;
    private TextView tvServiceDetail;
    private MediaPlayer testPlayer;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            refreshDynamic();
            uiHandler.postDelayed(this, 600);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(SIDEBAR);
        getWindow().setNavigationBarColor(SIDEBAR);

        prefs = getSharedPreferences(DubService.PREFS, MODE_PRIVATE);
        serverUrl = DubService.normalizeServerUrl(prefs.getString(DubService.KEY_SERVER, ""));
        if (serverUrl == null || serverUrl.isEmpty()) {
            serverUrl = DubService.DEFAULT_SERVER_URL;
            prefs.edit().putString(DubService.KEY_SERVER, serverUrl).apply();
        }
        voice = DubService.normalizeVoice(prefs.getString(DubService.KEY_VOICE, "female"));
        rate = DubService.normalizeRate(prefs.getFloat(DubService.KEY_RATE, 1.0f));

        buildUi();
        handleIntent(getIntent());
        consumeOpenPaste(getIntent());
        refreshDynamic();
        if (!serverUrl.isEmpty()) checkServer();
        if (pendingForcedUrl == null && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("notif_asked", false)) {
            prefs.edit().putBoolean("notif_asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        if (color == CARD) drawable.setStroke(dp(1), BORDER);
        return drawable;
    }

    private TextView tv(String content, float sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        return view;
    }

    private TextView makeButton(String label, int bg, int fg) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextColor(fg);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        button.setTypeface(null, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(9), dp(12), dp(9));
        button.setBackground(rounded(bg, 10));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private LinearLayout.LayoutParams matchParams(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        return lp;
    }

    private LinearLayout makeCard(LinearLayout parent, String heading) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(CARD, 14));
        card.setPadding(dp(16), dp(15), dp(16), dp(15));
        card.setElevation(dp(1));
        parent.addView(card, matchParams(12));
        if (heading != null && !heading.isEmpty()) {
            TextView title = tv(heading, 11.5f, MUTED, true);
            title.setLetterSpacing(0.08f);
            card.addView(title);
        }
        return card;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView makeBadge(String label) {
        TextView badge = new TextView(this);
        badge.setText(label);
        badge.setTextColor(0xFFD7DAE0);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(dp(9), dp(5), dp(9), dp(5));
        badge.setBackground(rounded(0xFF262B33, 99));
        return badge;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(outer);

        // Thanh đầu tối kiểu Discord: nhận diện thương hiệu + trạng thái chính.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(SIDEBAR);
        header.setPadding(dp(18), dp(22), dp(18), dp(18));
        outer.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout brandRow = row();
        TextView mark = tv("VI", 15f, Color.WHITE, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(rounded(ACCENT, 12));
        brandRow.addView(mark, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams brandTextLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        brandTextLp.leftMargin = dp(12);
        TextView heading = tv("Lồng tiếng video", 21f, SIDEBAR_TEXT, true);
        brandText.addView(heading);
        TextView sub = tv("YouTube, TikTok, Facebook… — bong bóng AI tự dịch và đọc tiếng Việt", 12f, SIDEBAR_MUTED, false);
        sub.setLineSpacing(dp(2), 1f);
        brandText.addView(sub, matchParams(2));
        brandRow.addView(brandText, brandTextLp);
        header.addView(brandRow);

        LinearLayout badges = row();
        badges.setPadding(0, dp(14), 0, 0);
        badges.addView(makeBadge("7 giọng đọc"));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.leftMargin = dp(6);
        badges.addView(makeBadge("Miễn phí, không cần API key"), bLp);
        header.addView(badges);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(4), dp(16), dp(32));
        outer.addView(root);

        // ------ Máy chủ ------
        LinearLayout serverCard = makeCard(root, "MÁY CHỦ");
        tvServer = tv("Chưa cấu hình", 14f, TEXT, true);
        tvServer.setSingleLine(true);
        tvServer.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        serverCard.addView(tvServer, matchParams(8));
        tvServerCheck = tv("Chưa kiểm tra", 12f, MUTED, false);
        tvServerCheck.setLineSpacing(dp(2), 1f);
        serverCard.addView(tvServerCheck, matchParams(3));
        LinearLayout serverRow = row();
        TextView btnServer = makeButton("Đổi máy chủ", BTN_BG, BTN_TEXT);
        btnServer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showServerDialog();
            }
        });
        serverRow.addView(btnServer);
        TextView btnCheck = makeButton("Kiểm tra kết nối", BTN_BG, BTN_TEXT);
        LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkLp.leftMargin = dp(8);
        btnCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkServer();
            }
        });
        serverRow.addView(btnCheck, checkLp);
        serverCard.addView(serverRow, matchParams(10));

        // ------ Quyền ------
        LinearLayout permCard = makeCard(root, "QUYỀN CẦN THIẾT");

        LinearLayout overlayRow = row();
        LinearLayout overlayTexts = new LinearLayout(this);
        overlayTexts.setOrientation(LinearLayout.VERTICAL);
        overlayTexts.addView(tv("Hiển thị bong bóng trên ứng dụng khác", 13f, TEXT, false));
        tvOverlayState = tv("Chưa bật", 11.5f, WARN_AMBER, false);
        overlayTexts.addView(tvOverlayState, matchParams(2));
        overlayRow.addView(overlayTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnOverlay = makeButton("Bật", BTN_BG, BTN_TEXT);
        btnOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openOverlaySettings();
            }
        });
        overlayRow.addView(btnOverlay);
        permCard.addView(overlayRow, matchParams(12));

        LinearLayout listenerRow = row();
        LinearLayout listenerTexts = new LinearLayout(this);
        listenerTexts.setOrientation(LinearLayout.VERTICAL);
        listenerTexts.addView(tv("Truy cập thông báo (đọc video YouTube đang phát)", 13f, TEXT, false));
        tvListenerState = tv("Chưa bật", 11.5f, WARN_AMBER, false);
        listenerTexts.addView(tvListenerState, matchParams(2));
        listenerRow.addView(listenerTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnListener = makeButton("Bật", BTN_BG, BTN_TEXT);
        btnListener.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openListenerSettings();
            }
        });
        listenerRow.addView(btnListener);
        permCard.addView(listenerRow, matchParams(12));
        TextView listenerHint = tv("Trong danh sách, chọn “Lồng tiếng video” rồi gạt bật.", 11.5f, MUTED, false);
        listenerHint.setLineSpacing(dp(2), 1f);
        permCard.addView(listenerHint, matchParams(5));

        notifRow = row();
        LinearLayout notifTexts = new LinearLayout(this);
        notifTexts.setOrientation(LinearLayout.VERTICAL);
        notifTexts.addView(tv("Cho phép gửi thông báo (chạy nền)", 13f, TEXT, false));
        tvNotifState = tv("Chưa bật", 11.5f, WARN_AMBER, false);
        notifTexts.addView(tvNotifState, matchParams(2));
        notifRow.addView(notifTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnNotif = makeButton("Bật", BTN_BG, BTN_TEXT);
        btnNotif.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestNotificationPermission();
            }
        });
        notifRow.addView(btnNotif);
        permCard.addView(notifRow, matchParams(12));
        if (Build.VERSION.SDK_INT < 33) notifRow.setVisibility(View.GONE);

        // ------ Giọng đọc ------
        LinearLayout voiceCard = makeCard(root, "GIỌNG ĐỌC");
        LinearLayout voiceRow = row();
        for (final String voiceId : DubService.VOICE_IDS) {
            TextView chip = makeButton(DubService.voiceLabelFor(voiceId), BTN_BG, MUTED);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectVoice(voiceId);
                }
            });
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.rightMargin = dp(6);
            voiceRow.addView(chip, vlp);
            voiceButtons.put(voiceId, chip);
        }
        HorizontalScrollView voiceScroll = new HorizontalScrollView(this);
        voiceScroll.setHorizontalScrollBarEnabled(false);
        voiceScroll.addView(voiceRow);
        voiceCard.addView(voiceScroll, matchParams(10));

        TextView rateLabel = tv("Tốc độ đọc", 12f, MUTED, false);
        voiceCard.addView(rateLabel, matchParams(12));
        LinearLayout rateRow = row();
        btnRate10 = makeButton("1.0x", BTN_BG, MUTED);
        btnRate11 = makeButton("1.1x", BTN_BG, MUTED);
        btnRate125 = makeButton("1.25x", BTN_BG, MUTED);
        View.OnClickListener rateClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (v == btnRate10) selectRate(1.0);
                else if (v == btnRate11) selectRate(1.1);
                else selectRate(1.25);
            }
        };
        btnRate10.setOnClickListener(rateClick);
        btnRate11.setOnClickListener(rateClick);
        btnRate125.setOnClickListener(rateClick);
        LinearLayout.LayoutParams r1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r1.rightMargin = dp(4);
        rateRow.addView(btnRate10, r1);
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r2.leftMargin = dp(4);
        r2.rightMargin = dp(4);
        rateRow.addView(btnRate11, r2);
        LinearLayout.LayoutParams r3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r3.leftMargin = dp(4);
        rateRow.addView(btnRate125, r3);
        voiceCard.addView(rateRow, matchParams(7));

        // ------ Điều khiển ------
        LinearLayout controlCard = makeCard(root, "ĐIỀU KHIỂN");
        btnToggle = tv("Bật bong bóng lồng tiếng", 15f, Color.WHITE, true);
        btnToggle.setGravity(Gravity.CENTER);
        btnToggle.setPadding(dp(14), dp(14), dp(14), dp(14));
        btnToggle.setBackground(rounded(ACCENT, 14));
        btnToggle.setClickable(true);
        btnToggle.setFocusable(true);
        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onToggleBubble();
            }
        });
        controlCard.addView(btnToggle, matchParams(10));

        tvServiceState = tv("Bong bóng đang tắt", 12.5f, TEXT, true);
        controlCard.addView(tvServiceState, matchParams(12));
        tvServiceDetail = tv("Bấm nút trên rồi mở app video để bắt đầu.", 12f, MUTED, false);
        tvServiceDetail.setLineSpacing(dp(2), 1f);
        controlCard.addView(tvServiceDetail, matchParams(3));

        LinearLayout toolsRow = row();
        TextView btnPaste = makeButton("Dán link", BTN_BG, BTN_TEXT);
        btnPaste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPasteLinkDialog();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp.rightMargin = dp(4);
        toolsRow.addView(btnPaste, plp);
        TextView btnYt = makeButton("Mở YouTube", BTN_BG, BTN_TEXT);
        btnYt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openYouTube();
            }
        });
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ylp.leftMargin = dp(4);
        ylp.rightMargin = dp(4);
        toolsRow.addView(btnYt, ylp);
        TextView btnWeb = makeButton("Mở web", BTN_BG, BTN_TEXT);
        btnWeb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openWebUi();
            }
        });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.leftMargin = dp(4);
        toolsRow.addView(btnWeb, wlp);
        controlCard.addView(toolsRow, matchParams(12));

        TextView btnTestTone = makeButton("Nghe thử loa", BTN_BG, BTN_TEXT);
        btnTestTone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playTestTone();
            }
        });
        controlCard.addView(btnTestTone, matchParams(8));
        TextView testHint = tv("Bấm “Nghe thử loa”: nếu nghe 2 tiếng bíp mà vẫn không nghe giọng Việt khi xem video thì lỗi nằm ở đồng bộ/tải audio, không phải loa.", 12f, MUTED, false);
        testHint.setLineSpacing(dp(2), 1f);
        controlCard.addView(testHint, matchParams(4));

        // ------ Hướng dẫn ------
        LinearLayout helpCard = makeCard(root, "CÁCH DÙNG");
        TextView help = tv(
                "1. Bật đủ 3 quyền ở trên rồi bấm “Bật bong bóng lồng tiếng”.\n"
                        + "2. Mở YouTube, TikTok, Facebook… và phát video bất kỳ. Bong bóng tự nhận video, phát hiện ngôn ngữ, dịch và đọc tiếng Việt khớp với video.\n"
                        + "3. Chạm bong bóng để xem tiến độ, đổi giọng nam/nữ hoặc dừng; kéo để di chuyển.\n"
                        + "4. Nếu không tự nhận ra video: bấm Chia sẻ → chọn “Lồng tiếng video”, hoặc bấm “Dán link” ở đây (mọi link yt-dlp hỗ trợ).\n"
                        + "5. Muốn tải MP3/SRT hoặc tải file lên: bấm “Mở web”. Không cần API key: server tự dùng Google Translate miễn phí và Whisper cục bộ khi thiếu key.",
                12f, MUTED, false);
        help.setLineSpacing(dp(3), 1f);
        helpCard.addView(help, matchParams(8));

        setContentView(scroll);
        updateVoiceRateStyles();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
        refreshDynamic();
        if (!consumeOpenPaste(intent) && pendingForcedUrl != null) {
            promptedFor = "";
            tryAutoStartPending();
        }
    }

    /** Mở app từ bảng nổi (nút "Mở app") thì bật luôn hộp thoại dán link. */
    private boolean consumeOpenPaste(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_OPEN_PASTE, false)) return false;
        intent.removeExtra(EXTRA_OPEN_PASTE);
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed) showPasteLinkDialog();
            }
        });
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDynamic();
        uiHandler.removeCallbacks(tickRunnable);
        uiHandler.postDelayed(tickRunnable, 600);
        tryAutoStartPending();
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(tickRunnable);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        uiHandler.removeCallbacksAndMessages(null);
        if (testPlayer != null) {
            try { testPlayer.release(); } catch (Exception ignored) { }
            testPlayer = null;
        }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            refreshDynamic();
            if (grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                promptedFor = "";
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        tryAutoStartPending();
                    }
                });
            }
        }
    }

    // ------------------------- Nhận link chia sẻ / bắt đầu bong bóng -------------------------

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String candidate = null;
        if (Intent.ACTION_SEND.equals(action)) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text == null || text.trim().isEmpty()) text = intent.getStringExtra(Intent.EXTRA_SUBJECT);
            candidate = extractVideoUrl(text);
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            candidate = extractVideoUrl(intent.getData().toString());
        }
        if (candidate != null) {
            pendingForcedUrl = candidate;
            pendingStart = false;
            promptedFor = "";
        }
    }

    /** Nhận mọi link video http(s): YouTube, TikTok, Facebook, Dailymotion… (yt-dlp hỗ trợ). */
    private String extractVideoUrl(String text) {
        if (text == null) return null;
        Pattern pattern = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            pattern = Pattern.compile("(?:www\\.|m\\.)?(?:[a-z0-9-]+\\.)+[a-z]{2,}/[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
            matcher = pattern.matcher(text);
            if (!matcher.find()) return null;
        }
        String url = matcher.group();
        while (url.length() > 0 && ".,;)]}\"'".indexOf(url.charAt(url.length() - 1)) >= 0) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.toLowerCase().startsWith("http")) url = "https://" + url;
        return DubService.normalizeServerUrl(url);
    }

    private void tryAutoStartPending() {
        if (pendingForcedUrl == null && !pendingStart) return;
        if (serverUrl.isEmpty()) {
            if (!"server".equals(promptedFor)) {
                promptedFor = "server";
                showServerDialog();
            }
            return;
        }
        if (!DubService.hasOverlayAccess(this)) {
            if (!"overlay".equals(promptedFor)) {
                promptedFor = "overlay";
                Toast.makeText(this, "Hãy bật quyền “Hiển thị trên ứng dụng khác” cho Lồng tiếng video.", Toast.LENGTH_LONG).show();
                openOverlaySettings();
            }
            return;
        }
        if (!DubService.hasNotificationAccess(this)) {
            if (!"listener".equals(promptedFor)) {
                promptedFor = "listener";
                Toast.makeText(this, "Hãy bật quyền Truy cập thông báo cho Lồng tiếng video.", Toast.LENGTH_LONG).show();
                openListenerSettings();
            }
            return;
        }
        String url = pendingForcedUrl;
        boolean moveBack = url != null;
        pendingForcedUrl = null;
        pendingStart = false;
        promptedFor = "";
        startBubble(url, moveBack);
    }

    private void startBubble(String forcedUrl, boolean moveBack) {
        Intent intent = new Intent(this, DubService.class).setAction(DubService.ACTION_START);
        if (forcedUrl != null && !forcedUrl.isEmpty()) {
            intent.putExtra(DubService.EXTRA_URL, forcedUrl);
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Không khởi động được dịch vụ nền. Hãy thử lại.", Toast.LENGTH_LONG).show();
            return;
        }
        if (moveBack) {
            moveTaskToBack(true);
        } else {
            Toast.makeText(this, "Đã bật bong bóng. Mở app video và phát video nhé!", Toast.LENGTH_LONG).show();
        }
        uiHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshDynamic();
            }
        }, 450);
    }

    private void onToggleBubble() {
        if (DubService.isRunning()) {
            pendingStart = false;
            pendingForcedUrl = null;
            promptedFor = "";
            try {
                startService(new Intent(this, DubService.class).setAction(DubService.ACTION_STOP));
            } catch (Exception ignored) {
            }
            Toast.makeText(this, "Đã tắt bong bóng.", Toast.LENGTH_SHORT).show();
            uiHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refreshDynamic();
                }
            }, 350);
            return;
        }
        pendingForcedUrl = null;
        pendingStart = true;
        promptedFor = "";
        tryAutoStartPending();
    }

    private void showPasteLinkDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(4));
        TextView hint = tv("Dán link video bất kỳ: YouTube, TikTok, Facebook, Dailymotion… Bong bóng sẽ tự lồng tiếng cho video đó.",
                13f, MUTED, false);
        hint.setLineSpacing(dp(3), 1f);
        box.addView(hint);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://www.youtube.com/watch?v=... hoặc https://www.tiktok.com/@.../video/...");
        input.setSingleLine(true);
        input.setTextColor(TEXT);
        input.setHintTextColor(0xFF8A8D91);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ip.topMargin = dp(12);
        box.addView(input, ip);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Dán link video");
        builder.setView(box);
        builder.setPositiveButton("Bắt đầu", null);
        builder.setNegativeButton("Huỷ", null);
        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String url = extractVideoUrl(input.getText().toString());
                        if (url == null) {
                            input.setError("Link video không hợp lệ. Ví dụ: https://youtu.be/...");
                            return;
                        }
                        dialog.dismiss();
                        pendingForcedUrl = url;
                        pendingStart = false;
                        promptedFor = "";
                        tryAutoStartPending();
                    }
                });
                input.requestFocus();
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    // ------------------------- Mở cài đặt / ứng dụng khác -------------------------

    private void openOverlaySettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {
            }
        }
    }

    private void openListenerSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {
            }
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private void openYouTube() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("com.google.android.youtube");
        if (launch == null) {
            launch = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"));
        }
        try {
            startActivity(launch);
        } catch (Exception e) {
            Toast.makeText(this, "Không mở được YouTube trên máy này.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openWebUi() {
        if (serverUrl.isEmpty()) {
            showServerDialog();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(serverUrl + "/")));
        } catch (Exception e) {
            Toast.makeText(this, "Không mở được trình duyệt.", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------- Nghe thử loa -------------------------

    /** Phát 2 tiếng bíp bằng đúng đường phát của giọng Việt (MediaPlayer + USAGE_MEDIA/SPEECH). */
    private void playTestTone() {
        try {
            if (testPlayer != null) {
                try { testPlayer.release(); } catch (Exception ignored) { }
                testPlayer = null;
            }
            File wav = new File(getCacheDir(), "test-tone.wav");
            writeTestToneWav(wav);
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(wav.getAbsolutePath());
            mp.prepare();
            mp.setVolume(1.0f, 1.0f);
            final MediaPlayer created = mp;
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mediaPlayer) {
                    if (testPlayer == created) testPlayer = null;
                    try { created.release(); } catch (Exception ignored) { }
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                    if (testPlayer == created) testPlayer = null;
                    try { created.release(); } catch (Exception ignored) { }
                    return true;
                }
            });
            testPlayer = mp;
            mp.start();
            Toast.makeText(this, "Đang phát tiếng bíp kiểm tra loa…", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Không phát được tiếng kiểm tra: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void writeTestToneWav(File out) throws Exception {
        final int sampleRate = 22050;
        final int seconds = 2;
        final int totalSamples = sampleRate * seconds;
        byte[] data = new byte[totalSamples * 2];
        for (int i = 0; i < totalSamples; i++) {
            double t = i / (double) sampleRate;
            double amp = 0;
            double freq = 0;
            if (t < 0.5) { freq = 880; }
            else if (t >= 0.8 && t < 1.3) { freq = 1320; }
            if (freq > 0) {
                double edge = Math.min(1.0, Math.min(t, Math.abs(t - (freq < 1000 ? 0.5 : 1.3))) * 40.0 + 0.1);
                amp = 0.7 * Math.min(1.0, edge) * Math.sin(2 * Math.PI * freq * t);
            }
            int v = (int) Math.round(amp * 32767);
            data[i * 2] = (byte) (v & 0xFF);
            data[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
        }
        File parent = out.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(new byte[]{'R', 'I', 'F', 'F'});
            fos.write(intLE(36 + data.length));
            fos.write(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
            fos.write(intLE(16));
            fos.write(shortLE(1));
            fos.write(shortLE(1));
            fos.write(intLE(sampleRate));
            fos.write(intLE(sampleRate * 2));
            fos.write(shortLE(2));
            fos.write(shortLE(16));
            fos.write(new byte[]{'d', 'a', 't', 'a'});
            fos.write(intLE(data.length));
            fos.write(data);
        }
    }

    private static byte[] intLE(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static byte[] shortLE(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8)};
    }

    // ------------------------- Máy chủ -------------------------

    private static String describeHealth(DubApi.Health health) {
        boolean translateOk = health.translateConfigured;
        boolean sttOk = health.sttConfigured;
        if (translateOk && sttOk) {
            String translateName = "google-free".equals(health.translateProvider)
                    ? "Google Translate miễn phí" : "Gemini";
            String sttName = "local-whisper".equals(health.sttProvider)
                    ? "Whisper cục bộ" : "Groq";
            return "Đã kết nối • sẵn sàng (" + translateName + " + " + sttName + ")";
        }
        if (!translateOk && !sttOk) {
            return "Đã kết nối • chưa cấu hình dịch và nhận dạng audio";
        }
        if (!translateOk) {
            return "Đã kết nối • chưa cấu hình dịch";
        }
        return "Đã kết nối • chưa có Whisper cục bộ/GROQ_API_KEY (chỉ cần khi video không có phụ đề)";
    }

    private void notifyServerChanged() {
        try {
            startService(new Intent(this, DubService.class)
                    .setAction(DubService.ACTION_SERVER_CHANGED));
        } catch (Exception ignored) {
        }
    }

    private void checkServer() {
        if (serverUrl.isEmpty()) {
            serverCheckState = "Chưa cấu hình";
            serverCheckOk = false;
            checkingServer = false;
            updateServerViews();
            return;
        }
        final String target = serverUrl;
        final int seq = ++healthCheckSeq;
        checkingServer = true;
        serverCheckState = "Đang kiểm tra kết nối…";
        serverCheckOk = false;
        updateServerViews();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String state;
                boolean ok = false;
                String fallback = "";
                try {
                    DubApi.Health health = new DubApi(target).health();
                    ok = health.ok;
                    state = ok ? describeHealth(health) : "Máy chủ báo lỗi.";
                } catch (Exception e) {
                    state = e.getMessage() != null ? e.getMessage() : "Không kết nối được máy chủ.";
                }
                // Link tunnel công khai (localhost.run...) hay xoay vòng/hết hạn; nếu server
                // đang chạy ngay trên điện thoại thì tự chuyển về 127.0.0.1:3000.
                if (!ok && !DubService.DEFAULT_SERVER_URL.equals(target)) {
                    try {
                        DubApi.Health local = new DubApi(DubService.DEFAULT_SERVER_URL).health();
                        if (local.ok) {
                            ok = true;
                            fallback = DubService.DEFAULT_SERVER_URL;
                            state = describeHealth(local) + " • tự chuyển sang server trên máy";
                        }
                    } catch (Exception ignored) {
                    }
                }
                final String finalState = state;
                final boolean finalOk = ok;
                final String finalFallback = fallback;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || seq != healthCheckSeq) return;
                        checkingServer = false;
                        serverCheckOk = finalOk;
                        serverCheckState = finalState;
                        if (!finalFallback.isEmpty() && !finalFallback.equals(serverUrl)) {
                            serverUrl = finalFallback;
                            prefs.edit().putString(DubService.KEY_SERVER, serverUrl).apply();
                            if (DubService.isRunning()) notifyServerChanged();
                        }
                        updateServerViews();
                        refreshDynamic();
                    }
                });
            }
        }, "dub-health").start();
    }

    private void updateServerViews() {
        if (tvServer == null) return;
        tvServer.setText(serverUrl.isEmpty() ? "Chưa cấu hình" : serverUrl);
        tvServerCheck.setText(serverCheckState);
        if (serverCheckOk) {
            tvServerCheck.setTextColor(OK_GREEN);
        } else if (checkingServer) {
            tvServerCheck.setTextColor(MUTED);
        } else if (serverUrl.isEmpty()) {
            tvServerCheck.setTextColor(WARN_AMBER);
        } else {
            tvServerCheck.setTextColor(ERR_RED);
        }
    }

    private void showServerDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(4));
        TextView hint = tv("Nhập địa chỉ server youtube-dub.\nNếu server chạy ngay trên điện thoại (Termux), dùng http://127.0.0.1:3000 cho ổn định — link tunnel công khai miễn phí thường xoay vòng/hết hạn.",
                13f, MUTED, false);
        hint.setLineSpacing(dp(3), 1f);
        box.addView(hint);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("http://192.168.1.10:3000");
        input.setSingleLine(true);
        input.setTextColor(TEXT);
        input.setHintTextColor(0xFF8A8D91);
        if (!serverUrl.isEmpty()) input.setText(serverUrl);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ip.topMargin = dp(12);
        box.addView(input, ip);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(serverUrl.isEmpty() ? "Kết nối máy chủ" : "Đổi máy chủ");
        builder.setView(box);
        builder.setPositiveButton("Lưu", null);
        builder.setNegativeButton("Đóng", null);
        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String normalized = DubService.normalizeServerUrl(input.getText().toString());
                        if (normalized == null) {
                            input.setError("Địa chỉ không hợp lệ. Ví dụ: http://192.168.1.10:3000");
                            return;
                        }
                        boolean changed = !normalized.equals(serverUrl);
                        serverUrl = normalized;
                        prefs.edit().putString(DubService.KEY_SERVER, serverUrl).apply();
                        if (changed && DubService.isRunning()) {
                            notifyServerChanged();
                        }
                        if (changed) checkServer();
                        else updateServerViews();
                        refreshDynamic();
                        dialog.dismiss();
                        promptedFor = "";
                        tryAutoStartPending();
                    }
                });
                input.requestFocus();
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    // ------------------------- Giọng đọc / trạng thái -------------------------

    private void selectVoice(String newVoice) {
        String v = DubService.normalizeVoice(newVoice);
        if (v.equals(voice)) {
            refreshDynamic();
            return;
        }
        voice = v;
        prefs.edit().putString(DubService.KEY_VOICE, voice).apply();
        applyVoiceToService();
        refreshDynamic();
    }

    private void selectRate(double newRate) {
        double r = DubService.normalizeRate(newRate);
        if (Math.abs(r - rate) < 0.001) {
            refreshDynamic();
            return;
        }
        rate = r;
        prefs.edit().putFloat(DubService.KEY_RATE, (float) rate).apply();
        applyVoiceToService();
        refreshDynamic();
    }

    private void applyVoiceToService() {
        if (!DubService.isRunning()) return;
        try {
            Intent intent = new Intent(this, DubService.class).setAction(DubService.ACTION_VOICE);
            intent.putExtra(DubService.EXTRA_VOICE, voice);
            intent.putExtra(DubService.EXTRA_RATE, (float) rate);
            startService(intent);
        } catch (Exception ignored) {
        }
    }

    private void styleChoice(TextView button, boolean selected) {
        if (button == null) return;
        if (selected) {
            button.setBackground(rounded(ACCENT, 10));
            button.setTextColor(Color.WHITE);
        } else {
            button.setBackground(rounded(BTN_BG, 10));
            button.setTextColor(BTN_TEXT);
        }
    }

    private void updateVoiceRateStyles() {
        for (Map.Entry<String, TextView> entry : voiceButtons.entrySet()) {
            styleChoice(entry.getValue(), entry.getKey().equals(voice));
        }
        styleChoice(btnRate10, Math.abs(rate - 1.0) < 0.001);
        styleChoice(btnRate11, Math.abs(rate - 1.1) < 0.001);
        styleChoice(btnRate125, Math.abs(rate - 1.25) < 0.001);
    }

    private void setPermissionState(TextView stateView, TextView button, boolean on, String onLabel) {
        if (stateView == null) return;
        stateView.setText(on ? "Đã bật" : "Chưa bật");
        stateView.setTextColor(on ? OK_GREEN : WARN_AMBER);
        if (button != null) button.setText(on ? onLabel : "Bật");
    }

    private void refreshDynamic() {
        if (destroyed) return;
        updateServerViews();

        boolean overlay = DubService.hasOverlayAccess(this);
        boolean listener = DubService.hasNotificationAccess(this);
        boolean notif = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        setPermissionState(tvOverlayState, btnOverlay, overlay, "Mở cài đặt");
        setPermissionState(tvListenerState, btnListener, listener, "Mở cài đặt");
        if (Build.VERSION.SDK_INT >= 33) {
            setPermissionState(tvNotifState, btnNotif, notif, "Đã bật");
        }
        updateVoiceRateStyles();

        if (DubService.isRunning()) {
            String title = prefs.getString(DubService.KEY_SERVICE_TITLE, "");
            String status = prefs.getString(DubService.KEY_SERVICE_STATUS, "");
            btnToggle.setText("Tắt bong bóng");
            btnToggle.setBackground(rounded(0xFFFFEBEC, 14));
            btnToggle.setTextColor(0xFFD93025);
            tvServiceState.setText(title.isEmpty() ? "Bong bóng đang bật" : "Bong bóng đang bật • " + title);
            tvServiceDetail.setText(status.isEmpty() ? "Đang chờ video…" : status);
        } else {
            btnToggle.setText("Bật bong bóng lồng tiếng");
            btnToggle.setBackground(rounded(ACCENT, 14));
            btnToggle.setTextColor(Color.WHITE);
            tvServiceState.setText("Bong bóng đang tắt");
            tvServiceDetail.setText("Bấm nút trên rồi mở app video để bắt đầu.");
        }
    }
}
