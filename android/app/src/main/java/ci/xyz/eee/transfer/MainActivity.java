package ci.xyz.eee.transfer;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Environment;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Collections;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceResponse;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

public class MainActivity extends Activity {
    // 同一个互传服务的三个入口：主域名走 Cloudflare，源站不走。
    // 安卓网络曾拦 Cloudflare 入口（QUIC/连接重置），所以打不开要自动换下一个，
    // 并记住上次能打开的入口，下次直接用它。
    private static final String[] START_URLS = {
            "https://eee.xyz.ci/",
            "https://ygmgfc15-node-js-pairdrop.apps-5.websson.cloud/",
            "https://eee-pairdrop.zhengwei10001.workers.dev/"
    };
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final long LOAD_TIMEOUT_MS = 12000;

    private WebView webView;
    private ProgressBar progressBar;
    private ValueCallback<Uri[]> filePathCallback;
    private int urlIndex = 0;
    private boolean pageLoaded = false;
    private boolean pageFailed = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // 分享菜单进来的文件/文字，网页通过 AndroidShare 桥分片读取后发送
    private final List<Uri> sharedUris = new ArrayList<>();
    private String sharedText = "";

    private void handleShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        sharedUris.clear();
        sharedText = "";
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        CharSequence subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT);
        if (text != null) sharedText = text.toString();
        else if (subject != null) sharedText = subject.toString();
        try {
            if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (list != null) sharedUris.addAll(list);
            } else {
                Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (uri != null) sharedUris.add(uri);
            }
        } catch (Exception ignored) {
        }
        if (!sharedUris.isEmpty() || !sharedText.isEmpty()) {
            Toast.makeText(this, "已收到分享内容，打开互传确认发送", Toast.LENGTH_SHORT).show();
        }
    }

    // JS 桥在后台线程被调用，WebView.getUrl() 只能在主线程读，
    // 后台线程读会失败/返回空，导致 listInstalledApps 永远返回 []（网页卡“正在读取”）。
    // 改为页面加载时在主线程记下当前域名，桥只读这个变量。
    private volatile String currentHost = "";

    private boolean isAllowedShareHost() {
        String host = currentHost;
        return "eee.xyz.ci".equals(host)
                || "ygmgfc15-node-js-pairdrop.apps-5.websson.cloud".equals(host)
                || "eee-pairdrop.zhengwei10001.workers.dev".equals(host);
    }

    private class ShareBridge {
        @JavascriptInterface
        public String getSharedMeta() {
            if (!isAllowedShareHost()) return "null";
            try {
                if (sharedUris.isEmpty() && sharedText.isEmpty()) return "null";
                JSONObject meta = new JSONObject();
                meta.put("text", sharedText);
                JSONArray files = new JSONArray();
                for (Uri uri : sharedUris) {
                    JSONObject f = new JSONObject();
                    String name = "分享文件";
                    long size = 0;
                    try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                        if (c != null && c.moveToFirst()) {
                            int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                            int si = c.getColumnIndex(OpenableColumns.SIZE);
                            if (ni >= 0 && c.getString(ni) != null) name = c.getString(ni);
                            if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                        }
                    } catch (Exception ignored) {
                    }
                    String type = getContentResolver().getType(uri);
                    f.put("name", name);
                    f.put("type", type == null ? "" : type);
                    f.put("size", size);
                    files.put(f);
                }
                meta.put("files", files);
                return meta.toString();
            } catch (Exception e) {
                return "null";
            }
        }

        @JavascriptInterface
        public String readChunkBase64(int index, long offset, int length) {
            if (!isAllowedShareHost() || index < 0 || index >= sharedUris.size()) return "";
            int len = Math.max(1, Math.min(length, 262144));
            try (InputStream in = getContentResolver().openInputStream(sharedUris.get(index))) {
                if (in == null) return "";
                long skipped = 0;
                while (skipped < offset) {
                    long n = in.skip(offset - skipped);
                    if (n <= 0) break;
                    skipped += n;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int remain = len;
                while (remain > 0) {
                    int n = in.read(buf, 0, Math.min(buf.length, remain));
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    remain -= n;
                }
                return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void clearShared() {
            sharedUris.clear();
            sharedText = "";
        }
    }

    // 软件互传（像快牙）：列全部已装 App，网页勾选后分片读取 APK 发送。
    // 只允许互传三个入口域名调用，和分享桥同一道门。
    private class AppsBridge {
        private File[] appParts(String packageName) {
            try {
                ApplicationInfo info = getPackageManager().getApplicationInfo(packageName, 0);
                List<File> parts = new ArrayList<>();
                if (info.sourceDir != null) parts.add(new File(info.sourceDir));
                if (info.splitSourceDirs != null) {
                    for (String split : info.splitSourceDirs) parts.add(new File(split));
                }
                return parts.toArray(new File[0]);
            } catch (Exception e) {
                return new File[0];
            }
        }

        private String iconBase64(Drawable icon) {
            try {
                int size = 48;
                Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bmp);
                icon.setBounds(0, 0, size, size);
                icon.draw(canvas);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
                bmp.recycle();
                return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            }
        }

        private volatile String lastError = "";

        @JavascriptInterface
        public String ping() { return "2.0"; }

        @JavascriptInterface
        public String lastAppsError() { return lastError; }

        // 1.5 彻底修卡“正在读取”：旧版一次读几百个图标转 base64 + 逐个查版本，
        // 老手机上桥调用长时间不返回，网页就一直转圈。新版名单先出：
        // 一次 getInstalledPackages 拿全部（名字/版本/路径），不带图标，
        // 图标由网页出列表后再逐个懒加载 getAppIcon。任何异常都记原因并返回空，
        // 绝不无限挂住。
        private String buildAppListJson() {
            if (!isAllowedShareHost()) { lastError = "域名不对：" + currentHost; return "[]"; }
            try {
                PackageManager pm = getPackageManager();
                List<PackageInfo> pkgs = pm.getInstalledPackages(0);
                JSONArray arr = new JSONArray();
                for (PackageInfo pi : pkgs) {
                  try {
                    ApplicationInfo info = pi.applicationInfo;
                    if (info == null || info.sourceDir == null) continue;
                    File base = new File(info.sourceDir);
                    if (!base.exists()) continue;
                    JSONObject a = new JSONObject();
                    CharSequence label = info.loadLabel(pm);
                    a.put("label", label == null ? info.packageName : label.toString());
                    a.put("packageName", info.packageName);
                    a.put("versionName", pi.versionName == null ? "" : pi.versionName);
                    boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            && (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                    a.put("system", system);
                    JSONArray partArr = new JSONArray();
                    long total = 0;
                    JSONObject bp = new JSONObject();
                    bp.put("name", base.getName()); bp.put("size", base.length());
                    total += base.length(); partArr.put(bp);
                    if (info.splitSourceDirs != null) {
                        for (String sp : info.splitSourceDirs) {
                            File f = new File(sp);
                            JSONObject part = new JSONObject();
                            part.put("name", f.getName()); part.put("size", f.length());
                            total += f.length(); partArr.put(part);
                        }
                    }
                    a.put("parts", partArr);
                    a.put("size", total);
                    a.put("icon", "");
                    arr.put(a);
                  } catch (Throwable ignored) {}
                }
                List<JSONObject> sorted = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) sorted.add(arr.getJSONObject(i));
                Collections.sort(sorted, (x, y) -> {
                    int sx = x.optBoolean("system") ? 1 : 0;
                    int sy = y.optBoolean("system") ? 1 : 0;
                    if (sx != sy) return sx - sy;
                    return x.optString("label").compareToIgnoreCase(y.optString("label"));
                });
                JSONArray out = new JSONArray();
                for (JSONObject a : sorted) out.put(a);
                lastError = "";
                return out.toString();
            } catch (Throwable e) {
                lastError = String.valueOf(e);
                return "[]";
            }
        }

        @JavascriptInterface
        public String listInstalledApps() { return buildAppListJson(); }

        // 异步版：后台线程读，读完回调网页，网页不会被桥调用堵住，
        // 超时兜底在网页侧（8秒没回调就显示原因+重试）。
        @JavascriptInterface
        public void listInstalledAppsAsync() {
            new Thread(() -> {
                String json = buildAppListJson();
                String err = lastError;
                handler.post(() -> {
                    try {
                        webView.evaluateJavascript(
                            "window.__appsListDone&&window.__appsListDone("
                            + JSONObject.quote(json) + "," + JSONObject.quote(err) + ")", null);
                    } catch (Throwable ignored) {}
                });
            }).start();
        }

        @JavascriptInterface
        public String getAppIcon(String packageName) {
            if (!isAllowedShareHost() || packageName == null) return "";
            try {
                return iconBase64(getPackageManager().getApplicationIcon(packageName));
            } catch (Throwable e) { return ""; }
        }

        private File installFile;
        private FileOutputStream installOut;
        @JavascriptInterface
        public boolean beginInstall(String name) {
            if (!isAllowedShareHost()) return false;
            try {
                String safe = (name == null ? "app.apk" : name).replaceAll("[^A-Za-z0-9._-]", "_");
                if (!safe.toLowerCase().endsWith(".apk")) safe += ".apk";
                File dir = new File(getCacheDir(), "install"); dir.mkdirs();
                installFile = new File(dir, safe);
                installOut = new FileOutputStream(installFile);
                return true;
            } catch (Exception e) { return false; }
        }
        @JavascriptInterface
        public boolean appendInstallChunk(String b64) {
            if (installOut == null || b64 == null) return false;
            try { installOut.write(Base64.decode(b64, Base64.DEFAULT)); return true; }
            catch (Exception e) { return false; }
        }
        @JavascriptInterface
        public boolean finishInstall() {
            try {
                if (installOut != null) { installOut.close(); installOut = null; }
                if (installFile == null || !installFile.exists() || installFile.length() == 0) return false;
                Uri uri = new Uri.Builder().scheme("content")
                    .authority("ci.xyz.eee.transfer.install")
                    .appendPath(installFile.getName()).build();
                Intent it = new Intent(Intent.ACTION_VIEW);
                it.setDataAndType(uri, "application/vnd.android.package-archive");
                it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                handler.post(() -> { try { startActivity(it); } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "安装打不开，去下载文件夹点文件安装", Toast.LENGTH_LONG).show(); } });
                return true;
            } catch (Exception e) { return false; }
        }

        // partIndex: -1 = 主 APK，0.. = 分包 APK（split），和网页约定一致
        @JavascriptInterface
        public String readAppChunkBase64(String packageName, int partIndex, long offset, int length) {
            if (!isAllowedShareHost() || packageName == null) return "";
            File[] parts = appParts(packageName);
            int idx = partIndex + 1;
            if (idx < 0 || idx >= parts.length) return "";
            int len = Math.max(1, Math.min(length, 262144));
            try (InputStream in = new FileInputStream(parts[idx])) {
                long skipped = 0;
                while (skipped < offset) {
                    long n = in.skip(offset - skipped);
                    if (n <= 0) break;
                    skipped += n;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int remain = len;
                while (remain > 0) {
                    int n = in.read(buf, 0, Math.min(buf.length, remain));
                    if (n < 0) break;
                    out.write(buf, 0, n);
                    remain -= n;
                }
                return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            }
        }
    }

    private final Runnable loadTimeout = () -> {
        if (!pageLoaded) {
            tryNextUrl();
        }
    };

    private void loadStartUrl() {
        SharedPreferences prefs = getSharedPreferences("transfer", MODE_PRIVATE);
        urlIndex = prefs.getInt("working_url_index", 0);
        if (urlIndex < 0 || urlIndex >= START_URLS.length) {
            urlIndex = 0;
        }
        pageLoaded = false;
        pageFailed = false;
        String h = Uri.parse(START_URLS[urlIndex]).getHost();
        if (h != null) currentHost = h;
        webView.loadUrl(START_URLS[urlIndex]);
        handler.removeCallbacks(loadTimeout);
        handler.postDelayed(loadTimeout, LOAD_TIMEOUT_MS);
    }

    private void tryNextUrl() {
        handler.removeCallbacks(loadTimeout);
        if (urlIndex + 1 >= START_URLS.length) {
            Toast.makeText(this, "三个入口都打不开，换个网络再试", Toast.LENGTH_LONG).show();
            return;
        }
        urlIndex++;
        pageLoaded = false;
        pageFailed = false;
        Toast.makeText(this, "这个入口打不开，自动换备用入口", Toast.LENGTH_SHORT).show();
        webView.loadUrl(START_URLS[urlIndex]);
        handler.postDelayed(loadTimeout, LOAD_TIMEOUT_MS);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        webView = new WebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 8);
        root.addView(progressBar, progressParams);
        setContentView(root);
        handleShareIntent(getIntent());

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        // UA 标识：网页靠它认出「在 App 里打开」；旧版 App 没标识又没桥时
        // 网页会误报网页版。带版本号，网页能提示装的是不是最新版。
        settings.setUserAgentString(settings.getUserAgentString() + " HooTransferAndroid/2.0");
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        webView.addJavascriptInterface(new ShareBridge(), "AndroidShare");
        webView.addJavascriptInterface(new AppsBridge(), "AndroidApps");

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                String scheme = url.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme) || "blob".equals(scheme) || "data".equals(scheme)) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                pageLoaded = false;
                if (url != null) {
                    String h = Uri.parse(url).getHost();
                    if (h != null) currentHost = h;
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null) {
                    String h = Uri.parse(url).getHost();
                    if (h != null) currentHost = h;
                }
                if (pageFailed || url == null || !url.startsWith(START_URLS[urlIndex])) {
                    return;
                }
                pageLoaded = true;
                handler.removeCallbacks(loadTimeout);
                // 记住这次能打开的入口，下次直接用它
                for (int i = 0; i < START_URLS.length; i++) {
                    if (url != null && url.startsWith(START_URLS[i])) {
                        getSharedPreferences("transfer", MODE_PRIVATE)
                                .edit().putInt("working_url_index", i).apply();
                        urlIndex = i;
                        break;
                    }
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && !pageLoaded) {
                    pageFailed = true;
                    tryNextUrl();
                }
            }

            // 入口返回 5xx（Cloudflare/源站故障页）也算打不开，自动换备用入口；
            // 4xx 不换（密码页等正常响应不能误判）。
            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (request.isForMainFrame() && !pageLoaded && errorResponse.getStatusCode() >= 500) {
                    pageFailed = true;
                    tryNextUrl();
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 100 ? ProgressBar.GONE : ProgressBar.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(intent, "选择要发送的文件"), FILE_CHOOSER_REQUEST);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "打不开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setMimeType(mimeType);
            request.addRequestHeader("User-Agent", userAgent);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) {
                request.addRequestHeader("Cookie", cookies);
            }
            request.setTitle(fileName);
            request.setDescription("互传正在接收文件");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager != null) {
                manager.enqueue(request);
                Toast.makeText(this, "正在保存到下载文件夹", Toast.LENGTH_SHORT).show();
            }
        });

        if (savedInstanceState == null) {
            loadStartUrl();
        } else {
            webView.restoreState(savedInstanceState);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
        // 已在运行中收到分享：刷新页面让网页取走分享内容
        if ((!sharedUris.isEmpty() || !sharedText.isEmpty()) && webView != null) {
            webView.reload();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST && filePathCallback != null) {
            Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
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
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
