package com.loctieng.youtube;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final String PREFS = "dub_app";
    private static final String KEY_SERVER = "server_url";
    private static final int REQ_FILE = 1001;
    private static final int REQ_STORAGE = 1002;

    private WebView webView;
    private TextView barSubtitle;
    private View errorView;
    private TextView errorText;
    private String serverUrl = "";
    private boolean pageError = false;
    private ValueCallback<Uri[]> filePathCallback;

    private boolean pendingDownload = false;
    private String pendingUrl, pendingUa, pendingDisposition, pendingMime, pendingFallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(0xFF0C0F17);
        getWindow().setNavigationBarColor(0xFF0B0D12);

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(0xFF0B0D12);

        // Thanh trên cùng: tên app + địa chỉ máy chủ + nút đổi máy chủ
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF121621);
        bar.setPadding(dp(14), dp(8), dp(10), dp(8));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView title = new TextView(this);
        title.setText("Lồng tiếng YouTube");
        title.setTextColor(0xFFEEF1F6);
        title.setTextSize(15f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(title);
        barSubtitle = new TextView(this);
        barSubtitle.setTextColor(0xFF9AA4B2);
        barSubtitle.setTextSize(11f);
        barSubtitle.setSingleLine(true);
        barSubtitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titles.addView(barSubtitle);
        bar.addView(titles);

        TextView changeBtn = makeButton("Đổi máy chủ", 0xFF1E2638, 0xFFC7D2FE);
        changeBtn.setTextSize(12f);
        changeBtn.setOnClickListener(v -> showServerDialog(false));
        bar.addView(changeBtn);
        shell.addView(bar);

        // WebView + màn hình lỗi phủ lên trên
        FrameLayout content = new FrameLayout(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        webView = new WebView(this);
        webView.setBackgroundColor(0xFF0B0D12);
        content.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        errorView = buildErrorView();
        errorView.setVisibility(View.GONE);
        content.addView(errorView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        shell.addView(content);
        setContentView(shell);

        configureWebView();

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        serverUrl = prefs.getString(KEY_SERVER, "");
        if (TextUtils.isEmpty(serverUrl)) {
            showServerDialog(true);
        } else {
            updateBarSubtitle();
            loadServer(serverUrl);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView makeButton(String label, int bgColor, int textColor) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextColor(textColor);
        button.setTextSize(13f);
        button.setTypeface(null, android.graphics.Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(14), dp(9), dp(14), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(10));
        button.setBackground(bg);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private View buildErrorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF0B0D12);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));

        TextView icon = new TextView(this);
        icon.setText("⚠️");
        icon.setTextSize(42f);
        icon.setGravity(Gravity.CENTER);
        box.addView(icon);

        errorText = new TextView(this);
        errorText.setTextColor(0xFFFEE2E2);
        errorText.setTextSize(15f);
        errorText.setGravity(Gravity.CENTER);
        errorText.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(12);
        box.addView(errorText, tp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = dp(20);
        box.addView(actions, ap);

        TextView retry = makeButton("Thử lại", 0xFF6D8BFF, Color.WHITE);
        retry.setOnClickListener(v -> {
            hideError();
            if (!TextUtils.isEmpty(serverUrl)) {
                pageError = false;
                webView.loadUrl(serverUrl + "/");
            } else {
                showServerDialog(true);
            }
        });
        actions.addView(retry);

        TextView change = makeButton("Đổi máy chủ", 0xFF1E2638, 0xFFC7D2FE);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = dp(10);
        actions.addView(change, cp);
        change.setOnClickListener(v -> showServerDialog(false));
        return box;
    }

    private void showError(String message) {
        errorText.setText(message);
        errorView.setVisibility(View.VISIBLE);
        webView.setVisibility(View.INVISIBLE);
    }

    private void hideError() {
        errorView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
    }

    private void configureWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        // Bỏ dấu hiệu "wv"/"Version/4.0" để YouTube IFrame nhận trình phát ổn định hơn.
        String ua = s.getUserAgentString();
        if (ua != null) {
            String clean = ua.replace("; wv", "")
                    .replaceAll("Version/\\d+(?:\\.\\d+)*\\s*", "")
                    .replaceAll("\\s{2,}", " ");
            if (!clean.equals(ua)) s.setUserAgentString(clean);
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new DubWebViewClient());
        webView.setWebChromeClient(new DubChromeClient());

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                String fallback = guessFallbackName(url, mimetype);
                String name;
                if (!TextUtils.isEmpty(contentDisposition)) {
                    name = URLUtil.guessFileName(url, contentDisposition, mimetype);
                } else {
                    name = fallback;
                }
                if (TextUtils.isEmpty(name)) name = fallback;
                enqueueDownload(url, userAgent, name);
            }
        });
    }

    private String guessFallbackName(String url, String mime) {
        Uri uri = Uri.parse(url);
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (path.endsWith(".srt")) return "phu-de-tieng-viet.srt";
        if (mime != null && mime.contains("mpeg")) return "long-tieng.mp3";
        if (mime != null && mime.startsWith("video/")) return "video.mp4";
        return "long-tieng.mp3";
    }

    private void enqueueDownload(String url, String userAgent, String filename) {
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = true;
            pendingUrl = url;
            pendingUa = userAgent;
            pendingFallback = filename;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        startDownload(url, userAgent, filename);
    }

    private void startDownload(String url, String userAgent, String filename) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            if (!TextUtils.isEmpty(userAgent)) {
                try {
                    req.addRequestHeader("User-Agent", userAgent);
                } catch (Exception ignored) {
                }
            }
            req.setTitle(filename);
            req.setDescription("Đang tải từ Lồng tiếng YouTube");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
            dm.enqueue(req);
            Toast.makeText(this, "Đang tải về thư mục Downloads: " + filename, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {
                Toast.makeText(this, "Không tải được file. Hãy mở trang bằng trình duyệt để tải.", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_STORAGE || !pendingDownload) return;
        pendingDownload = false;
        String url = pendingUrl, ua = pendingUa, name = pendingFallback;
        pendingUrl = pendingUa = pendingFallback = null;
        startDownload(url, ua, name);
    }

    private String normalizeServer(String raw) {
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
            if (TextUtils.isEmpty(uri.getHost())) return null;
            return scheme + "://" + value.substring(uri.getScheme().length() + 3);
        } catch (Exception e) {
            return null;
        }
    }

    private void showServerDialog(boolean firstRun) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(4));

        TextView hint = new TextView(this);
        hint.setText("Nhập địa chỉ server đang chạy youtube-dub.\nVí dụ: http://192.168.1.10:3000 hoặc https://loctieng.example.com\nNếu server chạy ngay trên điện thoại (Termux): http://127.0.0.1:3000");
        hint.setTextColor(0xFF9AA4B2);
        hint.setTextSize(13f);
        hint.setLineSpacing(dp(3), 1f);
        box.addView(hint);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("http://192.168.1.10:3000");
        input.setSingleLine(true);
        input.setTextColor(0xFFEEF1F6);
        input.setHintTextColor(0xFF6F7A8B);
        if (!TextUtils.isEmpty(serverUrl)) input.setText(serverUrl);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ip.topMargin = dp(12);
        box.addView(input, ip);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(firstRun ? "Kết nối máy chủ" : "Đổi máy chủ");
        builder.setView(box);
        builder.setPositiveButton("Lưu", null);
        builder.setNegativeButton(firstRun ? "Thoát" : "Huỷ", (d, w) -> {
            if (firstRun) finish();
        });
        final AlertDialog dialog = builder.create();
        dialog.setCancelable(!firstRun);
        dialog.setCanceledOnTouchOutside(!firstRun);
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String normalized = normalizeServer(input.getText().toString());
                if (normalized == null) {
                    input.setError("Địa chỉ không hợp lệ. Ví dụ: http://192.168.1.10:3000");
                    return;
                }
                serverUrl = normalized;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_SERVER, serverUrl).apply();
                updateBarSubtitle();
                hideError();
                webView.clearHistory();
                loadServer(serverUrl);
                dialog.dismiss();
            });
            input.requestFocus();
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        dialog.show();
    }

    private void updateBarSubtitle() {
        if (barSubtitle != null) {
            barSubtitle.setText(serverUrl.replaceFirst("(?i)^https?://", ""));
        }
    }

    private void loadServer(String url) {
        pageError = false;
        webView.loadUrl(url + "/");
    }

    private class DubChromeClient extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(null);
            }
            filePathCallback = callback;
            try {
                Intent intent = params.createIntent();
                startActivityForResult(intent, REQ_FILE);
                return true;
            } catch (Exception e) {
                filePathCallback = null;
                callback.onReceiveValue(null);
                Toast.makeText(MainActivity.this, "Không mở được trình chọn file trên máy này.", Toast.LENGTH_LONG).show();
                return false;
            }
        }
    }

    private class DubWebViewClient extends WebViewClient {
        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            pageError = false;
            hideError();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            if (!pageError) hideError();
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (scheme.equals("http") || scheme.equals("https")) {
                String path = uri.getPath() == null ? "" : uri.getPath();
                boolean isFullAudio = path.endsWith("/audio") && !path.contains("/chunks/");
                boolean isSrt = path.endsWith("/subtitles.srt");
                if (isFullAudio || isSrt) {
                    String ua = view.getSettings().getUserAgentString();
                    enqueueDownload(uri.toString(), ua, isSrt ? "phu-de-tieng-viet.srt" : "long-tieng.mp3");
                    return true;
                }
                return false;
            }
            if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript")) {
                return false;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception ignored) {
            }
            return true;
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (!request.isForMainFrame()) return;
            pageError = true;
            int code = error.getErrorCode();
            String message;
            if (code == ERROR_HOST_LOOKUP) {
                message = "Không tìm thấy máy chủ. Kiểm tra lại địa chỉ và kết nối mạng nhé.";
            } else if (code == ERROR_CONNECT) {
                message = "Không kết nối được tới máy chủ. Hãy chắc chắn server youtube-dub đang chạy và cùng mạng Wi-Fi (hoặc dùng https công khai).";
            } else if (code == ERROR_TIMEOUT) {
                message = "Máy chủ phản hồi quá lâu. Bấm Thử lại sau ít giây nhé.";
            } else if (code == ERROR_FAILED_SSL_HANDSHAKE) {
                message = "Không bắt tay được SSL với máy chủ. Kiểm tra chứng chỉ https hoặc thử địa chỉ http.";
            } else {
                message = "Không tải được trang. Kiểm tra kết nối mạng và địa chỉ máy chủ.";
            }
            showError(message + "\n\nChi tiết: " + error.getDescription());
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
            if (!request.isForMainFrame()) return;
            int status = errorResponse.getStatusCode();
            if (status >= 400) {
                pageError = true;
                showError("Máy chủ báo lỗi HTTP " + status + ". Kiểm tra địa chỉ máy chủ hoặc thử lại sau.");
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();
            pageError = true;
            showError("Không thể xác minh chứng chỉ bảo mật (SSL) của máy chủ. Hãy kiểm tra địa chỉ https hoặc dùng http nếu server chạy trong mạng nội bộ.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE) {
            if (filePathCallback != null) {
                Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
