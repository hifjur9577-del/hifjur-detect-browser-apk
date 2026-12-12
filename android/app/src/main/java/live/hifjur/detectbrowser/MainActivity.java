package live.hifjur.detectbrowser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.content.Intent;
import android.net.Uri;
import android.webkit.ValueCallback;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {
    private WebView web;
    private EditText address;
    private Button detectBtn;
    private ProgressBar progress;
    private volatile String currentAudio = null;
    private ValueCallback<Uri[]> fileCallback;
    private static final int FILE_REQ = 1001;

    private static final String[] EXT = {".mp3", ".m4a", ".wav", ".ogg", ".aac", ".flac"};

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        bar.setGravity(Gravity.CENTER_VERTICAL);

        Button back = navBtn("◀");
        Button fwd = navBtn("▶");
        Button reload = navBtn("↻");
        address = new EditText(this);
        address.setHint("Website link likho / paste koro");
        address.setSingleLine(true);
        address.setTextSize(14);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        GradientDrawable addrBg = new GradientDrawable();
        addrBg.setColor(Color.rgb(241, 243, 244));
        addrBg.setCornerRadius(dp(24));
        address.setBackground(addrBg);
        address.setPadding(dp(14), dp(8), dp(14), dp(8));
        Button go = navBtn("→");
        go.setTextColor(Color.WHITE);
        GradientDrawable goBg = new GradientDrawable();
        goBg.setColor(Color.rgb(255, 122, 0));
        goBg.setShape(GradientDrawable.OVAL);
        go.setBackground(goBg);

        bar.addView(back);
        bar.addView(fwd);
        bar.addView(reload);
        bar.addView(address, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(go);
        root.addView(bar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3)));

        FrameLayout frame = new FrameLayout(this);
        web = new WebView(this);
        frame.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        detectBtn = new Button(this);
        detectBtn.setText("⬇");
        detectBtn.setTextSize(26);
        detectBtn.setTextColor(Color.WHITE);
        GradientDrawable fab = new GradientDrawable();
        fab.setColor(Color.rgb(255, 122, 0));
        fab.setShape(GradientDrawable.OVAL);
        detectBtn.setBackground(fab);
        detectBtn.setElevation(dp(8));
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(64), dp(64));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.setMargins(0, 0, dp(18), dp(90));
        frame.addView(detectBtn, fabLp);

        root.addView(frame, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(false);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                progress.setProgress(p);
                progress.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(intent, FILE_REQ);
                } catch (Exception e) {
                    Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                    fallback.setType("*/*");
                    fallback.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(Intent.createChooser(fallback, "File beche nao"), FILE_REQ);
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onAudio(String url) { maybeMedia(url); }
        }, "HifjurDetect");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl() == null ? "" : req.getUrl().toString();
                maybeMedia(url);
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (url.startsWith("http://") || url.startsWith("https://")) return false;
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap fav) {
                currentAudio = null;
                runOnUiThread(() -> updateBadge());
                address.setText(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                address.setText(url);
                CookieManager.getInstance().flush();
                view.evaluateJavascript(
                    "(function(){if(window.__hifjurHook)return;window.__hifjurHook=1;" +
                    "document.addEventListener('play',function(e){var t=e.target;" +
                    "if(t&&t.tagName==='AUDIO'&&t.currentSrc&&window.HifjurDetect)" +
                    "HifjurDetect.onAudio(t.currentSrc);},true);})();", null);
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                download(url, mime);
            }
        });

        back.setOnClickListener(v -> { if (web.canGoBack()) web.goBack(); });
        fwd.setOnClickListener(v -> { if (web.canGoForward()) web.goForward(); });
        reload.setOnClickListener(v -> web.reload());
        go.setOnClickListener(v -> loadAddress());
        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                loadAddress();
                return true;
            }
            return false;
        });
        detectBtn.setOnClickListener(v -> showMediaList());

        String start = getIntent() != null ? getIntent().getDataString() : null;
        web.loadUrl(start != null && start.startsWith("http") ? start : "https://yinso.ai/");
    }

    private Button navBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(dp(42));
        b.setMinimumWidth(dp(42));
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void loadAddress() {
        String t = address.getText().toString().trim();
        if (t.isEmpty()) return;
        if (!t.contains(".") || t.contains(" ")) {
            t = "https://www.google.com/search?q=" + Uri.encode(t);
        } else if (!t.startsWith("http://") && !t.startsWith("https://")) {
            t = "https://" + t;
        }
        currentAudio = null;
        updateBadge();
        web.loadUrl(t);
    }

    private void maybeMedia(String url) {
        if (url == null) return;
        String low = url.toLowerCase(Locale.US);
        int q = low.indexOf('?');
        String path = q >= 0 ? low.substring(0, q) : low;
        for (String e : EXT) {
            if (path.endsWith(e)) {
                if (!url.equals(currentAudio)) {
                    currentAudio = url;
                    runOnUiThread(this::updateBadge);
                }
                return;
            }
        }
    }

    private void updateBadge() {
        detectBtn.setText(currentAudio == null ? "⬇" : "⬇\n1");
        detectBtn.setTextSize(currentAudio == null ? 26 : 15);
    }

    private void showMediaList() {
        String url = currentAudio;
        if (url == null) {
            Toast.makeText(this, "Ekhono gaan detect hoy nai — gaan bajao, tarpor abar tap koro",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String name = URLUtil.guessFileName(url, null, null);
        new AlertDialog.Builder(this)
                .setTitle("Audio download (1)")
                .setItems(new String[]{name}, (d, which) -> download(url, null))
                .setNegativeButton("Bondho", null)
                .show();
    }

    private void download(String url, String mime) {
        try {
            String name = URLUtil.guessFileName(url, null, mime);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(name);
            req.setDescription("Hifjur Detect Browser");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) req.addRequestHeader("Cookie", cookies);
            req.addRequestHeader("User-Agent", web.getSettings().getUserAgentString());
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            dm.enqueue(req);
            Toast.makeText(this, "Download shuru: " + name, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Download hoy nai: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQ && fileCallback != null) {
            Uri[] result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }
}
