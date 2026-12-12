package live.hifjur.detectbrowser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {

    private static class Tab {
        WebView web;
        String label;
        String profileName;   // null = default profile
        boolean incognito;
        volatile String currentAudio = null;
        CookieManager cookies;
    }

    private final ArrayList<Tab> tabs = new ArrayList<>();
    private int active = 0;
    private boolean multiProfile = false;
    private int cloneCounter = 0;

    private FrameLayout frame;
    private EditText address;
    private Button detectBtn;
    private Button tabsBtn;
    private ProgressBar progress;
    private ValueCallback<Uri[]> fileCallback;
    private static final int FILE_REQ = 1001;
    private static final String[] EXT = {".mp3", ".m4a", ".wav", ".ogg", ".aac", ".flac"};

    private Tab cur() { return tabs.get(active); }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        multiProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);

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
        tabsBtn = navBtn("Tab 1");
        tabsBtn.setTextSize(13);
        GradientDrawable tabBg = new GradientDrawable();
        tabBg.setColor(Color.rgb(33, 33, 33));
        tabBg.setCornerRadius(dp(18));
        tabsBtn.setBackground(tabBg);
        tabsBtn.setTextColor(Color.WHITE);
        tabsBtn.setPadding(dp(10), dp(8), dp(10), dp(8));

        bar.addView(back);
        bar.addView(fwd);
        bar.addView(reload);
        bar.addView(address, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(go);
        bar.addView(tabsBtn);
        root.addView(bar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3)));

        frame = new FrameLayout(this);
        root.addView(frame, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        detectBtn = new Button(this);
        detectBtn.setText("⬇");
        detectBtn.setTextSize(26);
        detectBtn.setTextColor(Color.WHITE);
        GradientDrawable fab = new GradientDrawable();
        fab.setColor(Color.rgb(255, 122, 0));
        fab.setShape(GradientDrawable.OVAL);
        detectBtn.setBackground(fab);
        detectBtn.setElevation(dp(8));
        detectBtn.setOnClickListener(v -> showMediaList());

        back.setOnClickListener(v -> { if (cur().web.canGoBack()) cur().web.goBack(); });
        fwd.setOnClickListener(v -> { if (cur().web.canGoForward()) cur().web.goForward(); });
        reload.setOnClickListener(v -> cur().web.reload());
        go.setOnClickListener(v -> loadAddress());
        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                loadAddress();
                return true;
            }
            return false;
        });
        tabsBtn.setOnClickListener(v -> showTabs());
        tabsBtn.setOnLongClickListener(v -> { newCloneTab(false); return true; });

        restoreTabs();
        if (tabs.isEmpty()) {
            String start = getIntent() != null ? getIntent().getDataString() : null;
            addTab("Normal", null, false,
                    start != null && start.startsWith("http") ? start : "https://yinso.ai/");
        }
        switchTo(0);
        handleModeIntent(getIntent());
        if (!multiProfile) {
            Toast.makeText(this, "Ei phone-e alada clone login support nai — tab hobe, kintu login share hobe",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void handleModeIntent(Intent intent) {
        if (intent == null) return;
        String mode = intent.getStringExtra("mode");
        if ("clone".equals(mode)) newCloneTab(false);
        else if ("incognito".equals(mode)) newCloneTab(true);
        intent.removeExtra("mode");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleModeIntent(intent);
    }

    // ---------- Tabs ----------
    private Tab addTab(String label, String profileName, boolean incognito, String url) {
        Tab t = new Tab();
        t.label = label;
        t.profileName = profileName;
        t.incognito = incognito;
        t.web = new WebView(this);
        t.cookies = CookieManager.getInstance();
        if (multiProfile && profileName != null) {
            try {
                WebViewCompat.setProfile(t.web, profileName);
                Profile p = ProfileStore.getInstance().getOrCreateProfile(profileName);
                t.cookies = p.getCookieManager();
            } catch (Exception e) {
                t.profileName = null;
            }
        }
        configure(t);
        if (url != null) t.web.loadUrl(url);
        tabs.add(t);
        saveTabs();
        return t;
    }

    private void switchTo(int i) {
        if (i < 0 || i >= tabs.size()) return;
        active = i;
        frame.removeAllViews();
        frame.addView(cur().web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(64), dp(64));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.setMargins(0, 0, dp(18), dp(90));
        frame.addView(detectBtn, fabLp);
        String u = cur().web.getUrl();
        address.setText(u == null ? "" : u);
        tabsBtn.setText((cur().incognito ? "🕶 " : "") + "Tab " + tabs.size());
        updateBadge();
        saveTabs();
    }

    private void closeTab(int i) {
        if (tabs.size() <= 1) {
            Toast.makeText(this, "Shesh tab bondho kora jabe na", Toast.LENGTH_SHORT).show();
            return;
        }
        Tab t = tabs.remove(i);
        frame.removeView(t.web);
        t.web.stopLoading();
        t.web.destroy();
        if (t.incognito && multiProfile && t.profileName != null) {
            try { ProfileStore.getInstance().deleteProfile(t.profileName); } catch (Exception ignored) {}
        }
        if (active >= tabs.size()) active = tabs.size() - 1;
        switchTo(active);
    }

    private void showTabs() {
        ArrayList<String> names = new ArrayList<>();
        for (int i = 0; i < tabs.size(); i++) {
            Tab t = tabs.get(i);
            String u = t.web.getUrl();
            names.add((i == active ? "● " : "○ ") + t.label
                    + (u == null ? "" : "\n" + u));
        }
        ListView list = new ListView(this);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button bNormal = new Button(this); bNormal.setText("＋ Normal");
        Button bClone = new Button(this); bClone.setText("＋ Clone");
        Button bIncog = new Button(this); bIncog.setText("🕶 Incognito");
        row.addView(bNormal, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(bClone, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(bIncog, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(row);
        box.addView(list);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Tabs (" + tabs.size() + ") — tap: khulo, lomba tap: bondho")
                .setView(box)
                .setNegativeButton("Bondho", null)
                .create();
        bNormal.setOnClickListener(v -> { dlg.dismiss();
            addTab("Normal " + (tabs.size() + 1), null, false, "https://yinso.ai/");
            switchTo(tabs.size() - 1); });
        bClone.setOnClickListener(v -> { dlg.dismiss(); newCloneTab(false); });
        bIncog.setOnClickListener(v -> { dlg.dismiss(); newCloneTab(true); });
        list.setOnItemClickListener((p, v, pos, id) -> { dlg.dismiss(); switchTo(pos); });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            dlg.dismiss();
            closeTab(pos);
            return true;
        });
        dlg.show();
    }

    private void newCloneTab(boolean incognito) {
        cloneCounter++;
        String profile = (incognito ? "incognito_" : "clone_") + System.currentTimeMillis();
        addTab(incognito ? "🕶 Incognito" : "Clone " + cloneCounter,
                profile, incognito, "https://yinso.ai/");
        switchTo(tabs.size() - 1);
        Toast.makeText(this, multiProfile
                        ? (incognito
                            ? "Incognito tab — notun account khulo, tab bondho korle login muche jabe"
                            : "Clone tab — ekhane alada account login thakbe, ager login-e haat porbe na")
                        : "Tab khulse, kintu ei phone-e login alada hobe na",
                Toast.LENGTH_LONG).show();
    }

    private void saveTabs() {
        try {
            SharedPreferences sp = getSharedPreferences("tabs", MODE_PRIVATE);
            StringBuilder sb = new StringBuilder();
            for (Tab t : tabs) {
                if (t.incognito) continue;
                String u = t.web.getUrl();
                sb.append(t.label).append("\t")
                  .append(t.profileName == null ? "" : t.profileName).append("\t")
                  .append(u == null ? "https://yinso.ai/" : u).append("\n");
            }
            sp.edit().putString("list", sb.toString()).putInt("clones", cloneCounter).apply();
        } catch (Exception ignored) {}
    }

    private void restoreTabs() {
        try {
            SharedPreferences sp = getSharedPreferences("tabs", MODE_PRIVATE);
            cloneCounter = sp.getInt("clones", 0);
            String list = sp.getString("list", "");
            if (list == null || list.isEmpty()) return;
            for (String line : list.split("\n")) {
                String[] p = line.split("\t", -1);
                if (p.length == 3) {
                    addTab(p[0], p[1].isEmpty() ? null : p[1], false, p[2]);
                }
            }
        } catch (Exception ignored) {}
    }

    // ---------- WebView setup ----------
    private void configure(Tab t) {
        WebView web = t.web;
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
        if (t.incognito) {
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);
            s.setSaveFormData(false);
        }

        t.cookies.setAcceptCookie(true);
        t.cookies.setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                if (tabs.indexOf(t) != active) return;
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
            public void onAudio(String url) { maybeMedia(t, url); }
        }, "HifjurDetect");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl() == null ? "" : req.getUrl().toString();
                maybeMedia(t, url);
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                return !(url.startsWith("http://") || url.startsWith("https://"));
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap fav) {
                t.currentAudio = null;
                runOnUiThread(() -> {
                    if (tabs.indexOf(t) == active) { address.setText(url); updateBadge(); }
                });
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (tabs.indexOf(t) == active) address.setText(url);
                t.cookies.flush();
                saveTabs();
                view.evaluateJavascript(
                    "(function(){if(window.__hifjurHook)return;window.__hifjurHook=1;" +
                    "document.addEventListener('play',function(e){var x=e.target;" +
                    "if(x&&x.tagName==='AUDIO'&&x.currentSrc&&window.HifjurDetect)" +
                    "HifjurDetect.onAudio(x.currentSrc);},true);})();", null);
            }
        });

        web.setDownloadListener((url, ua, cd, mime, len) -> download(t, url, mime));
    }

    // ---------- helpers ----------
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
        String txt = address.getText().toString().trim();
        if (txt.isEmpty()) return;
        if (!txt.contains(".") || txt.contains(" ")) {
            txt = "https://www.google.com/search?q=" + Uri.encode(txt);
        } else if (!txt.startsWith("http://") && !txt.startsWith("https://")) {
            txt = "https://" + txt;
        }
        cur().currentAudio = null;
        updateBadge();
        cur().web.loadUrl(txt);
    }

    private void maybeMedia(Tab t, String url) {
        if (url == null) return;
        String low = url.toLowerCase(Locale.US);
        int q = low.indexOf('?');
        String path = q >= 0 ? low.substring(0, q) : low;
        for (String e : EXT) {
            if (path.endsWith(e)) {
                if (!url.equals(t.currentAudio)) {
                    t.currentAudio = url;
                    runOnUiThread(() -> { if (tabs.indexOf(t) == active) updateBadge(); });
                }
                return;
            }
        }
    }

    private void updateBadge() {
        boolean has = !tabs.isEmpty() && cur().currentAudio != null;
        detectBtn.setText(has ? "⬇\n1" : "⬇");
        detectBtn.setTextSize(has ? 15 : 26);
    }

    private void showMediaList() {
        Tab t = cur();
        String url = t.currentAudio;
        if (url == null) {
            Toast.makeText(this, "Ekhono gaan detect hoy nai — gaan bajao, tarpor abar tap koro",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String name = URLUtil.guessFileName(url, null, null);
        new AlertDialog.Builder(this)
                .setTitle("Audio download (1)")
                .setItems(new String[]{name}, (d, which) -> download(t, url, null))
                .setNegativeButton("Bondho", null)
                .show();
    }

    private void download(Tab t, String url, String mime) {
        try {
            String name = URLUtil.guessFileName(url, null, mime);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(name);
            req.setDescription("Hifjur Detect Browser");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            String cookies = t.cookies.getCookie(url);
            if (cookies != null) req.addRequestHeader("Cookie", cookies);
            req.addRequestHeader("User-Agent", t.web.getSettings().getUserAgentString());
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
        if (!tabs.isEmpty() && cur().web.canGoBack()) cur().web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        for (Tab t : tabs) t.cookies.flush();
        saveTabs();
    }
}
