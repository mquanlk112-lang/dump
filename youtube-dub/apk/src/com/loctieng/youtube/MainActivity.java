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
    private static final int BG = 0xFF0F1115;
    private static final int CARD = 0xFF171A21;
    private static final int TEXT = 0xFFE9EBF0;
    private static final int MUTED = 0xFF9AA1AD;
    private static final int ACCENT = 0xFF5865F2;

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
        getWindow().setStatusBarColor(0xFF0C0F17);
        getWindow().setNavigationBarColor(0xFF0B0D12);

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
        if (color == CARD) drawable.setStroke(dp(1), 0xFF262A31);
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
        card.setBackground(rounded(CARD, 16));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        parent.addView(card, matchParams(12));
        if (heading != null && !heading.isEmpty()) {
            TextView title = tv(heading, 13f, ACCENT, true);
            title.setLetterSpacing(0.03f);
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

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(root);

        TextView heading = tv("Lồng tiếng YouTube", 22f, TEXT, true);
        root.addView(heading);
        TextView sub = tv("Bong bóng AI tự dịch và đọc tiếng Việt khi bố xem YouTube", 13f, MUTED, false);
        sub.setLineSpacing(dp(2), 1f);
        root.addView(sub, matchParams(3));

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
        TextView btnServer = makeButton("Đổi máy chủ", 0xFF23262D, 0xFFE9EBF0);
        btnServer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showServerDialog();
            }
        });
        serverRow.addView(btnServer);
        TextView btnCheck = makeButton("Kiểm tra kết nối", 0xFF23262D, 0xFFE9EBF0);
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
        tvOverlayState = tv("Chưa bật", 11.5f, 0xFFF0B232, false);
        overlayTexts.addView(tvOverlayState, matchParams(2));
        overlayRow.addView(overlayTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnOverlay = makeButton("Bật", 0xFF23262D, 0xFFE9EBF0);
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
        tvListenerState = tv("Chưa bật", 11.5f, 0xFFF0B232, false);
        listenerTexts.addView(tvListenerState, matchParams(2));
        listenerRow.addView(listenerTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnListener = makeButton("Bật", 0xFF23262D, 0xFFE9EBF0);
        btnListener.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openListenerSettings();
            }
        });
        listenerRow.addView(btnListener);
        permCard.addView(listenerRow, matchParams(12));
        TextView listenerHint = tv("Trong danh sách, chọn “Lồng tiếng YouTube” rồi gạt bật.", 11.5f, MUTED, false);
        listenerHint.setLineSpacing(dp(2), 1f);
        permCard.addView(listenerHint, matchParams(5));

        notifRow = row();
        LinearLayout notifTexts = new LinearLayout(this);
        notifTexts.setOrientation(LinearLayout.VERTICAL);
        notifTexts.addView(tv("Cho phép gửi thông báo (chạy nền)", 13f, TEXT, false));
        tvNotifState = tv("Chưa bật", 11.5f, 0xFFF0B232, false);
        notifTexts.addView(tvNotifState, matchParams(2));
        notifRow.addView(notifTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnNotif = makeButton("Bật", 0xFF23262D, 0xFFE9EBF0);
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
            TextView chip = makeButton(DubService.voiceLabelFor(voiceId), 0xFF23262D, 0xFFC9CED6);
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
        btnRate10 = makeButton("1.0x", 0xFF23262D, 0xFFC9CED6);
        btnRate11 = makeButton("1.1x", 0xFF23262D, 0xFFC9CED6);
        btnRate125 = makeButton("1.25x", 0xFF23262D, 0xFFC9CED6);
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
        tvServiceDetail = tv("Bấm nút trên rồi mở YouTube để bắt đầu.", 12f, MUTED, false);
        tvServiceDetail.setLineSpacing(dp(2), 1f);
        controlCard.addView(tvServiceDetail, matchParams(3));

        LinearLayout toolsRow = row();
        TextView btnPaste = makeButton("Dán link", 0xFF23262D, 0xFFE9EBF0);
        btnPaste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPasteLinkDialog();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp.rightMargin = dp(4);
        toolsRow.addView(btnPaste, plp);
        TextView btnYt = makeButton("Mở YouTube", 0xFF23262D, 0xFFE9EBF0);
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
        TextView btnWeb = makeButton("Mở web", 0xFF23262D, 0xFFE9EBF0);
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

        TextView btnTestTone = makeButton("Nghe thử loa", 0xFF23262D, 0xFFE9EBF0);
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
                        + "2. Mở YouTube và phát video bất kỳ. Bong bóng tự nhận video, phát hiện ngôn ngữ, dịch và đọc tiếng Việt khớp với video.\n"
                        + "3. Chạm bong bóng để xem tiến độ, đổi giọng nam/nữ hoặc dừng; kéo để di chuyển.\n"
                        + "4. Nếu không tự nhận ra video: trong YouTube bấm Chia sẻ → chọn “Lồng tiếng YouTube”, hoặc bấm “Dán link” ở đây.\n"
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
        if (pendingForcedUrl != null) {
            promptedFor = "";
            tryAutoStartPending();
        }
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
            candidate = extractYoutubeUrl(text);
        } else if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            candidate = extractYoutubeUrl(intent.getData().toString());
        }
        if (candidate != null) {
            pendingForcedUrl = candidate;
            pendingStart = false;
            promptedFor = "";
        }
    }

    private String extractYoutubeUrl(String text) {
        if (text == null) return null;
        Pattern pattern = Pattern.compile(
                "(?:https?://)?(?:www\\.|m\\.)?(?:youtube\\.com|youtu\\.be)/[^\\s<>\"']+",
                Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) return null;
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
                Toast.makeText(this, "Hãy bật quyền “Hiển thị trên ứng dụng khác” cho Lồng tiếng YouTube.", Toast.LENGTH_LONG).show();
                openOverlaySettings();
            }
            return;
        }
        if (!DubService.hasNotificationAccess(this)) {
            if (!"listener".equals(promptedFor)) {
                promptedFor = "listener";
                Toast.makeText(this, "Hãy bật quyền Truy cập thông báo cho Lồng tiếng YouTube.", Toast.LENGTH_LONG).show();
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
            Toast.makeText(this, "Đã bật bong bóng. Mở YouTube và phát video nhé!", Toast.LENGTH_LONG).show();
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
        TextView hint = tv("Dán link video YouTube (youtube.com/watch?v=... hoặc youtu.be/...). Bong bóng sẽ tự lồng tiếng khi bố phát video đó trên YouTube.",
                13f, MUTED, false);
        hint.setLineSpacing(dp(3), 1f);
        box.addView(hint);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://www.youtube.com/watch?v=...");
        input.setSingleLine(true);
        input.setTextColor(TEXT);
        input.setHintTextColor(0xFF6F7A8B);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ip.topMargin = dp(12);
        box.addView(input, ip);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Dán link YouTube");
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
                        String url = extractYoutubeUrl(input.getText().toString());
                        if (url == null) {
                            input.setError("Link YouTube không hợp lệ. Ví dụ: https://youtu.be/...");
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
            tvServerCheck.setTextColor(0xFF6FD598);
        } else if (checkingServer) {
            tvServerCheck.setTextColor(MUTED);
        } else if (serverUrl.isEmpty()) {
            tvServerCheck.setTextColor(0xFFF0B232);
        } else {
            tvServerCheck.setTextColor(0xFFFCA5A5);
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
        input.setHintTextColor(0xFF6F7A8B);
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
            button.setBackground(rounded(0xFF23262D, 10));
            button.setTextColor(0xFFC9CED6);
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
        stateView.setTextColor(on ? 0xFF6FD598 : 0xFFF0B232);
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
            btnToggle.setBackground(rounded(0xFF7F1D1D, 14));
            btnToggle.setTextColor(0xFFFEE2E2);
            tvServiceState.setText(title.isEmpty() ? "Bong bóng đang bật" : "Bong bóng đang bật • " + title);
            tvServiceDetail.setText(status.isEmpty() ? "Đang chờ YouTube…" : status);
        } else {
            btnToggle.setText("Bật bong bóng lồng tiếng");
            btnToggle.setBackground(rounded(ACCENT, 14));
            btnToggle.setTextColor(Color.WHITE);
            tvServiceState.setText("Bong bóng đang tắt");
            tvServiceDetail.setText("Bấm nút trên rồi mở YouTube để bắt đầu.");
        }
    }
}
