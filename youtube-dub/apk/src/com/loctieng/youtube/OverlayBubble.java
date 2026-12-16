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
        void onStopRequested();
    }

    public static final int COLOR_GREEN = 0xFF16A34A;
    public static final int COLOR_BLUE = 0xFF2563EB;
    public static final int COLOR_AMBER = 0xFFD97706;
    public static final int COLOR_RED = 0xFFDC2626;
    public static final int COLOR_SLATE = 0xFF475569;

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
    private TextView femaleBtn;
    private TextView maleBtn;
    private TextView retryBtn;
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
        button.setPadding(dp(6), dp(8), dp(6), dp(8));
        button.setTextColor(0xFFE2E8F0);
        button.setBackground(rounded(0xFF1E293B, 9));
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
        panelView.setBackground(rounded(0xF20F172A, 16));
        panelView.setPadding(dp(14), dp(12), dp(14), dp(12));
        panelView.setElevation(dp(8));
        panelView.setVisibility(View.GONE);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(dp(PANEL_WIDTH_DP), LinearLayout.LayoutParams.WRAP_CONTENT);
        panelParams.topMargin = dp(8);
        root.addView(panelView, panelParams);

        titleView = new TextView(context);
        titleView.setTextColor(0xFFF8FAFC);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        panelView.addView(titleView);

        statusView = new TextView(context);
        statusView.setTextColor(0xFFCBD5E1);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statusView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(5);
        panelView.addView(statusView, statusParams);

        metaView = new TextView(context);
        metaView.setTextColor(0xFF94A3B8);
        metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        metaParams.topMargin = dp(4);
        panelView.addView(metaView, metaParams);

        LinearLayout voiceRow = new LinearLayout(context);
        voiceRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams voiceRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        voiceRowParams.topMargin = dp(10);
        panelView.addView(voiceRow, voiceRowParams);

        femaleBtn = makePanelButton("Giọng nữ");
        femaleBtn.setOnClickListener(v -> {
            if (listener != null) listener.onVoiceSelected("female");
        });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        fp.rightMargin = dp(4);
        voiceRow.addView(femaleBtn, fp);

        maleBtn = makePanelButton("Giọng nam");
        maleBtn.setOnClickListener(v -> {
            if (listener != null) listener.onVoiceSelected("male");
        });
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        mp.leftMargin = dp(4);
        voiceRow.addView(maleBtn, mp);

        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actionRowParams.topMargin = dp(7);
        panelView.addView(actionRow, actionRowParams);

        retryBtn = makePanelButton("Thử lại");
        retryBtn.setOnClickListener(v -> {
            if (listener != null) listener.onRetryRequested();
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        rp.rightMargin = dp(4);
        actionRow.addView(retryBtn, rp);

        stopBtn = makePanelButton("Dừng bong bóng");
        stopBtn.setTextColor(0xFFFEE2E2);
        stopBtn.setBackground(rounded(0xFF7F1D1D, 9));
        stopBtn.setOnClickListener(v -> {
            if (listener != null) listener.onStopRequested();
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sp.leftMargin = dp(4);
        actionRow.addView(stopBtn, sp);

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
        currentVoice = "male".equals(voice) ? "male" : "female";
        currentShowRetry = showRetry;

        if (titleView == null) return;
        titleView.setText(currentTitle);
        statusView.setText(currentStatus);
        metaView.setText(currentMeta);
        metaView.setVisibility(currentMeta.isEmpty() ? View.GONE : View.VISIBLE);
        styleVoiceButton(femaleBtn, "female".equals(currentVoice));
        styleVoiceButton(maleBtn, "male".equals(currentVoice));
        retryBtn.setVisibility(currentShowRetry ? View.VISIBLE : View.GONE);
        if (currentShowRetry) {
            LinearLayout.LayoutParams rp = (LinearLayout.LayoutParams) retryBtn.getLayoutParams();
            rp.leftMargin = 0;
            rp.rightMargin = dp(4);
            rp.weight = 1f;
            retryBtn.setLayoutParams(rp);
            LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) stopBtn.getLayoutParams();
            sp.leftMargin = dp(4);
            sp.weight = 1f;
            stopBtn.setLayoutParams(sp);
        } else {
            LinearLayout.LayoutParams rp = (LinearLayout.LayoutParams) retryBtn.getLayoutParams();
            rp.leftMargin = 0;
            rp.rightMargin = 0;
            retryBtn.setLayoutParams(rp);
            LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) stopBtn.getLayoutParams();
            sp.leftMargin = 0;
            sp.weight = 1f;
            stopBtn.setLayoutParams(sp);
        }
    }

    private void styleVoiceButton(TextView button, boolean selected) {
        if (button == null) return;
        if (selected) {
            button.setBackground(rounded(0xFF6D8BFF, 9));
            button.setTextColor(Color.WHITE);
        } else {
            button.setBackground(rounded(0xFF1E293B, 9));
            button.setTextColor(0xFFCBD5E1);
        }
    }
}
