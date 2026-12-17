package com.loctieng.youtube;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Bong bóng nổi (overlay) + bảng điều khiển nhỏ, chỉ thao tác trên main thread. */
public final class OverlayBubble {
    public interface Listener {
        void onVoiceSelected(String voice);
        void onRetryRequested();
        void onOpenAppRequested();
        void onStopRequested();
    }

    // Bảng nổi theo phong cách Meta (nền sáng, chữ đậm) + điểm nhấn xanh Discord/Meta.
    public static final int COLOR_GREEN = 0xFF31A24C;
    public static final int COLOR_BLUE = 0xFF0866FF;
    public static final int COLOR_AMBER = 0xFFE8A33D;
    public static final int COLOR_RED = 0xFFE5484D;
    public static final int COLOR_SLATE = 0xFF8A8D91;

    private static final int PANEL_BG = 0xFFFFFFFF;
    private static final int PANEL_BORDER = 0xFFD9DDE3;
    private static final int PANEL_TITLE = 0xFF1C1E21;
    private static final int PANEL_TEXT = 0xFF4B4F56;
    private static final int PANEL_MUTED = 0xFF65676B;
    private static final int BTN_LIGHT = 0xFFE4E6EB;
    private static final int BTN_LIGHT_TEXT = 0xFF1C1E21;

    private static final String PREFS = "dub_app";
    private static final String KEY_X = "bubble_x";
    private static final String KEY_Y = "bubble_y";
    private static final int PANEL_WIDTH_DP = 278;
    private static final int BUBBLE_SIZE_DP = 58;

    private final Context context;
    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private LinearLayout root;
    private TextView bubbleView;
    private LinearLayout panelView;
    private TextView titleView;
    private TextView statusView;
    private TextView metaView;
    private TextView voiceBtn;
    private TextView retryBtn;
    private TextView openAppBtn;
    private TextView stopBtn;

    private WindowManager.LayoutParams params;
    private boolean expanded = false;
    private boolean attached = false;
    private String currentTitle = "";
    private String currentStatus = "";
    private String currentMeta = "";
    private String currentVoice = "female";
    private boolean currentShowRetry = false;
    private String currentLabel = "VI";
    private int currentColor = COLOR_BLUE;

