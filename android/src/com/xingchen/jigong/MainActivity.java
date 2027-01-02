package com.xingchen.jigong;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.UriPermission;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/**
 * 项目记工 APK 外壳：WebView 离线运行记工页面（assets/www），
 * 记工数据保存在 WebView localStorage（覆盖安装不丢失）。
 * 页面走虚拟 HTTPS 源 https://appassets.androidplatform.net/www/…，
 * 由 shouldInterceptRequest 从 assets 提供资源；启动全程容错，
 * 加载失败/渲染进程被杀都显示可重试错误页，不白屏闪退。
 * 应用内更新：启动自动检查 + 设置里手动检查，下载新版 APK 后调起系统安装覆盖更新。
 * 更新源：版本清单 JSON 地址，默认见 DEFAULT_UPDATE_MANIFEST_URL，可在 app 内改存到偏好设置。
 * 清单格式：{"versionCode":2,"versionName":"1.1.0","releaseDate":"2026-12-31","apkUrl":"https://…/app.apk",
 *            "changelog":"【新增】…
【优化】…
【修复】…","notes":"一句话摘要"}
 */
public class MainActivity extends Activity {
    private static final String TAG = "Jigong";
    // 后续发布新版时，把版本清单放到一个稳定的 HTTPS 地址并填到这里（或在 app 内检查更新时粘贴一次）。
    private static final String DEFAULT_UPDATE_MANIFEST_URL = "";
    private static final String PREFS = "app_prefs";
    private static final String KEY_MANIFEST_URL = "update_manifest_url";
    private static final String KEY_SPLASH_ENABLED = "splash_enabled";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_BACKUP_DIR = 1002;
    private static final int REQ_BACKUP_FILE = 1003;

    // 虚拟 HTTPS 源：请求被 shouldInterceptRequest 拦截并从 assets 返回，
    // 不走真实网络。给页面一个正常 origin，module/localStorage 都可用。
    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + ASSET_HOST + "/www/index.html";
    private static final String FALLBACK_URL = "file:///android_asset/www/index.html";
    private static final int BG_COLOR = 0xFFF5F6F8;

