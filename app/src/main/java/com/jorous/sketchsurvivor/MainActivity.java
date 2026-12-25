package com.jorous.sketchsurvivor;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;
import java.io.*;

public class MainActivity extends Activity {
    private static final int CHOOSER = 1, MEDIA = 2, GEO = 3, STORE = 4;
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private PermissionRequest media;
    private GeolocationPermissions.Callback geo;
    private String geoOrigin;
    private File pending, last;
    private String pendingMime, lastMime;
    private OutputStream out;

    // Added to every page so that plain <a download> blob/data links also work.
    private static final String HOOK = "(function(){if(window.__h2a)return;"
      + "window.__h2a=function(u,n){fetch(u).then(function(r){return r.blob()}).then(function(b){"
      + "var B=AndroidBridge,S=393216,p=0;B.begin(n||'download');(function next(){"
      + "if(p>=b.size){B.end(b.type||'application/octet-stream');return}"
      + "var f=new FileReader();f.onload=function(){B.chunk(f.result.split(',')[1]);p+=S;next()};"
      + "f.readAsDataURL(b.slice(p,p+S))})()}).catch(function(e){AndroidBridge.fail(String(e))})};"
      + "function m(a){return a&&a.hasAttribute('download')&&/^(blob|data):/.test(a.href)}"
      + "var c=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){"
      + "if(m(this))__h2a(this.href,this.download);else c.call(this)};"
      + "document.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a');"
      + "if(m(a)){e.preventDefault();__h2a(a.href,a.download)}},true)})()";