    public OverlayBubble(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        this.wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        buildViews();
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private TextView makePanelButton(String label) {
        TextView button = new TextView(context);
        button.setText(label);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        button.setTypeface(null, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(6), dp(9), dp(6), dp(9));
        button.setTextColor(BTN_LIGHT_TEXT);
        button.setBackground(rounded(BTN_LIGHT, 9));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private void buildViews() {
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        bubbleView = new TextView(context);
        bubbleView.setText(currentLabel);
        bubbleView.setTextColor(Color.WHITE);
        bubbleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        bubbleView.setTypeface(null, Typeface.BOLD);
        bubbleView.setGravity(Gravity.CENTER);
        bubbleView.setSingleLine(true);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(COLOR_BLUE);
        circle.setStroke(dp(2), 0xCCFFFFFF);
        bubbleView.setBackground(circle);
        bubbleView.setElevation(dp(6));
        LinearLayout.LayoutParams bubbleParams = new LinearLayout.LayoutParams(dp(BUBBLE_SIZE_DP), dp(BUBBLE_SIZE_DP));
        root.addView(bubbleView, bubbleParams);

        panelView = new LinearLayout(context);
        panelView.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(PANEL_BG);
        panelBg.setCornerRadius(dp(18));
        panelBg.setStroke(dp(1), PANEL_BORDER);
        panelView.setBackground(panelBg);
        panelView.setPadding(dp(16), dp(14), dp(16), dp(14));
        panelView.setElevation(dp(10));
        panelView.setVisibility(View.GONE);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(dp(PANEL_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT);
        panelParams.topMargin = dp(8);
        root.addView(panelView, panelParams);

        titleView = new TextView(context);
        titleView.setTextColor(PANEL_TITLE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        panelView.addView(titleView);

        statusView = new TextView(context);
        statusView.setTextColor(PANEL_TEXT);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statusView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(5);
        panelView.addView(statusView, statusParams);

        metaView = new TextView(context);
        metaView.setTextColor(PANEL_MUTED);
        metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaParams.topMargin = dp(4);
        panelView.addView(metaView, metaParams);

        LinearLayout voiceRow = new LinearLayout(context);
        voiceRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams voiceRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        voiceRowParams.topMargin = dp(11);
        panelView.addView(voiceRow, voiceRowParams);

        voiceBtn = makePanelButton("Đổi giọng đọc");
        voiceBtn.setTextColor(Color.WHITE);
        voiceBtn.setBackground(rounded(COLOR_BLUE, 9));
        voiceBtn.setOnClickListener(v -> {
            if (listener != null) listener.onVoiceSelected(DubService.nextVoice(currentVoice));
        });
        voiceRow.addView(voiceBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actionRowParams.topMargin = dp(8);
        panelView.addView(actionRow, actionRowParams);

        retryBtn = makePanelButton("Thử lại");
        retryBtn.setTextColor(COLOR_BLUE);
        retryBtn.setBackground(rounded(0xFFE7F3FF, 9));
        retryBtn.setOnClickListener(v -> {
            if (listener != null) listener.onRetryRequested();
        });
        actionRow.addView(retryBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        openAppBtn = makePanelButton("Mở app");
        openAppBtn.setOnClickListener(v -> {
            if (listener != null) listener.onOpenAppRequested();
        });
        actionRow.addView(openAppBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        stopBtn = makePanelButton("Dừng");
        stopBtn.setTextColor(0xFFD93025);
        stopBtn.setBackground(rounded(0xFFFFEBEC, 9));
        stopBtn.setOnClickListener(v -> {
            if (listener != null) listener.onStopRequested();
        });
        actionRow.addView(stopBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final ViewConfiguration vc = ViewConfiguration.get(context);
        final int touchSlop = vc.getScaledTouchSlop();
        bubbleView.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startX;
            private int startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (params == null) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = params.x;
                        startY = params.y;
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (!dragged && Math.hypot(dx, dy) > touchSlop) dragged = true;
                        if (dragged) {
                            int[] max = maxPosition();
                            params.x = clamp(startX + Math.round(dx), 0, max[0]);
                            params.y = clamp(startY + Math.round(dy), 0, max[1]);
                            safeUpdateLayout();
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!dragged) {
                            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                                toggleExpanded();
                            }
                        } else {
                            prefs.edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    private static int clamp(int value, int min, int max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, value));
    }

    private int[] screenSize() {
        DisplayMetrics dm = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Exception e) {
            dm = context.getResources().getDisplayMetrics();
        }
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private int[] maxPosition() {
        int[] screen = screenSize();
        int width = root != null && root.getWidth() > 0 ? root.getWidth() : dp(PANEL_WIDTH_DP);
        int height = root != null && root.getHeight() > 0 ? root.getHeight() : dp(BUBBLE_SIZE_DP + 120);
        return new int[]{Math.max(0, screen[0] - width), Math.max(0, screen[1] - height)};
    }

    private void safeUpdateLayout() {
        if (!attached || root == null || params == null) return;
        try {
            wm.updateViewLayout(root, params);
        } catch (Exception ignored) {
        }
    }

    private void clampToScreen() {
        if (!attached || params == null || root == null) return;
        int[] max = maxPosition();
        params.x = clamp(params.x, 0, max[0]);
        params.y = clamp(params.y, 0, max[1]);
        safeUpdateLayout();
    }

    public boolean isShowing() {
        return attached;
    }

    public boolean isExpanded() {
        return expanded;
    }

    public void show() {
        if (attached) return;
        int[] screen = screenSize();
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        int defX = Math.max(0, screen[0] - dp(BUBBLE_SIZE_DP + 10));
        int defY = Math.round(screen[1] * 0.28f);
        params.x = prefs.getInt(KEY_X, defX);
        params.y = prefs.getInt(KEY_Y, defY);
        try {
            wm.addView(root, params);
            attached = true;
        } catch (Exception e) {
            attached = false;
            return;
        }
        applyPanelVisibility();
        root.post(new Runnable() {
            @Override
            public void run() {
                clampToScreen();
            }
        });
    }

    public void hide() {
        if (!attached) return;
        try {
            wm.removeView(root);
        } catch (Exception ignored) {
        }
        attached = false;
        expanded = false;
        applyPanelVisibility();
    }

    private void applyPanelVisibility() {
        if (panelView != null) {
            panelView.setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
    }

    public void setExpanded(final boolean value) {
        if (expanded == value) return;
        expanded = value;
        applyPanelVisibility();
        if (expanded) {
            // Đợi layout đo lại kích thước bảng rồi kéo vào trong màn hình.
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    clampToScreen();
                }
            }, 30);
        } else {
            root.post(new Runnable() {
                @Override
                public void run() {
                    clampToScreen();
                }
            });
        }
    }

    private void toggleExpanded() {
        setExpanded(!expanded);
    }

    public void setBubble(String label, int color) {
        currentLabel = label == null ? "" : label;
        currentColor = color;
        if (bubbleView == null) return;
        bubbleView.setText(currentLabel);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(currentColor);
        circle.setStroke(dp(2), 0xCCFFFFFF);
        bubbleView.setBackground(circle);
    }

    public void setPanel(String title, String status, String meta, String voice, boolean showRetry) {
        currentTitle = title == null ? "" : title;
        currentStatus = status == null ? "" : status;
        currentMeta = meta == null ? "" : meta;
        currentVoice = DubService.normalizeVoice(voice);
        currentShowRetry = showRetry;

        if (titleView == null) return;
        titleView.setText(currentTitle);
        statusView.setText(currentStatus);
        metaView.setText(currentMeta);
        metaView.setVisibility(currentMeta.isEmpty() ? View.GONE : View.VISIBLE);
        if (voiceBtn != null) {
            voiceBtn.setText("Giọng: " + DubService.voiceLabelFor(currentVoice) + " — đổi");
        }
        retryBtn.setVisibility(currentShowRetry ? View.VISIBLE : View.GONE);
        openAppBtn.setVisibility(currentShowRetry ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams rp = (LinearLayout.LayoutParams) retryBtn.getLayoutParams();
        rp.leftMargin = 0;
        rp.rightMargin = currentShowRetry ? dp(3) : 0;
        rp.weight = currentShowRetry ? 1f : 0f;
        retryBtn.setLayoutParams(rp);
        LinearLayout.LayoutParams op = (LinearLayout.LayoutParams) openAppBtn.getLayoutParams();
        op.leftMargin = currentShowRetry ? dp(3) : 0;
        op.rightMargin = currentShowRetry ? dp(3) : 0;
        op.weight = currentShowRetry ? 1f : 0f;
        openAppBtn.setLayoutParams(op);
        LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) stopBtn.getLayoutParams();
        sp.leftMargin = currentShowRetry ? dp(3) : 0;
        sp.weight = 1f;
        stopBtn.setLayoutParams(sp);
    }

}