    private FrameLayout rootLayout;
    private WebView webView;
    private LinearLayout errorLayout;
    private TextView errorText;
    private ValueCallback<Uri[]> fileCallback;
    private boolean updateChecking = false;
    // 齿轮设置（更新源输入框）打开时为 true：自动检查发现新版只提示不弹窗，
    // 绝不遮住用户正在粘贴的输入框。
    private volatile boolean updateUiOpen = false;
    // 更新下载（方案二抽屉）：原生线程下载，进度回调 JS；取消置标志并断开连接
    private volatile boolean updateCancel = false;
    private volatile HttpURLConnection updateConn = null;
    private volatile File downloadedApk = null;
    private boolean usingFallback = false;
    // 启动页全屏（v1.0.31 方案二）：启动期间内容延伸系统栏下、透明栏白图标；
    // 结束恢复深浅模式配色。开关镜像存原生，冷启动首帧即正确、关闭不闪。
    private volatile boolean splashBars = true;
    private volatile boolean darkMode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            requestWindowFeature(Window.FEATURE_NO_TITLE);
        } catch (Throwable ignored) {}
        try {
            splashBars = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean(KEY_SPLASH_ENABLED, true);
        } catch (Throwable ignored) {}
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        } catch (Throwable ignored) {}
        applyHighRefreshRate();

        try {
            rootLayout = new FrameLayout(this);
            rootLayout.setBackgroundColor(BG_COLOR);
            webView = createWebView();
            rootLayout.addView(webView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            errorLayout = buildErrorLayout();
            errorLayout.setVisibility(View.GONE);
            rootLayout.addView(errorLayout, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setContentView(rootLayout);
            hideSystemBars();
            webView.loadUrl(START_URL);
        } catch (Throwable t) {
            // 启动容错：任何原生异常都落到可重试错误页，绝不闪退。
            Log.e(TAG, "onCreate failed", t);
            showFatalError("启动失败：" + t.getClass().getSimpleName()
                    + (t.getMessage() != null ? "（" + t.getMessage() + "）" : ""));
            return;
        }

        // 启动后自动检查更新由 www JS 查 GitHub Releases 完成（有新版弹窗，失败静默）
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createWebView() {
        WebView wv = new WebView(this);
        wv.setBackgroundColor(BG_COLOR);
        wv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        // file:// 兜底加载时允许同目录资源互访（主路径走虚拟 HTTPS 源，不依赖此项）
        try {
            s.setAllowFileAccessFromFileURLs(true);
            s.setAllowUniversalAccessFromFileURLs(true);
        } catch (Throwable ignored) {}
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        // 本地资源全部走拦截/文件，禁用缓存避免覆盖更新后读到旧 index 白屏
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        if (Build.VERSION.SDK_INT >= 29) {
            try { s.setForceDark(WebSettings.FORCE_DARK_OFF); } catch (Throwable ignored) {}
        }

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    return interceptAsset(request.getUrl());
                } catch (Throwable t) {
                    Log.e(TAG, "intercept failed", t);
                    return null;
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("https://" + ASSET_HOST + "/")
                        || url.startsWith("file:///android_asset/")) {
                    return false;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
                catch (Throwable ignored) {}
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                Log.e(TAG, "load error " + request.getUrl() + " "
                        + (error != null ? error.getErrorCode() + " " + error.getDescription() : ""));
                if (request.isForMainFrame()) {
                    showLoadError("页面加载失败（"
                            + (error != null ? error.getDescription() : "未知错误") + "）");
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse response) {
                Log.e(TAG, "http error " + request.getUrl() + " "
                        + (response != null ? response.getStatusCode() : -1));
                if (request.isForMainFrame()) {
                    showLoadError("记工资源加载失败（HTTP "
                            + (response != null ? response.getStatusCode() : "?") + "）");
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // 渲染进程被系统杀掉时重建 WebView 并重载，而不是闪退到桌面。
                Log.e(TAG, "render process gone, didCrash="
                        + (detail != null && detail.didCrash()));
                try {
                    if (rootLayout != null && webView != null) rootLayout.removeView(webView);
                    if (webView != null) webView.destroy();
                } catch (Throwable ignored) {}
                try {
                    webView = createWebView();
                    if (rootLayout != null) {
                        rootLayout.addView(webView, 0, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                    }
                    hideError();
                    webView.loadUrl(usingFallback ? FALLBACK_URL : START_URL);
                } catch (Throwable t) {
                    showFatalError("画面进程异常，请点重试重新打开记工。");
                }
                return true;
            }
        });
        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage msg) {
                if (msg != null) {
                    Log.d(TAG, "console[" + msg.messageLevel() + "] " + msg.message()
                            + " (" + msg.sourceId() + ":" + msg.lineNumber() + ")");
                }
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("*/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(Intent.createChooser(intent, "选择存档文件"), REQ_FILE_CHOOSER);
                } catch (Throwable e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
        wv.addJavascriptInterface(new Bridge(), "AndroidBridge");
        return wv;
    }

    /** 把 https://appassets.androidplatform.net/www/… 映射到 assets/www/…。 */
    private WebResourceResponse interceptAsset(Uri uri) {
        if (uri == null || !ASSET_HOST.equals(uri.getHost())) return null;
        String path = uri.getPath();
        if (path == null || path.isEmpty() || "/".equals(path)) path = "/www/index.html";
        if (path.endsWith("/")) path = path + "index.html";
        String assetPath = path.startsWith("/") ? path.substring(1) : path;
        if (assetPath.contains("..")) return notFound(assetPath);
        try {
            InputStream in = getAssets().open(assetPath);
            String mime = mimeType(assetPath);
            String encoding = (mime.startsWith("text/")
                    || mime.contains("javascript") || mime.contains("json")) ? "utf-8" : null;
            WebResourceResponse resp = new WebResourceResponse(mime, encoding, in);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Access-Control-Allow-Origin", "*");
            resp.setResponseHeaders(headers);
            return resp;
        } catch (IOException e) {
            Log.e(TAG, "asset not found: " + assetPath);
            return notFound(assetPath);
        }
    }

    private WebResourceResponse notFound(String assetPath) {
        String body = "Not found: " + assetPath;
        WebResourceResponse resp = new WebResourceResponse("text/plain", "utf-8",
                new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        resp.setStatusCodeAndReasonPhrase(404, "Not Found");
        return resp;
    }

    private String mimeType(String path) {
        String p = path.toLowerCase(Locale.US);
        if (p.endsWith(".html") || p.endsWith(".htm")) return "text/html";
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".json") || p.endsWith(".map")) return "application/json";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".gif")) return "image/gif";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".ico")) return "image/x-icon";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".woff")) return "font/woff";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".mp3")) return "audio/mpeg";
        if (p.endsWith(".wav")) return "audio/wav";
        if (p.endsWith(".wasm")) return "application/wasm";
        return "application/octet-stream";
    }

    // ---- 错误兜底页（原生层，JS 挂了也能显示） ----

    private LinearLayout buildErrorLayout() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setBackgroundColor(BG_COLOR);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("项目记工");
        title.setTextColor(0xFF222222);
        title.setTextSize(22);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        errorText = new TextView(this);
        errorText.setTextColor(0xFF666666);
        errorText.setTextSize(15);
        errorText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = pad / 2;
        tp.bottomMargin = pad;
        layout.addView(errorText, tp);

        Button retry = new Button(this);
        retry.setText("重新加载");
        retry.setOnClickListener(v -> {
            hideError();
            usingFallback = false;
            if (webView != null) webView.loadUrl(START_URL);
            else recreate();
        });
        layout.addView(retry);

        Button fallback = new Button(this);
        fallback.setText("备用方式打开");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = pad / 2;
        fallback.setOnClickListener(v -> {
            hideError();
            usingFallback = true;
            if (webView != null) webView.loadUrl(FALLBACK_URL);
            else recreate();
        });
        layout.addView(fallback, bp);
        return layout;
    }

    private void showLoadError(String msg) {
        runOnUiThread(() -> {
            try {
                if (errorLayout == null || errorText == null) return;
                errorText.setText(msg + "\n\n记工数据不会丢失，点「重新加载」再试一次；"
                        + "仍不行就点「备用方式打开」。");
                errorLayout.setVisibility(View.VISIBLE);
                errorLayout.bringToFront();
            } catch (Throwable ignored) {}
        });
    }

    private void showFatalError(String msg) {
        try {
            if (errorLayout == null) {
                rootLayout = new FrameLayout(this);
                rootLayout.setBackgroundColor(BG_COLOR);
                errorLayout = buildErrorLayout();
                rootLayout.addView(errorLayout, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                setContentView(rootLayout);
                hideSystemBars();
            }
            errorText.setText(msg + "\n\n记工数据不会丢失，点「重新加载」再试一次。");
            errorLayout.setVisibility(View.VISIBLE);
            errorLayout.bringToFront();
        } catch (Throwable t) {
            Log.e(TAG, "showFatalError failed", t);
            try { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
        }
    }

    private void hideError() {
        try {
            if (errorLayout != null) errorLayout.setVisibility(View.GONE);
        } catch (Throwable ignored) {}
    }

    /** 小米 13 Ultra 120Hz：请求最高刷新率显示模式（原生分辨率优先）。失败静默，不影响启动。 */
    private void applyHighRefreshRate() {
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            if (Build.VERSION.SDK_INT >= 30) lp.preferredRefreshRate = 120f;
            Display display = null;
            if (Build.VERSION.SDK_INT >= 30) {
                try { display = getDisplay(); } catch (Throwable ignored) {}
            }
            if (display == null) {
                try { display = getWindowManager().getDefaultDisplay(); } catch (Throwable ignored) {}
            }
            if (display != null) {
                Display.Mode best = null;
                for (Display.Mode m : display.getSupportedModes()) {
                    if (best == null
                            || m.getPhysicalWidth() * m.getPhysicalHeight()
                                    > best.getPhysicalWidth() * best.getPhysicalHeight()
                            || (m.getPhysicalWidth() == best.getPhysicalWidth()
                                && m.getRefreshRate() > best.getRefreshRate())) {
                        best = m;
                    }
                }
                if (best != null) lp.preferredDisplayModeId = best.getModeId();
            }
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }

    private void hideSystemBars() { applySystemBars(); }

    /** 系统栏：启动页期间透明+白图标且内容延伸栏下（夜空铺满无白边）；
        结束后恢复 decorFits 与深浅模式配色。 */
    private void applySystemBars() {
        try {
            Window w = getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            boolean lightIcons = !splashBars && !darkMode;
            if (splashBars) {
                w.setStatusBarColor(Color.TRANSPARENT);
                w.setNavigationBarColor(Color.TRANSPARENT);
            } else {
                int bar = darkMode ? Color.parseColor("#121417") : Color.WHITE;
                w.setStatusBarColor(bar);
                w.setNavigationBarColor(bar);
            }
            View decor = w.getDecorView();
            if (Build.VERSION.SDK_INT >= 30) {
                try { w.setDecorFitsSystemWindows(!splashBars); } catch (Throwable ignored) {}
                WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    c.setSystemBarsAppearance(lightIcons ? mask : 0, mask);
                }
            } else {
                int flags = decor.getSystemUiVisibility();
                if (splashBars) {
                    flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                } else {
                    flags &= ~(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
                }
                if (Build.VERSION.SDK_INT >= 23) {
                    if (lightIcons) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    if (lightIcons) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override protected void onResume() {
        super.onResume();
        try { if (webView != null) webView.onResume(); } catch (Throwable ignored) {}
    }

    @Override protected void onPause() {
        try { if (webView != null) webView.onPause(); } catch (Throwable ignored) {}
        super.onPause();
    }

    /**
     * 返回键/侧滑返回：先问页面 JS 的 handleBack() 逐层处理
     * （关弹窗 -> 退二级页 -> 退上一个 tab -> 首页提示再按一次退出）。
     * JS 返回 true 表示已处理、不退出；返回 false（首页 2 秒内连按第二次）
     * 才真正退出。页面没加载好/JS 异常时走系统默认返回，不卡死。
     * 小米手势返回走的也是系统返回事件，同样进这里。
     */
    @Override
    public void onBackPressed() {
        try {
            if (webView == null
                    || (errorLayout != null && errorLayout.getVisibility() == View.VISIBLE)) {
                super.onBackPressed();
                return;
            }
            webView.evaluateJavascript(
                    "(function(){try{return window.handleBack?window.handleBack():false;}"
                            + "catch(e){return false;}})()",
                    value -> {
                        if (!"true".equals(value)) {
                            try { finish(); } catch (Throwable ignored) {
                                MainActivity.super.onBackPressed();
                            }
                        }
                    });
        } catch (Throwable ignored) {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
        if (requestCode == REQ_BACKUP_DIR || requestCode == REQ_BACKUP_FILE) {
            boolean isFile = requestCode == REQ_BACKUP_FILE;
            if (resultCode != RESULT_OK) {
                // 用户取消：明确提示，不静默像没选中
                toast(isFile ? "已取消选择备份位置" : "已取消选择备份文件夹");
                return;
            }
            if (data == null || data.getData() == null) {
                reportBackupDirPickFailed(isFile
                        ? "没选上备份位置，请选一个位置后点保存再试"
                        : "没选上文件夹，请进入要选的文件夹后点底部「使用此文件夹」，再点「允许」");
                return;
            }
            Uri treeUri = data.getData();
            try {
                // 持久化授权：只取系统实际授予的读写标志（小米等机型上
                // 硬取未授予标志会抛 SecurityException 导致授权没存上）
                int takeFlags = data.getFlags()
                        & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if (takeFlags == 0) {
                    takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                }
                getContentResolver().takePersistableUriPermission(treeUri, takeFlags);
            } catch (Throwable e) {
                reportBackupDirPickFailed(isFile
                        ? "这个位置授权没保存成功，请换个位置保存再试"
                        : "这个文件夹授权没保存成功，请选手机存储里的子文件夹再试");
                return;
            }
            final String uriStr = treeUri.toString();
            final String name = isFile ? fileDisplayName(treeUri) : treeDisplayName(treeUri);
            final String cb = isFile ? "__backupFilePicked" : "__backupDirPicked";
            if (webView != null) webView.post(() -> webView.evaluateJavascript(
                    "window." + cb + " && window." + cb + "("
                            + JSONObject.quote(uriStr) + "," + JSONObject.quote(name) + ")",
                    null));
        }
    }

    /** 选备份文件夹失败：回 JS 弹窗提示 + 原生 toast，双保险不静默。 */
    private void reportBackupDirPickFailed(final String message) {
        toast(message);
        if (webView != null) webView.post(() -> webView.evaluateJavascript(
                "window.__backupDirPickFailed && window.__backupDirPickFailed("
                        + JSONObject.quote(message) + ")",
                null));
    }

    /** SAF 目录显示名：查 DISPLAY_NAME，失败时从 documentId 末段猜。 */
    private String treeDisplayName(Uri treeUri) {
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            try (Cursor c = getContentResolver().query(docUri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null
                        && !c.getString(0).trim().isEmpty()) return c.getString(0);
            }
            int slash = docId.lastIndexOf('/');
            int colon = docId.lastIndexOf(':');
            String tail = docId.substring(Math.max(slash, colon) + 1);
            if (!tail.trim().isEmpty()) return tail;
        } catch (Throwable ignored) {}
        return "自定义文件夹";
    }

    /** SAF 文件显示名：查 DISPLAY_NAME，失败回固定备份文件名。 */
    private String fileDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null
                    && !c.getString(0).trim().isEmpty()) return c.getString(0);
        } catch (Throwable ignored) {}
        return "记工自动备份.json";
    }

    private int currentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return (int) (Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Throwable e) { return 1; }
    }

    private String currentVersionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v != null ? v : "1.0.0";
        } catch (Throwable e) { return "1.0.0"; }
    }

    private String manifestUrl() {
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String u = p.getString(KEY_MANIFEST_URL, "");
            return (u != null && !u.trim().isEmpty()) ? u.trim() : DEFAULT_UPDATE_MANIFEST_URL;
        } catch (Throwable e) {
            return DEFAULT_UPDATE_MANIFEST_URL;
        }
    }

    /** manual=true 时无更新/失败都给出提示；自动检查只在有新版时弹窗。 */
    public void checkUpdate(final boolean manual) {
        final String url = manifestUrl();
        if (url.isEmpty()) {
            if (manual) promptManifestUrl();
            return;
        }
        if (updateChecking) return;
        updateChecking = true;
        if (manual) toast("正在检查更新…");
        new Thread(() -> {
            try {
                String body = httpGet(url);
                JSONObject json = new JSONObject(body);
                final int code = json.optInt("versionCode", 0);
                final String name = json.optString("versionName", "");
                final String apkUrl = json.optString("apkUrl", "");
                final String notes = json.optString("notes", "");
                final String changelog = json.optString("changelog", "");
                final String releaseDate = json.optString("releaseDate", "");
                runOnUiThread(() -> {
                    updateChecking = false;
                    if (code > currentVersionCode() && !apkUrl.isEmpty()) {
                        if (manual || !updateUiOpen) {
                            showUpdateDialog(name, releaseDate, notes, changelog, apkUrl);
                        } else {
                            // 用户正在齿轮设置里填更新源：只提示，不弹窗遮挡输入框
                            toast("发现新版本 v" + name + "，点「立即检查」即可更新");
                        }
                    } else if (code > currentVersionCode()) {
                        if (manual) toast("发现新版本 v" + name + "，但更新源未提供下载地址");
                    } else if (manual) {
                        toast("已是最新版本 v" + currentVersionName());
                    }
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    updateChecking = false;
                    if (manual) toast("检查更新失败，请确认网络后重试");
                });
            }
        }).start();
    }

    /**
     * 手动检查更新的入口永远先显示更新源输入框（预填已保存地址，可改、可清除）。
     * 旧版只在无地址时才弹输入框，保存过旧地址后点检查更新直接拿旧地址检查，
     * 用户没法换新更新源——这正是 v1.0.4 修复的问题。齿轮设置里的网页输入框
     * 是主入口，这里是原生兜底入口，行为保持一致。
     */
    private void promptManifestUrl() {
        try {
            final EditText input = new EditText(this);
            input.setHint("https://…/version.json");
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            input.setSelectAllOnFocus(true);
            String current = manifestUrl();
            if (!current.isEmpty()) input.setText(current);
            int pad = (int) (20 * getResources().getDisplayMetrics().density);
            LinearLayout wrap = new LinearLayout(this);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setPadding(pad, pad / 2, pad, 0);
            wrap.addView(input);
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("检查更新 v" + currentVersionName())
                    .setMessage(current.isEmpty()
                            ? "尚未配置更新源。把版本清单（version.json）的 HTTPS 地址粘贴到这里，保存后打开 app 自动检查，一键下载覆盖安装、保留存档。"
                            : "当前已保存更新源，可直接改成新地址再保存检查，或清除后重新粘贴。")
                    .setView(wrap)
                    .setPositiveButton("保存并检查", (d, w) -> {
                        String u = input.getText().toString().trim();
                        if (!u.startsWith("https://")) { toast("请填 https:// 开头的地址"); return; }
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                .putString(KEY_MANIFEST_URL, u).apply();
                        checkUpdate(true);
                    })
                    .setNeutralButton("清除更新源", (d, w) -> {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                .remove(KEY_MANIFEST_URL).apply();
                        toast("已清除更新源");
                    })
                    .setNegativeButton("取消", null)
                    .create();
            // 输入框自动聚焦并唤起键盘（小米上可直接长按粘贴）
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            dialog.show();
            input.requestFocus();
        } catch (Throwable ignored) {}
    }

    private void showUpdateDialog(String name, String releaseDate, String notes,
                                  String changelog, final String apkUrl) {
        try {
            StringBuilder msg = new StringBuilder();
            if (!releaseDate.isEmpty()) msg.append("发布日期：").append(releaseDate).append("\n");
            if (!notes.isEmpty()) msg.append(notes).append("\n");
            msg.append("\n更新日志：\n");
            msg.append(changelog.isEmpty() ? "（本次更新日志见发布说明）" : changelog);
            msg.append("\n\n当前版本 v").append(currentVersionName())
                    .append("，覆盖更新后存档保留不丢失。");
            new AlertDialog.Builder(this)
                    .setTitle("发现新版本 v" + name)
                    .setMessage(msg.toString())
                    .setPositiveButton("立即更新", (d, w) -> downloadAndInstall(apkUrl))
                    .setNegativeButton("稍后再说", null)
                    .show();
        } catch (Throwable ignored) {}
    }

    /** 历史版本更新日志（每次发布新版时在本列表顶部追加一条）。 */
    private static final String CHANGELOG_HISTORY =
                        "v1.0.58（2027-01-02）\n"
                        + "【新增】双系统生成文档：日历/统计「导出 PDF」改「生成文档」，点开选生成 PDF 格式或 Excel 格式；Excel 为清爽蓝表格（汇总卡/公式合计/多月分表+总计表），默认隐藏工资\n【新增】双系统班组长「批量生成 PDF」改「批量生成文档」，可选 PDF 或 Excel，Excel 可一人一份或合并一份（每人一表+汇总表）、默认隐藏工资\n【优化】双系统返回动画：左边缘侧滑跟手，上一页在下方露出，松手达阈值返回、未达弹回；返回按钮二级页顺滑滑出，弹窗关闭滑出不卡顿\n\n"
                        + "v1.0.57（2027-01-02）\n"
                        + "【优化】安卓返回动画：左边缘侧滑跟手，上一页在下方露出，松手达阈值返回、未达弹回；返回键/返回按钮二级页顺滑滑出，弹窗关闭滑出不卡顿\n【新增】安卓班组长「批量生成 PDF」改「批量生成文档」，可选生成 PDF 或 Excel 格式，Excel 可一人一份或合并一份（每人一表+汇总表）、默认隐藏工资；苹果不改\n\n"
                        + "v1.0.56（2027-01-02）\n"
                        + "【新增】安卓生成文档：日历/统计「导出 PDF」改「生成文档」，点开选生成 PDF 格式或 Excel 格式；Excel 为清爽蓝表格（汇总卡/公式合计/多月分表+总计表），默认隐藏工资；苹果不改\n\n"
                        + "v1.0.55（2027-01-02）\n"
                        + "【优化】安卓取消启动白屏/蓝屏修复，启动状态回退到 v1.0.52；苹果不改\n\n"
                        + "v1.0.54（2027-01-02）\n"
                        + "【修复】安卓启动不再先纯蓝屏：系统首帧显示夜空星月记工图，原生夜空层无缝衔接启动页；苹果不改\n\n"
                        + "v1.0.53（2027-01-02）\n"
                        + "【修复】安卓打开 app 直接显示夜空启动页，不再先白屏再出现启动页；苹果不改\n\n"
                        + "v1.0.52（2027-01-02）\n"
                        + "【优化】安卓取消界面风格增加：删除新中式宣纸/活力撞色与界面风格二级页，恢复「主题设置」8种主题色；苹果不改\n\n"
                        + "v1.0.51（2027-01-02）\n"
                        + "【新增】安卓界面风格：我的页「主题设置」改为「界面风格」二级页（方案一纵向列表），新增新中式宣纸与活力撞色，点选全 app 立即换肤自动保存，安卓删除主题色；苹果不改\n\n"
                        + "v1.0.50（2027-01-02）\n"
                        + "【优化】统计页与项目页重构为工业黑卡（方案一）：警示条、黑卡汇总、硬阴影卡片、黑色分段切换，与日历/我的页同款，主色跟随主题，深浅色适配；班组总览同步同款\n\n"
                        + "v1.0.49（2027-01-01）\n"
                        + "【修复】iPhone竖屏灵动岛遮挡：日历顶栏避开灵动岛安全区，警示条/徽章/导出PDF下移不再被遮\n【优化】锁定竖屏，只适配手机，不再适配平板/折叠屏/横屏\n"
                        + "【修复】iPhone日历农历不显示：兼容iOS中文数字农历日，日期下恢复农历小字\n"
                        + "【修复】休息「休」字恢复红色标记，今天格子里的休同样红色\n\n"
                        + "v1.0.48（2027-01-01）\n"
                        + "【修复】日历底部日期被底栏遮挡：手机高度内日历首屏紧凑排版，进入页面不滑动最后一行日期也完整显示在底栏上方；页面底部留白加大，6行月份滚动到底同样完整显示（小米13Ultra等机型）\n\n"
                        + "v1.0.47（2027-01-01）\n"
                        + "【修复】日历页顶部下滑遮挡：顶栏改为不透明底色，下滑时项目卡/汇总卡不再透出与月份、导出 PDF 重叠\n\n"
                        + "v1.0.46（2027-01-01）\n"
                        + "【适配】全机型适配：小屏360/大屏430/折叠屏/平板/横屏都排版正常，内容加宽无两侧灰边，小屏主题设置不再竖排重叠，横屏底栏紧凑保存按钮不被遮，安全区避让\n\n"
                        + "v1.0.45（2027-01-01）\n"
                        + "【修复】桌面图标满幅适配：牛仔纹理铺满图标，口袋缝线不再被桌面遮罩裁切、没有内缩留边\n\n"
                        + "v1.0.44（2027-01-01）\n"
                        + "【优化】app 图标换新：牛仔丹宁口袋配橙色缝线与大字「记工」，桌面一眼能找到\n\n"
                        + "v1.0.43（2027-01-01）\n"
                        + "【优化】更新日志只显示当前版本，不再显示旧版本日志\n"
                        + "【新增】未来日期不能提前记工：日历点未来日期弹「还未到日期哦」居中白卡，可回到今天记工，日期多选/批量记工同样拦截\n\n"
                        + "v1.0.42（2027-01-01）\n"
                        + "【优化】记工公式加班×后面改为自动计算的加班总金额：如加班 2 小时 × 166.67 元、加班 3 小时 × 250 元（点工/包工、选工天/选小时、批量记工一致）\n\n"
                        + "v1.0.41（2027-01-01）\n"
                        + "【优化】记工公式加班部分带单价：如上班 1 个工 × 500 元，加班 2 小时 × 83.33 元，共 ¥666.67（点工/包工、选工天/选小时、批量记工一致）\n\n"
                        + "v1.0.40（2027-01-01）\n"
                        + "【优化】我的页删除头部「须知」胶囊，用户须知只保留页脚《用户须知》链接\n\n"
                        + "v1.0.39（2027-01-01）\n"
                        + "【新增】用户须知：首次全新安装先阅读同意后进入应用，已安装/更新不弹，「我的」里可随时查看全文（含数据丢失免责说明）\n\n"
                        + "v1.0.38（2027-01-01）\n"
                        + "【修复】工人身份记工/记借支不再显示选择工人，保存只记本人；项目设置工人名单仅班组长身份显示，班组长选工人不变\n\n"
                        + "v1.0.37（2027-01-01）\n"
                        + "【优化】日历页与我的页重构为安全橙工业风：黑橙警示条、黑卡汇总、硬阴影项目卡、黑头像主题圈、分组卡片，版式固定主色跟随主题，深浅色适配\n\n"
                        + "v1.0.36（2027-01-01）\n"
            + "【优化】班组长批量记工/批量生成 PDF 选择器重构为夜空星轨抽屉：选日期日历网格带昨天/今天/明天快捷，选项目列表勾选带工人人数与点工单价，选月份年份切换12月网格未来月份置灰，不再弹系统白绿弹窗，深浅色适配、返回逐层\n"
            + "\n"
            + "v1.0.35（2027-01-01）\n"
            + "【优化】PDF 当天上班没记加班时，加班列划横杠不再显示 0，合计不变\n"
            + "【优化】日历顶行星轨星座动态装饰：虚线星轨流动、星点闪烁、星座连线微光，浅色浅蓝金月\n"
            + "\n"
            + "v1.0.34（2027-01-01）\n"
            + "【修复】工人身份生成 PDF 不再出现班组长员工姓名，工人身份日历/统计/PDF 只算本人记录，不再误算班组工钱个工\n"
            + "【优化】PDF 每月整月一页：单月一页、多月每页一月加末页总计，备注过长自动缩字不撑页\n"
            + "【优化】导出 PDF 按钮上移顶行右上角小胶囊，月份行居中，统计页同步\n"
            + "\n"
            + "v1.0.33（2027-01-01）\n"
            + "【优化】分享按钮重构为蓝色胶囊「导出 PDF」，日历/统计右上角一眼可见，主题色跟随、深浅色适配\n"
            + "\n"
            + "v1.0.32（2027-01-01）\n"
            + "【优化】分享 PDF 改为选月份页：点分享直接选月份（快捷本月/近3月/近6月/全年，可多选跨年），右上角切换显示/隐藏工资、默认隐藏，可合并一份或每月一份\n"
            + "\n"
            + "v1.0.31（2027-01-01）\n"
            + "【优化】备份设置二级页：我的页五项备份合并为「备份设置」一项，点进二级页彩色图标列表，入口显示上次自动备份时间\n"
            + "【修复】日历查看项目「切换」按钮灰色阴影遮涂：改浅蓝胶囊，深浅色都干净\n"
            + "【优化】启动页全屏：夜空铺满透明状态栏白图标无白边，结束恢复深浅配色，关闭启动动画不闪\n"
            + "\n"
            + "v1.0.30（2027-01-01）\n"
            + "【新增】深色模式：我的页外观设置可选浅色/深色/跟随系统，全 app 深色适配，主题色与标记色保持可读，PDF 仍白底\n"
            + "【优化】页面切换滑动动画：底栏切页按方向左右滑入，二级页右滑入、返回左滑出\n"
            + "【新增】启动动画：深蓝夜空星点，图标放大光圈扩散，显示1.5秒淡出进日历（数据后台同时加载，我的页可关闭）\n"
            + "\n"
            + "v1.0.29（2027-01-01）\n"
            + "【新增】发现新版本改为底部毛玻璃抽屉：日志条目列表，点立即更新原地变下载进度（百分比/大小/速度/三段状态，可取消、可后台下载）\n"
            + "【优化】历史更新日志改为版本卡片：当前版本高亮，新增/优化/修复彩色标签\n"
            + "【修复】iPhone 备份位置只保留默认本机 Documents，删除自定义选项与失效提示\n"
            + "\nv1.0.25（2027-01-01）\n"
            + "【修复】iPhone 自定义备份位置失效：改选备份文件夹稳定覆写，已选文件位置直写修复不用重选\n"
            + "\nv1.0.24（2027-01-01）\n"
            + "【修复】备份位置真正任意选：app 内置文件夹浏览器，任意目录可进、可新建、可选定（第一次需打开所有文件访问权限）\n"
            + "\nv1.0.23（2026-12-31）\n"
            + "【修复】安卓自定义备份位置选不中：改为选保存位置创建「记工自动备份.json」，下载/Documents 等任意位置可存，之后自动覆写更新\n"
            + "\nv1.0.22（2026-12-31）\n"
            + "【修复】全新安装预置项目名改为「未命名」（已有数据不改名、记录不动）\n"
            + "【修复】自定义备份文件夹选不中：安卓/iOS 选择步骤写明，授权保存修复，失败明确提示\n"
            + "\nv1.0.21（2026-12-31）\n"
            + "【新增】GitHub 自动更新：打开 app 自动检查新版本并弹窗，点立即更新下载覆盖安装，不再需要粘贴更新源\n"
            + "【新增】自动备份可自定义选择文件夹路径（我的页「备份文件夹」），不再只能存下载文件夹\n"
            + "【新增】iOS 版（IPA）：苹果手机可用全能签签名安装，功能与安卓一致\n"
            + "\nv1.0.20（2026-12-31）\n"
            + "【适配】适配 iPhone 15 Pro Max 大屏尺寸与安全区（灵动岛/Home 指示条避让）\n"
            + "\nv1.0.19（2026-12-31）\n"
            + "【优化】工人日历页去掉分享按钮，PDF 统一走批量生成\n"
            + "\nv1.0.18（2026-12-31）\n"
            + "【新增】班组长模式批量生成多人员工 PDF\n"
            + "【优化】批量记工与批量生成 PDF 默认不勾选工人，自己勾选（全选按钮保留）\n"
            + "【新增】工人列表与批量操作支持搜索\n"
            + "\nv1.0.17（2026-12-31）\n"
            + "【新增】班组总览点记工打开工人日历页，可按工人生成 PDF\n"
            + "\nv1.0.16（2026-12-31）\n"
            + "【新增】班组长模式重构为班组总览：全班账目总览、工人卡片、批量记工、工人管理\n"
            + "\nv1.0.15（2026-12-31）\n"
            + "【优化】底栏拖动透镜改为椭圆形\n"
            + "【新增】自动备份：数据自动备份到下载文件夹，防丢失可恢复\n"
            + "【更名】app 更名为『项目记工』\n"
            + "\nv1.0.14（2026-12-31）\n"
            + "【优化】底栏静止与点按切换均为透明毛玻璃效果\n"
            + "\nv1.0.13（2026-12-31）\n"
            + "【优化】底栏拖动透镜尺寸调小\n"
            + "\nv1.0.12（2026-12-31）\n"
            + "【优化】底栏拖动动画重做为视频同款大透镜放大镜效果：弹性跟随、液态拉伸、松手回弹落位\n"
            + "\nv1.0.11（2026-12-31）\n"
            + "【新增】我的页主题设置：8 种主题颜色可选，全 app 即时生效并保存\n"
            + "\nv1.0.10（2026-12-31）\n"
            + "【优化】生成 PDF 时备注栏不再显示借支\n"
            + "\nv1.0.9（2026-12-31）\n"
            + "【优化】日历休息日『休』字改红色，日期下显示加班时长（隐藏金额时加班时长仍显示）\n"
            + "【新增】日历借支日标记绿点\n"
            + "\nv1.0.8（2026-12-31）\n"
            + "【修复】底栏动画：透镜气泡松手立即消失不残留，页面切换不再重影，拖动时只有一个高亮，气泡尺寸贴合底栏\n"
            + "\nv1.0.7（2026-12-31）\n"
            + "【新增】记工页上班/加班快捷选项：1个工、选工天、选小时、上下午、休息（8种休息类型）；PDF 休息日显示『休』不标原因\n"
            + "\nv1.0.6（2026-12-31）\n"
            + "【优化】PDF 文件名去掉显示/隐藏后缀，只保留项目与月份\n"
            + "\nv1.0.5（2026-12-31）\n"
            + "【优化】PDF 样式精简：去掉标题、姓名与金额汇总等内容；分享生成时可选择显示工资或隐藏工资（隐藏版不含任何金额）\n"
            + "\nv1.0.4（2026-12-31）\n"
            + "【新增】分享自动生成 PDF 工资表：日历/统计点分享生成含每日日期、上班个工、加班小时、当日工资与汇总合计的 PDF，可直接发送或保存\n"
            + "【优化】底栏拖动动画：按住横向拖动出现玻璃透镜气泡跟随放大图标，松手切换页面\n"
            + "\nv1.0.3（2026-12-31）\n"
            + "【优化】界面升级 iOS 风格悬浮玻璃底栏：毛玻璃胶囊+图标+选中高亮滑动，中间加号独立圆形按钮，卡片与弹窗圆角阴影优化\n"
            + "\nv1.0.2（2026-12-31）\n"
            + "【新增】日历可选择查看其他项目：点项目名切换全部/单个项目，本月工钱、个工加班、日期标记只算该项目，新增记工默认带入该项目\n"
            + "【优化】项目卡片点名称/箭头打开该项目记工表格（日期/类型/明细/金额，可筛选可编辑），项目设置改从卡片左下设置按钮进入\n"
            + "\nv1.0.1（2026-12-31）\n"
            + "【新增】返回键：按返回先退上一层/关弹窗（记工、借支、项目设置、流水逐层返回，底部页面退回上一个），日历首页连按两次才退出，不再一按直接退出 app\n"
            + "\nv1.0.0（2026-12-31）\n"
            + "【新增】项目记工首版：日历记工（农历、点日期记工）、项目管理（最多50个、点工/包工工资标准、工人/班组长切换）\n"
            + "【新增】记工（点工/包工/工量，自动算钱）、记借支/结算（分类、备注、照片留证、日期多选）\n"
            + "【新增】统计（本月工钱、未结算、总计/按项目、详细流水、金额隐藏、分享汇总）\n"
            + "【新增】应用内更新：我的页粘贴更新源后自动检查，弹窗看更新日志，一键下载覆盖安装保留数据；数据可导出/导入备份";

    /** 更新日志只显示当前版本（v1.0.43）：历史串顶部第一段即当前版，旧版本不带出。 */
    private static String currentChangelog() {
        int cut = CHANGELOG_HISTORY.indexOf("\n\nv");
        return cut > 0 ? CHANGELOG_HISTORY.substring(0, cut) : CHANGELOG_HISTORY;
    }

    public void showChangelog() {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("更新日志（当前 v" + currentVersionName() + "）")
                    .setMessage(currentChangelog())
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {}
    }

    private void jsUpdateProgress(String state, long done, long total, long speed, String msg) {
        final String js = "window.__updateProgress && window.__updateProgress('"
                + state + "'," + done + "," + total + "," + speed + ",'"
                + (msg == null ? "" : msg.replace("\\", "").replace("'", "")) + "')";
        runOnUiThread(() -> { if (webView != null) webView.evaluateJavascript(js, null); });
    }

    private void downloadAndInstall(final String apkUrl) {
        updateCancel = false;
        downloadedApk = null;
        new Thread(() -> {
            long done = 0, total = 0;
            try {
                File dir = new File(getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, "jigong-update.apk");
                HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                updateConn = conn;
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(true);
                total = conn.getContentLengthLong();
                jsUpdateProgress("downloading", 0, total, 0, "");
                long startMs = System.currentTimeMillis(), lastMs = startMs, lastDone = 0;
                double speed = 0;
                try (InputStream in = conn.getInputStream();
                     OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (updateCancel) break;
                        os.write(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastMs >= 200) {
                            double inst = (done - lastDone) * 1000.0 / Math.max(1, now - lastMs);
                            speed = speed == 0 ? inst : speed * 0.6 + inst * 0.4;
                            lastMs = now; lastDone = done;
                            jsUpdateProgress("downloading", done, total, (long) speed, "");
                        }
                    }
                }
                if (updateCancel) {
                    try { out.delete(); } catch (Throwable ignored) {}
                    jsUpdateProgress("cancelled", done, total, 0, "");
                    return;
                }
                jsUpdateProgress("verifying", done, total, 0, "");
                boolean ok = out.length() > 0 && (total <= 0 || out.length() == total)
                        && getPackageManager().getPackageArchiveInfo(out.getAbsolutePath(), 0) != null;
                if (!ok) {
                    jsUpdateProgress("error", done, total, 0, "安装包校验不通过，请重新下载");
                    return;
                }
                downloadedApk = out;
                jsUpdateProgress("ready", done, total > 0 ? total : done, 0, "");
            } catch (Throwable e) {
                if (updateCancel) jsUpdateProgress("cancelled", done, total, 0, "");
                else jsUpdateProgress("error", done, total, 0, "请确认网络后重试");
            } finally {
                updateConn = null;
            }
        }).start();
    }

    private void installApk(File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                new AlertDialog.Builder(this)
                        .setTitle("需要允许安装")
                        .setMessage("覆盖更新需要先允许「项目记工」安装应用。点「去设置」打开开关后，"
                                + "回到记工再点一次检查更新即可。")
                        .setPositiveButton("去设置", (d, w) -> {
                            try {
                                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + getPackageName()));
                                startActivity(i);
                            } catch (Throwable ignored) {}
                        })
                        .setNegativeButton("取消", null)
                        .show();
                return;
            }
            Uri uri = Uri.parse("content://com.xingchen.jigong.apkprovider/" + apk.getName());
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable e) {
            toast("无法打开安装界面");
        }
    }

    private String httpGet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(true);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private void toast(String msg) {
        try { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
    }

    /** 网页 JS 桥：导出存档到下载文件夹、手动检查更新、读取版本号。 */
    public class Bridge {
        @JavascriptInterface
        public String getVersion() { return currentVersionName(); }

        /** 深色模式（v1.0.30）：存状态，系统栏配色统一由 applySystemBars；
            启动页期间保持透明白图标，结束后按此恢复。 */
        @JavascriptInterface
        public void setDarkMode(final boolean dark) {
            darkMode = dark;
            runOnUiThread(() -> applySystemBars());
        }

        /** 启动页全屏开关：true=透明系统栏白图标，false=恢复深浅配色。 */
        @JavascriptInterface
        public void setSplashBars(final boolean active) {
            splashBars = active;
            runOnUiThread(() -> {
                applySystemBars();
            });
        }

        /** 启动动画开关镜像存原生：冷启动首帧就知道开/关，关闭不闪夜空。 */
        @JavascriptInterface
        public void setSplashEnabled(final boolean enabled) {
            try {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(KEY_SPLASH_ENABLED, enabled).apply();
            } catch (Throwable ignored) {}
        }

        /** 手动检查更新：统一走 www JS 的 GitHub Releases 检查。 */
        @JavascriptInterface
        public void checkUpdate() { checkUpdateNow(); }

        @JavascriptInterface
        public void checkUpdateNow() {
            runOnUiThread(() -> {
                if (webView != null) webView.evaluateJavascript(
                        "window.__checkGithubUpdate && window.__checkGithubUpdate(true)", null);
            });
        }

        /** JS 弹窗点「立即更新」：下载 GitHub Release 的 APK 并调起安装。 */
        @JavascriptInterface
        public void downloadUpdate(final String url) {
            runOnUiThread(() -> {
                if (url != null && url.startsWith("https://")) downloadAndInstall(url);
            });
        }

        /** 抽屉点「取消」：真取消下载线程。 */
        @JavascriptInterface
        public void cancelUpdateDownload() {
            updateCancel = true;
            try { if (updateConn != null) updateConn.disconnect(); } catch (Throwable ignored) {}
        }

        /** 抽屉点「立即安装」：安装已下载校验通过的 APK。 */
        @JavascriptInterface
        public void installDownloadedUpdate() {
            runOnUiThread(() -> {
                if (downloadedApk != null && downloadedApk.exists()) installApk(downloadedApk);
                else toast("安装包不存在，请重新下载");
            });
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            runOnUiThread(() -> {
                try {
                    if (url != null && (url.startsWith("https://") || url.startsWith("http://")))
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Throwable ignored) {}
            });
        }

        @JavascriptInterface
        public String getUpdateSource() { return manifestUrl(); }

        @JavascriptInterface
        public boolean setUpdateSource(final String url) {
            try {
                String u = url != null ? url.trim() : "";
                if (!u.startsWith("https://")) return false;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString(KEY_MANIFEST_URL, u).apply();
                return true;
            } catch (Throwable e) { return false; }
        }

        @JavascriptInterface
        public void clearUpdateSource() {
            try {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .remove(KEY_MANIFEST_URL).apply();
            } catch (Throwable ignored) {}
        }

        /** 齿轮设置打开/关闭时网页通知：打开期间自动更新弹窗不遮挡输入框。 */
        @JavascriptInterface
        public void setUpdateUiOpen(boolean open) { updateUiOpen = open; }

        @JavascriptInterface
        public void showChangelog() { runOnUiThread(() -> MainActivity.this.showChangelog()); }


        /** 系统分享文本汇总（保留兼容）。 */
        @JavascriptInterface
        public void shareText(final String text) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(i, "分享记工汇总"));
                } catch (Throwable ignored) {}
            });
        }

        /** 分享 PDF 工资表：网页生成 PDF 后传 base64，原生存一份到「下载」
         *  文件夹（MediaStore，无需危险权限），再弹系统分享面板发送。 */
        @JavascriptInterface
        public void sharePdf(final String name, final String base64) {
            new Thread(() -> {
                final String fileName = safePdfName(name);
                boolean savedDownloads = false;
                try {
                    byte[] bytes = decodePdf(base64);
                    savedDownloads = savePdfBytes(fileName, bytes);
                    final boolean saved = savedDownloads;
                    runOnUiThread(() -> {
                        toast(saved ? "PDF 已保存到「下载」文件夹：" + fileName
                                : "PDF 已生成：" + fileName);
                        try {
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType("application/pdf");
                            i.putExtra(Intent.EXTRA_STREAM, pdfCacheUri(fileName));
                            i.putExtra(Intent.EXTRA_SUBJECT, fileName);
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(i, "分享 PDF 工资表"));
                        } catch (Throwable e) {
                            toast("打开分享失败，PDF 已在下载文件夹：" + fileName);
                        }
                    });
                } catch (Throwable e) {
                    runOnUiThread(() -> toast("PDF 生成失败，请重试"));
                }
            }).start();
        }

        /** 批量分享多份 PDF（v1.0.18 班组长批量生成员工 PDF）：
         *  入参 JSON 数组 [{name, base64}, ...]，逐份存「下载」文件夹
         *  （同名由系统去重加 (1)，不覆盖旧文件），再用
         *  ACTION_SEND_MULTIPLE 一次分享全部；单份失败不中断其余。 */
        @JavascriptInterface
        public void sharePdfs(final String json) {
            new Thread(() -> {
                java.util.ArrayList<Uri> uris = new java.util.ArrayList<>();
                java.util.ArrayList<String> names = new java.util.ArrayList<>();
                int failed = 0, savedCount = 0;
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(json);
                    for (int k = 0; k < arr.length(); k++) {
                        try {
                            org.json.JSONObject o = arr.getJSONObject(k);
                            String fileName = safePdfName(o.optString("name", "记工.pdf"));
                            byte[] bytes = decodePdf(o.getString("base64"));
                            if (savePdfBytes(fileName, bytes)) savedCount++;
                            uris.add(pdfCacheUri(fileName));
                            names.add(fileName);
                        } catch (Throwable e) { failed++; }
                    }
                } catch (Throwable e) {
                    runOnUiThread(() -> toast("PDF 生成失败，请重试"));
                    return;
                }
                final int doneCount = uris.size(), failCount = failed, saved = savedCount;
                runOnUiThread(() -> {
                    if (doneCount == 0) { toast("PDF 生成失败，请重试"); return; }
                    toast("已保存 " + saved + " 份 PDF 到「下载」文件夹"
                            + (failCount > 0 ? "，失败 " + failCount + " 份" : ""));
                    try {
                        Intent i;
                        if (doneCount == 1) {
                            i = new Intent(Intent.ACTION_SEND);
                            i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                        } else {
                            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                            ClipData clip = ClipData.newUri(getContentResolver(),
                                    "员工工时 PDF", uris.get(0));
                            for (int k = 1; k < uris.size(); k++)
                                clip.addItem(new ClipData.Item(uris.get(k)));
                            i.setClipData(clip);
                        }
                        i.setType("application/pdf");
                        i.putExtra(Intent.EXTRA_SUBJECT,
                                doneCount == 1 ? names.get(0) : doneCount + " 份员工工时 PDF");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "分享员工工时 PDF"));
                    } catch (Throwable e) {
                        toast("打开分享失败，PDF 已在下载文件夹");
                    }
                });
            }).start();
        }


        /** 分享 Excel 记工表（v1.0.56 安卓、v1.0.58 双系统）：网页生成 .xlsx 后传 base64，
         *  原生存一份到「下载」文件夹，再弹系统分享面板发送。
         *  MIME 为 xlsx 官方类型，WPS/微信可直接打开。 */
        private static final String XLSX_MIME =
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

        @JavascriptInterface
        public void shareExcel(final String name, final String base64) {
            new Thread(() -> {
                final String fileName = safeExcelName(name);
                try {
                    byte[] bytes = decodeExcel(base64);
                    final boolean saved = saveExcelBytes(fileName, bytes);
                    runOnUiThread(() -> {
                        toast(saved ? "Excel 已保存到「下载」文件夹：" + fileName
                                : "Excel 已生成：" + fileName);
                        try {
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType(XLSX_MIME);
                            i.putExtra(Intent.EXTRA_STREAM, excelCacheUri(fileName));
                            i.putExtra(Intent.EXTRA_SUBJECT, fileName);
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(i, "分享 Excel 记工表"));
                        } catch (Throwable e) {
                            toast("打开分享失败，Excel 已在下载文件夹：" + fileName);
                        }
                    });
                } catch (Throwable e) {
                    runOnUiThread(() -> toast("Excel 生成失败，请重试"));
                }
            }).start();
        }

        /** 每月一份 Excel 时多文件一次分享，单份失败不中断其余。 */
        @JavascriptInterface
        public void shareExcels(final String json) {
            new Thread(() -> {
                java.util.ArrayList<Uri> uris = new java.util.ArrayList<>();
                java.util.ArrayList<String> names = new java.util.ArrayList<>();
                int failed = 0, savedCount = 0;
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(json);
                    for (int k = 0; k < arr.length(); k++) {
                        try {
                            org.json.JSONObject o = arr.getJSONObject(k);
                            String fileName = safeExcelName(o.optString("name", "记工.xlsx"));
                            byte[] bytes = decodeExcel(o.getString("base64"));
                            if (saveExcelBytes(fileName, bytes)) savedCount++;
                            uris.add(excelCacheUri(fileName));
                            names.add(fileName);
                        } catch (Throwable e) { failed++; }
                    }
                } catch (Throwable e) {
                    runOnUiThread(() -> toast("Excel 生成失败，请重试"));
                    return;
                }
                final int doneCount = uris.size(), failCount = failed, saved = savedCount;
                runOnUiThread(() -> {
                    if (doneCount == 0) { toast("Excel 生成失败，请重试"); return; }
                    toast("已保存 " + saved + " 份 Excel 到「下载」文件夹"
                            + (failCount > 0 ? "，失败 " + failCount + " 份" : ""));
                    try {
                        Intent i;
                        if (doneCount == 1) {
                            i = new Intent(Intent.ACTION_SEND);
                            i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                        } else {
                            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                            ClipData clip = ClipData.newUri(getContentResolver(),
                                    "记工 Excel", uris.get(0));
                            for (int k = 1; k < uris.size(); k++)
                                clip.addItem(new ClipData.Item(uris.get(k)));
                            i.setClipData(clip);
                        }
                        i.setType(XLSX_MIME);
                        i.putExtra(Intent.EXTRA_SUBJECT,
                                doneCount == 1 ? names.get(0) : doneCount + " 份记工 Excel");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "分享 Excel 记工表"));
                    } catch (Throwable e) {
                        toast("打开分享失败，Excel 已在下载文件夹");
                    }
                });
            }).start();
        }

        private String safeExcelName(String name) {
            String safe = name == null ? "记工.xlsx"
                    : name.replaceAll("[\\\\/:*?\"<>|]", "").trim();
            if (safe.isEmpty()) safe = "记工.xlsx";
            if (!safe.toLowerCase(Locale.ROOT).endsWith(".xlsx")) safe += ".xlsx";
            return safe;
        }

        private byte[] decodeExcel(String base64) throws IOException {
            byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
            if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K')
                throw new IOException("not xlsx");
            return bytes;
        }

        private Uri excelCacheUri(String fileName) {
            return Uri.parse("content://com.xingchen.jigong.apkprovider/excel/"
                    + Uri.encode(fileName));
        }

        private boolean saveExcelBytes(String fileName, byte[] bytes) throws IOException {
            File dir = new File(getCacheDir(), "excel");
            if (!dir.exists()) dir.mkdirs();
            File cache = new File(dir, fileName);
            try (OutputStream os = new FileOutputStream(cache)) { os.write(bytes); }
            boolean savedDownloads = false;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                    v.put(MediaStore.Downloads.MIME_TYPE, XLSX_MIME);
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri uri = getContentResolver().insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            if (os != null) { os.write(bytes); savedDownloads = true; }
                        }
                    }
                } else {
                    File dl = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    File f = new File(dl, fileName);
                    for (int n = 1; f.exists(); n++) {
                        f = new File(dl, fileName.replaceAll("\\.xlsx$",
                                " (" + n + ").xlsx"));
                    }
                    try (OutputStream os = new FileOutputStream(f)) {
                        os.write(bytes); savedDownloads = true;
                    }
                }
            } catch (Throwable ignored) {}
            return savedDownloads;
        }

        private String safePdfName(String name) {
            String safe = name == null ? "记工.pdf"
                    : name.replaceAll("[\\\\/:*?\"<>|]", "").trim();
            if (safe.isEmpty()) safe = "记工.pdf";
            if (!safe.toLowerCase(Locale.ROOT).endsWith(".pdf")) safe += ".pdf";
            return safe;
        }

        private byte[] decodePdf(String base64) throws IOException {
            byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
            if (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P')
                throw new IOException("not pdf");
            return bytes;
        }

        private Uri pdfCacheUri(String fileName) {
            return Uri.parse("content://com.xingchen.jigong.apkprovider/pdf/"
                    + Uri.encode(fileName));
        }

        /** 缓存副本供分享（经 ApkProvider 以 content:// 授权读）+
         *  存一份到下载文件夹；返回下载文件夹是否存成功。 */
        private boolean savePdfBytes(String fileName, byte[] bytes) throws IOException {
            File dir = new File(getCacheDir(), "pdf");
            if (!dir.exists()) dir.mkdirs();
            File cache = new File(dir, fileName);
            try (OutputStream os = new FileOutputStream(cache)) { os.write(bytes); }
            boolean savedDownloads = false;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                    v.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri uri = getContentResolver().insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            if (os != null) { os.write(bytes); savedDownloads = true; }
                        }
                    }
                } else {
                    File dl = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    File f = new File(dl, fileName);
                    for (int n = 1; f.exists(); n++) {
                        f = new File(dl, fileName.replaceAll("\\.pdf$",
                                " (" + n + ").pdf"));
                    }
                    try (OutputStream os = new FileOutputStream(f)) {
                        os.write(bytes); savedDownloads = true;
                    }
                }
            } catch (Throwable ignored) {}
            return savedDownloads;
        }

        @JavascriptInterface
        public void saveFile(final String name, final String text) {
            new Thread(() -> {
                boolean ok = false;
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                        v.put(MediaStore.Downloads.MIME_TYPE, name.endsWith(".json") ? "application/json" : "text/plain");
                        Uri uri = getContentResolver().insert(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                        if (uri != null) {
                            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                                if (os != null) {
                                    os.write(text.getBytes(StandardCharsets.UTF_8));
                                    ok = true;
                                }
                            }
                        }
                    } else {
                        File f = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name);
                        try (OutputStream os = new FileOutputStream(f)) {
                            os.write(text.getBytes(StandardCharsets.UTF_8));
                            ok = true;
                        }
                    }
                } catch (Throwable ignored) {}
                final boolean done = ok;
                runOnUiThread(() -> toast(done ? "存档已保存到「下载」文件夹" : "存档保存失败"));
            }).start();
        }

        /** 自动备份（v1.0.15）：完整备份 JSON 写「下载」文件夹固定文件，
         *  MediaStore 同名覆盖更新（已有则截断重写并删掉多余副本，
         *  新建用 IS_PENDING 保证不产生一堆副本）；结果回调 JS 静默记录状态。 */
        @JavascriptInterface
        public void autoBackup(final String name, final String text) {
            new Thread(() -> {
                boolean ok = writeDownloadsAutoBackup(name, text);
                reportAutoBackup(ok, "下载文件夹", false);
            }).start();
        }

        /** 选备份文件夹：系统 SAF 目录选择器，结果经 __backupDirPicked 回 JS。 */
        @JavascriptInterface
        public void pickBackupDir() {
            runOnUiThread(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
                    // 初始定位到 Documents：根目录/「下载」本身系统不让选，
                    // 落在可选区域减少「选不中」；用户进入子文件夹后需点
                    // 底部「使用此文件夹」再点「允许」（弹窗里已写明步骤）。
                    if (Build.VERSION.SDK_INT >= 26) {
                        try {
                            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                                    DocumentsContract.buildDocumentUri(
                                            "com.android.externalstorage.documents",
                                            "primary:Documents"));
                        } catch (Throwable ignored) {}
                    }
                    startActivityForResult(intent, REQ_BACKUP_DIR);
                } catch (Throwable e) {
                    toast("打开文件夹选择器失败");
                }
            });
        }

        /** 选备份保存位置（v1.0.23）：ACTION_CREATE_DOCUMENT 让用户选位置
         *  并创建「记工自动备份.json」，绕开安卓顶层文件夹选择限制
         *  （Documents/根目录子文件夹在小米上也选不中）。结果经
         *  __backupFilePicked 回 JS，持久授权该文件 URI。 */
        @JavascriptInterface
        public void pickBackupFile() {
            runOnUiThread(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_TITLE, "记工自动备份.json");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    // 不设 EXTRA_INITIAL_URI：v1.0.23 设 primary:Download 在小米上
                    // 落到空白根目录、无文件夹可进；不设则系统选择器正常浏览全部目录。
                    startActivityForResult(intent, REQ_BACKUP_FILE);
                } catch (Throwable e) {
                    reportBackupDirPickFailed("打开保存位置选择失败，请重试");
                }
            });
        }

        /** v1.0.24 内置文件夹浏览器：列任意目录子文件夹（需所有文件访问权限，
         *  没授权返回 needPermission 让 JS 引导去系统设置打开开关）。
         *  系统选择器在小米上锁死（根目录空白/文件夹选不中），故自建浏览。 */
        @JavascriptInterface
        public String listStorageDir(String path) {
            try {
                org.json.JSONObject out = new org.json.JSONObject();
                File root = Environment.getExternalStorageDirectory();
                File dir = (path == null || path.isEmpty()) ? root : new File(path);
                if (!dir.isDirectory()) dir = root;
                out.put("path", dir.getAbsolutePath());
                File parent = dir.getParentFile();
                out.put("parent", (parent != null && !dir.equals(root)) ? parent.getAbsolutePath() : "");
                boolean granted = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
                out.put("needPermission", !granted);
                org.json.JSONArray dirs = new org.json.JSONArray();
                if (granted) {
                    File[] kids = dir.listFiles();
                    java.util.List<File> list = new java.util.ArrayList<>();
                    if (kids != null) for (File k : kids) if (k.isDirectory()) list.add(k);
                    list.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                    for (File k : list) {
                        org.json.JSONObject d = new org.json.JSONObject();
                        d.put("name", k.getName());
                        d.put("path", k.getAbsolutePath());
                        dirs.put(d);
                    }
                }
                out.put("dirs", dirs);
                return out.toString();
            } catch (Throwable e) { return ""; }
        }

        @JavascriptInterface
        public boolean makeStorageDir(String parent, String name) {
            try {
                if (name == null || name.trim().isEmpty() || name.contains("/") || name.contains("..")) return false;
                File d = new File(parent, name.trim());
                return d.isDirectory() || d.mkdirs();
            } catch (Throwable e) { return false; }
        }

        @JavascriptInterface
        public void requestAllFilesAccess() {
            runOnUiThread(() -> {
                try {
                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                } catch (Throwable e) {
                    try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                    catch (Throwable ignored) { toast("打开权限设置失败，请到系统设置里搜索「所有文件访问」"); }
                }
            });
        }

        /** 自动备份写任意选定目录；权限收回/目录被删时回退下载文件夹并标记。 */
        @JavascriptInterface
        public void autoBackupToPath(final String dirPath, final String name, final String text) {
            new Thread(() -> {
                String place = null;
                try {
                    File dir = new File(dirPath);
                    if (!dir.isDirectory()) dir.mkdirs();
                    File f = new File(dir, name);
                    try (OutputStream os = new FileOutputStream(f, false)) {
                        os.write(text.getBytes(StandardCharsets.UTF_8));
                    }
                    if (f.isFile() && f.length() > 0) place = dirPath;
                } catch (Throwable ignored) {}
                if (place != null) reportAutoBackup(true, place, false);
                else {
                    boolean ok = writeDownloadsAutoBackup(name, text);
                    reportAutoBackup(ok, "下载文件夹", true);
                }
            }).start();
        }

        @JavascriptInterface
        public String readAutoBackupFromPath(String dirPath) {
            try {
                File f = new File(new File(dirPath), "记工自动备份.json");
                if (f.isFile()) {
                    try (InputStream is = new java.io.FileInputStream(f)) { return readAll(is); }
                }
            } catch (Throwable ignored) {}
            return "";
        }

        /** 自动备份覆写自定义备份文件；文件被删/授权失效时回退下载文件夹并标记。 */
        @JavascriptInterface
        public void autoBackupToFile(final String fileUri, final String name, final String text) {
            new Thread(() -> {
                String place = null;
                try {
                    Uri uri = Uri.parse(fileUri);
                    boolean granted = false;
                    for (UriPermission perm : getContentResolver().getPersistedUriPermissions()) {
                        if (perm.getUri().equals(uri) && perm.isWritePermission()) {
                            granted = true; break;
                        }
                    }
                    if (granted) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                            if (os != null) {
                                os.write(text.getBytes(StandardCharsets.UTF_8));
                                place = fileDisplayName(uri);
                            }
                        }
                    }
                } catch (Throwable ignored) {}
                if (place != null) {
                    reportAutoBackup(true, place, false);
                } else {
                    boolean ok = writeDownloadsAutoBackup(name, text);
                    reportAutoBackup(ok, "下载文件夹", true);
                }
            }).start();
        }

        /** 从自定义备份文件读自动备份；读不到返回空串（JS 再回退下载文件夹）。 */
        @JavascriptInterface
        public String readAutoBackupFromFile(String fileUri) {
            try (InputStream is = getContentResolver().openInputStream(Uri.parse(fileUri))) {
                if (is != null) return readAll(is);
            } catch (Throwable ignored) {}
            return "";
        }

        /** 自动备份到自定义文件夹（旧版 tree URI 兼容）；目录被删/授权失效时回退下载文件夹并标记。 */
        @JavascriptInterface
        public void autoBackupToDir(final String dirUri, final String name, final String text) {
            new Thread(() -> {
                String place = null;
                try { place = writeTreeAutoBackup(Uri.parse(dirUri), name, text); }
                catch (Throwable ignored) {}
                if (place != null) {
                    reportAutoBackup(true, place, false);
                } else {
                    boolean ok = writeDownloadsAutoBackup(name, text);
                    reportAutoBackup(ok, "下载文件夹", true);
                }
            }).start();
        }

        /** 从自定义备份文件夹读自动备份；读不到返回空串（JS 再回退下载文件夹）。 */
        @JavascriptInterface
        public String readAutoBackupFromDir(String dirUri) {
            try {
                Uri treeUri = Uri.parse(dirUri);
                Uri child = findTreeChild(treeUri, "记工自动备份.json");
                if (child == null) return "";
                try (InputStream is = getContentResolver().openInputStream(child)) {
                    if (is != null) return readAll(is);
                }
            } catch (Throwable ignored) {}
            return "";
        }

        private void reportAutoBackup(final boolean ok, final String place,
                                      final boolean customFailed) {
            runOnUiThread(() -> {
                if (webView != null) webView.evaluateJavascript(
                        "window.__autoBackupResult && window.__autoBackupResult("
                                + ok + "," + JSONObject.quote(place) + "," + customFailed + ")",
                        null);
            });
        }

        /** 写 SAF 目录内固定备份文件：同名截断覆盖并删多余副本，不产生副本；
         *  成功返回目录显示名，失败返回 null。 */
        private String writeTreeAutoBackup(Uri treeUri, String name, String text) {
            try {
                boolean granted = false;
                for (UriPermission perm : getContentResolver().getPersistedUriPermissions()) {
                    if (perm.getUri().equals(treeUri) && perm.isWritePermission()) {
                        granted = true; break;
                    }
                }
                if (!granted) return null;
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                Uri existing = findTreeChild(treeUri, name, true);
                Uri target = existing;
                if (target == null) {
                    String docId = DocumentsContract.getTreeDocumentId(treeUri);
                    Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    target = DocumentsContract.createDocument(
                            getContentResolver(), parent, "application/json", name);
                }
                if (target == null) return null;
                try (OutputStream os = getContentResolver().openOutputStream(target, "wt")) {
                    if (os == null) return null;
                    os.write(bytes);
                }
                return treeDisplayName(treeUri);
            } catch (Throwable t) {
                return null;
            }
        }

        private Uri findTreeChild(Uri treeUri, String name) {
            return findTreeChild(treeUri, name, false);
        }

        /** 在 SAF 目录里按文件名找子文档；deleteExtras 时删掉同名多余副本。 */
        private Uri findTreeChild(Uri treeUri, String name, boolean deleteExtras) {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
            Uri found = null;
            try (Cursor c = getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                if (c == null) return null;
                while (c.moveToNext()) {
                    if (!name.equals(c.getString(1))) continue;
                    Uri u = DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(0));
                    if (found == null) found = u;
                    else if (deleteExtras) {
                        try { DocumentsContract.deleteDocument(getContentResolver(), u); }
                        catch (Throwable ignored) {}
                    }
                }
            }
            return found;
        }

        /** 写「下载」文件夹固定备份文件（MediaStore 同名覆盖），成功返回 true。 */
        private boolean writeDownloadsAutoBackup(String name, String text) {
                boolean ok = false;
                try {
                    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                    if (Build.VERSION.SDK_INT >= 29) {
                        Uri existing = null;
                        try (Cursor c = getContentResolver().query(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                new String[]{MediaStore.Downloads._ID},
                                MediaStore.Downloads.DISPLAY_NAME + "=?",
                                new String[]{name}, null)) {
                            if (c != null) {
                                while (c.moveToNext()) {
                                    Uri u = Uri.withAppendedPath(
                                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                            String.valueOf(c.getLong(0)));
                                    if (existing == null) existing = u;
                                    else { try { getContentResolver().delete(u, null, null); }
                                           catch (Throwable ignored) {} }
                                }
                            }
                        }
                        if (existing != null) {
                            try (OutputStream os = getContentResolver()
                                    .openOutputStream(existing, "wt")) {
                                if (os != null) { os.write(bytes); ok = true; }
                            }
                        } else {
                            ContentValues v = new ContentValues();
                            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                            v.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                            v.put(MediaStore.Downloads.RELATIVE_PATH,
                                    Environment.DIRECTORY_DOWNLOADS);
                            v.put(MediaStore.Downloads.IS_PENDING, 1);
                            Uri uri = getContentResolver().insert(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                            if (uri != null) {
                                try (OutputStream os = getContentResolver()
                                        .openOutputStream(uri)) {
                                    if (os != null) { os.write(bytes); ok = true; }
                                }
                                ContentValues done = new ContentValues();
                                done.put(MediaStore.Downloads.IS_PENDING, 0);
                                getContentResolver().update(uri, done, null, null);
                            }
                        }
                    } else {
                        File f = new File(getExternalFilesDir(
                                Environment.DIRECTORY_DOWNLOADS), name);
                        try (OutputStream os = new FileOutputStream(f)) {
                            os.write(bytes); ok = true;
                        }
                    }
                } catch (Throwable ignored) {}
                return ok;
        }

        /** 从自动备份恢复：读「下载」文件夹固定备份文件内容，读不到返回空串。 */
        @JavascriptInterface
        public String readAutoBackup() {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    try (Cursor c = getContentResolver().query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            new String[]{MediaStore.Downloads._ID},
                            MediaStore.Downloads.DISPLAY_NAME + "=?",
                            new String[]{"记工自动备份.json"}, null)) {
                        if (c != null && c.moveToFirst()) {
                            Uri u = Uri.withAppendedPath(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    String.valueOf(c.getLong(0)));
                            try (InputStream is = getContentResolver().openInputStream(u)) {
                                if (is != null) return readAll(is);
                            }
                        }
                    }
                } else {
                    File f = new File(getExternalFilesDir(
                            Environment.DIRECTORY_DOWNLOADS), "记工自动备份.json");
                    if (f.exists()) {
                        try (InputStream is = new java.io.FileInputStream(f)) {
                            return readAll(is);
                        }
                    }
                }
            } catch (Throwable ignored) {}
            return "";
        }

        private String readAll(InputStream is) throws IOException {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8.name());
        }
    }
}