    @Override
    protected void onCreate(Bundle state) {
        setTheme(R.style.AppTheme);
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        com.google.android.gms.ads.MobileAds.initialize(this, status -> runOnUiThread(this::loadAd));
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
            // Outside pages open in the browser, so they never get the bridge.
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (HOST.equals(r.getUrl().getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); }
                catch (Exception e) { toast("No app can open this link"); }
                return true;
            }
            @Override
            public void onPageFinished(WebView v, String url) { v.evaluateJavascript(HOOK, null); }
        });
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                web.evaluateJavascript("__h2a(" + org.json.JSONObject.quote(url) + ",'download')", null);
            } else {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
                catch (Exception e) { toast("Cannot download this link"); }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                try {
                    // createIntent() breaks on extensions such as ".zip", so fall back to any file.
                    Intent pick = p.createIntent();
                    String[] types = p.getAcceptTypes();
                    if (types.length != 1 || !types[0].contains("/")) pick.setType("*/*");
                    startActivityForResult(pick, CHOOSER);
                }
                catch (Exception e) { chooser = null; return false; }
                return true;
            }
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                if (!HOST.equals(r.getOrigin().getHost())) { r.deny(); return; }
                media = r;
                requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, MEDIA);
            }
            @Override
            public void onGeolocationPermissionsShowPrompt(String o, GeolocationPermissions.Callback cb) {
                geo = cb; geoOrigin = o;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, GEO);
            }
        });
        final android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        final int theme = Color.parseColor("#000000");
        root.setBackgroundColor(theme);
        root.addView(web);
        setContentView(root);
        // Android 15+ draws edge to edge: keep the page clear of bars, cutouts and the keyboard.
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, in) -> {
                android.graphics.Insets b = in.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return android.view.WindowInsets.CONSUMED;
            });
            int light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            double lum = .299 * Color.red(theme) + .587 * Color.green(theme) + .114 * Color.blue(theme);
            getWindow().getDecorView().post(() -> {
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) c.setSystemBarsAppearance(lum > 150 ? light : 0, light);
            });
        }
        // Android 16 no longer calls onBackPressed() for apps targeting API 36.
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                () -> { if (web.canGoBack()) web.goBack(); else finish(); });
        }
        web.loadUrl("https://" + HOST + "/assets/www/index.html");
    }

    private com.google.android.gms.ads.interstitial.InterstitialAd ad;
    private boolean adLoading;

    private void loadAd() {
        if (adLoading || ad != null || isDestroyed()) return;
        adLoading = true;
        com.google.android.gms.ads.interstitial.InterstitialAd.load(this, "ca-app-pub-3940256099942544/1033173712",
            new com.google.android.gms.ads.AdRequest.Builder().build(),
            new com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback() {
                @Override
                public void onAdLoaded(com.google.android.gms.ads.interstitial.InterstitialAd loaded) {
                    ad = loaded; adLoading = false;
                }
                @Override
                public void onAdFailedToLoad(com.google.android.gms.ads.LoadAdError e) { adLoading = false; }
            });
    }

    private void showAd() {
        if (ad == null) { loadAd(); return; }
        ad.setFullScreenContentCallback(new com.google.android.gms.ads.FullScreenContentCallback() {
            @Override
            public void onAdDismissedFullScreenContent() { loadAd(); }
            @Override
            public void onAdFailedToShowFullScreenContent(com.google.android.gms.ads.AdError e) { loadAd(); }
        });
        ad.show(this);
        ad = null;
    }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void toast(final String m) {
        runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show());
    }

    private class Bridge {
        @JavascriptInterface
        public void showInterstitialAd() { runOnUiThread(() -> showAd()); }
        @JavascriptInterface
        public void exitApp() { runOnUiThread(() -> finishAndRemoveTask()); }
        @JavascriptInterface
        public synchronized void begin(String name) {
            try {
                File dir = new File(getCacheDir(), "shared");
                dir.mkdirs();
                last = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
                out = new FileOutputStream(last);
            } catch (IOException e) { fail(e.getMessage()); }
        }
        @JavascriptInterface
        public synchronized void chunk(String b64) {
            try { if (out != null) out.write(Base64.decode(b64, Base64.DEFAULT)); }
            catch (Exception e) { fail(e.getMessage()); }
        }
        @JavascriptInterface
        public synchronized void end(String mime) {
            if (out == null) return;
            try { out.close(); out = null; } catch (IOException e) { fail(e.getMessage()); return; }
            lastMime = mime;
            if (Build.VERSION.SDK_INT < 29 && !has(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                pending = last; pendingMime = mime;
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, STORE);
            } else save(last, mime);
        }
        @JavascriptInterface
        public synchronized void fail(String why) {
            try { if (out != null) out.close(); } catch (IOException ignored) { }
            out = null;
            toast("Save failed: " + why);
        }
        @JavascriptInterface
        public void shareLast() {
            if (last == null) { toast("Nothing to share yet"); return; }
            Uri u = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", last);
            Intent i = new Intent(Intent.ACTION_SEND).setType(lastMime)
                .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Share " + last.getName()));
        }
    }

    private void save(File src, String mime) {
        try (InputStream in = new FileInputStream(src)) {
            OutputStream o;
            Uri uri = null;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, src.getName());
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                o = getContentResolver().openOutputStream(uri);
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                dir.mkdirs();
                File dst = new File(dir, System.currentTimeMillis() + "-" + src.getName());
                o = new FileOutputStream(dst);
            }
            try (OutputStream to = o) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) to.write(buf, 0, n);
            }
            toast("Saved to Downloads: " + src.getName());
        } catch (Exception e) { toast("Save failed: " + e.getMessage()); }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] res) {
        if (code == MEDIA && media != null) {
            java.util.List<String> ok = new java.util.ArrayList<>();
            for (String r : media.getResources()) {
                if (r.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE) && has(Manifest.permission.CAMERA)) ok.add(r);
                if (r.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE) && has(Manifest.permission.RECORD_AUDIO)) ok.add(r);
            }
            if (ok.isEmpty()) media.deny(); else media.grant(ok.toArray(new String[0]));
            media = null;
        } else if (code == GEO && geo != null) {
            geo.invoke(geoOrigin, has(Manifest.permission.ACCESS_FINE_LOCATION)
                || has(Manifest.permission.ACCESS_COARSE_LOCATION), false);
            geo = null;
        } else if (code == STORE && pending != null) {
            if (has(Manifest.permission.WRITE_EXTERNAL_STORAGE)) save(pending, pendingMime);
            else toast("Storage permission denied; file not saved");
            pending = null;
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == CHOOSER && chooser != null) {
            chooser.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            chooser = null;
        }
        super.onActivityResult(code, result, data);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
