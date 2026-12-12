package live.hifjur.detectbrowser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ActivityManager;
import android.app.DownloadManager;
import android.app.ProgressDialog;
import android.content.ContentValues;
import android.provider.MediaStore;
import android.util.Base64;
import android.graphics.BitmapFactory;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.webkit.MimeTypeMap;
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

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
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
    private int dedicatedCloneId = 0; // >0 = this window is Clone N (separate home-screen icon)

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
        if (Build.VERSION.SDK_INT >= 33) {
            try { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2001); }
            catch (Exception ignored) {}
        }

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
        tabsBtn.setOnLongClickListener(v -> { createCloneShortcut(); return true; });

        dedicatedCloneId = getIntent() != null ? getIntent().getIntExtra("clone_id", 0) : 0;
        if (dedicatedCloneId > 0) {
            // Separate Clone N browser (own home-screen icon + own profile/task)
            setTitle("Clone " + dedicatedCloneId);
            try { setTaskDescription(new ActivityManager.TaskDescription(
                    "Clone " + dedicatedCloneId,
                    BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher))); }
            catch (Exception ignored) {}
            String savedUrl = getSharedPreferences("clones", MODE_PRIVATE)
                    .getString("url_" + dedicatedCloneId, "https://yinso.ai/");
            addTab("Clone " + dedicatedCloneId, "clone_" + dedicatedCloneId, false, savedUrl);
        } else {
            restoreTabs();
            if (tabs.isEmpty()) {
                String start = getIntent() != null ? getIntent().getDataString() : null;
                addTab("Normal", null, false,
                        start != null && start.startsWith("http") ? start : "https://yinso.ai/");
            }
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
        if ("test_upload".equals(mode)) {
            cur().web.loadDataWithBaseURL(null,
                "<html><body><h2>Upload test</h2><input id=f type=file accept='audio/*'></body></html>",
                "text/html", "utf-8", null);
            cur().web.postDelayed(() -> cur().web.evaluateJavascript(
                "document.getElementById('f').click()", null), 1500);
        }
        else if ("test_download".equals(mode)) {
            download(cur(), "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3", "audio/mpeg");
        }
        else if ("clone".equals(mode)) createCloneShortcut();
        else if ("incognito".equals(mode)) newCloneTab(true);
        intent.removeExtra("mode");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        int cid = intent.getIntExtra("clone_id", 0);
        if (cid > 0 && cid != dedicatedCloneId) {
            // Open that clone as its own tab/profile in this window if reused
            for (int i = 0; i < tabs.size(); i++) {
                if (("clone_" + cid).equals(tabs.get(i).profileName)) { switchTo(i); return; }
            }
            String savedUrl = getSharedPreferences("clones", MODE_PRIVATE)
                    .getString("url_" + cid, "https://yinso.ai/");
            addTab("Clone " + cid, "clone_" + cid, false, savedUrl);
            switchTo(tabs.size() - 1);
            return;
        }
        handleModeIntent(intent);
    }

    // ---------- Clone home-screen icons (Clone 1, Clone 2, ... unlimited) ----------
    private void createCloneShortcut() {
        SharedPreferences sp = getSharedPreferences("clones", MODE_PRIVATE);
        int n = sp.getInt("counter", 0) + 1;
        sp.edit().putInt("counter", n).apply();
        cloneCounter = Math.max(cloneCounter, n);
        String label = "Clone " + n;
        boolean pinned = false;
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                ShortcutManager sm = getSystemService(ShortcutManager.class);
                if (sm != null && sm.isRequestPinShortcutSupported()) {
                    Intent launch = new Intent(this, MainActivity.class);
                    launch.setAction(Intent.ACTION_VIEW);
                    launch.putExtra("clone_id", n);
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    ShortcutInfo info = new ShortcutInfo.Builder(this, "clone_" + n)
                            .setShortLabel(label)
                            .setLongLabel(label + " — alada browser, alada account")
                            .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                            .setIntent(launch)
                            .build();
                    pinned = sm.requestPinShortcut(info, null);
                }
            } catch (Exception ignored) {}
        }
        // Open the new clone right away too (own profile), icon stays on home screen
        addTab(label, "clone_" + n, false, "https://yinso.ai/");
        switchTo(tabs.size() - 1);
        Toast.makeText(this, pinned
                        ? label + " home screen-e jog korte chaile OK/Add tap koro — pore icon theke alada browser khulbe"
                        : label + " khulse. Home screen icon-er jonno launcher support lage (Android 8+)",
                Toast.LENGTH_LONG).show();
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
        Button bClone = new Button(this); bClone.setText("＋ Clone icon");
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
        bClone.setOnClickListener(v -> { dlg.dismiss(); createCloneShortcut(); });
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
        if (dedicatedCloneId > 0) {
            try {
                if (!tabs.isEmpty()) {
                    String u = tabs.get(0).web.getUrl();
                    if (u != null) getSharedPreferences("clones", MODE_PRIVATE).edit()
                            .putString("url_" + dedicatedCloneId, u).apply();
                }
            } catch (Exception ignored) {}
            return;
        }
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
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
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
                // Robust chooser: ACTION_OPEN_DOCUMENT */* (Vivo/OEM file managers
                // often refuse narrow audio/* GET_CONTENT intents, so upload never opened)
                ArrayList<String> mimes = new ArrayList<>();
                try {
                    String[] accept = params.getAcceptTypes();
                    if (accept != null) for (String a : accept) {
                        if (a == null) continue;
                        a = a.trim().toLowerCase(Locale.US);
                        if (a.isEmpty()) continue;
                        if (a.startsWith(".")) {
                            String m = MimeTypeMap.getSingleton()
                                    .getMimeTypeFromExtension(a.substring(1));
                            if (m != null) mimes.add(m);
                        } else if (a.contains("/")) mimes.add(a);
                    }
                } catch (Exception ignored) {}
                boolean multiple = params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                Intent[] tries = new Intent[3];
                Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                open.addCategory(Intent.CATEGORY_OPENABLE);
                open.setType("*/*");
                if (!mimes.isEmpty())
                    open.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0]));
                if (multiple) open.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                tries[0] = open;
                Intent get = new Intent(Intent.ACTION_GET_CONTENT);
                get.addCategory(Intent.CATEGORY_OPENABLE);
                get.setType("*/*");
                if (!mimes.isEmpty())
                    get.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0]));
                if (multiple) get.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                tries[1] = Intent.createChooser(get, "Audio/file beche nao");
                Intent any = new Intent(Intent.ACTION_GET_CONTENT);
                any.addCategory(Intent.CATEGORY_OPENABLE);
                any.setType("*/*");
                tries[2] = Intent.createChooser(any, "Audio/file beche nao");
                for (Intent it : tries) {
                    try { startActivityForResult(it, FILE_REQ); return true; }
                    catch (Exception ignored) {}
                }
                fileCallback = null;
                callback.onReceiveValue(null);
                Toast.makeText(MainActivity.this, "File manager khula jay nai", Toast.LENGTH_LONG).show();
                return true;
            }
        });

        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onAudio(String url) { maybeMedia(t, url); }
            @JavascriptInterface
            public void onBlobData(String name, String dataUrl) { saveDataUrl(name, dataUrl); }
            @JavascriptInterface
            public void onBlobError(String msg) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "Download hoy nai: " + msg, Toast.LENGTH_LONG).show());
            }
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
        if (url.startsWith("blob:") || url.startsWith("data:audio")) {
            t.currentAudio = url;
            runOnUiThread(() -> { if (tabs.indexOf(t) == active) updateBadge(); });
            return;
        }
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
        // v1.5: in-app downloader. DownloadManager silently failed on Yinso/CDN
        // (no Referer, signed-URL/redirect + notification issues) — fetch ourselves
        // with the tab's cookies/UA/Referer, show progress, save to Downloads.
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            String name = "audio-" + System.currentTimeMillis() + ".mp3";
            if (url.startsWith("data:")) { saveDataUrl(name, url); return; }
            Toast.makeText(this, "Download shuru...", Toast.LENGTH_SHORT).show();
            t.web.evaluateJavascript(
                "(function(){fetch(" + org.json.JSONObject.quote(url) + ")" +
                ".then(r=>r.blob()).then(b=>{var fr=new FileReader();" +
                "fr.onload=function(){HifjurDetect.onBlobData('" + name + "',fr.result)};" +
                "fr.onerror=function(){HifjurDetect.onBlobError('blob read fail')};" +
                "fr.readAsDataURL(b)}).catch(e=>HifjurDetect.onBlobError(''+e))})();", null);
            return;
        }
        String pageUrl = t.web.getUrl();
        String ua = t.web.getSettings().getUserAgentString();
        ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("Download hoitese");
        pd.setMessage(URLUtil.guessFileName(url, null, mime));
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(true);
        pd.show();
        final boolean[] cancelled = {false};
        pd.setOnCancelListener(d -> cancelled[0] = true);
        new Thread(() -> {
            try {
                String cur = url;
                HttpURLConnection conn = null;
                for (int hop = 0; hop < 6; hop++) {
                    conn = (HttpURLConnection) new URL(cur).openConnection();
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(20000);
                    conn.setReadTimeout(30000);
                    conn.setRequestProperty("User-Agent", ua);
                    conn.setRequestProperty("Accept", "*/*");
                    conn.setRequestProperty("Accept-Encoding", "identity");
                    if (pageUrl != null) conn.setRequestProperty("Referer", pageUrl);
                    String cookies = t.cookies.getCookie(cur);
                    if (cookies != null) conn.setRequestProperty("Cookie", cookies);
                    int code = conn.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = conn.getHeaderField("Location");
                        if (loc == null) break;
                        cur = new URL(new URL(cur), loc).toString();
                        conn.disconnect();
                        continue;
                    }
                    if (code != 200) throw new IOException("Server " + code + " dilo");
                    break;
                }
                String name = URLUtil.guessFileName(cur,
                        conn.getHeaderField("Content-Disposition"), mime);
                if (name == null || !name.contains(".")) name = "audio-" + System.currentTimeMillis() + ".mp3";
                final String fname = name;
                runOnUiThread(() -> pd.setMessage(fname));
                long total = conn.getContentLengthLong();
                OutputStream out = openDownloadStream(fname, mime);
                InputStream in = new BufferedInputStream(conn.getInputStream());
                byte[] buf = new byte[65536];
                long done = 0; int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancelled[0]) { in.close(); out.close(); throw new IOException("cancel"); }
                    out.write(buf, 0, n);
                    done += n;
                    if (total > 0) {
                        int pct = (int) (done * 100 / total);
                        runOnUiThread(() -> pd.setProgress(pct));
                    }
                }
                in.close(); out.flush(); out.close();
                finishDownload(fname, done);
                final long doneBytes = done;
                runOnUiThread(() -> { pd.dismiss();
                    Toast.makeText(this, "Download hoise: Downloads/" + fname
                        + " (" + (doneBytes / 1024) + " KB)", Toast.LENGTH_LONG).show(); });
            } catch (Exception e) {
                runOnUiThread(() -> { pd.dismiss();
                    Toast.makeText(this, "Download hoy nai: " + e.getMessage()
                        + " — gaan abar bajaiya try koro", Toast.LENGTH_LONG).show(); });
            }
        }).start();
    }

    private Uri pendingDownloadUri;
    private OutputStream openDownloadStream(String name, String mime) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime != null ? mime : "audio/mpeg");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            pendingDownloadUri = getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (pendingDownloadUri == null) throw new IOException("Downloads khula jay nai");
            OutputStream out = getContentResolver().openOutputStream(pendingDownloadUri);
            if (out == null) throw new IOException("Downloads lekha jay nai");
            return out;
        }
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (!dir.exists()) dir.mkdirs();
        return new FileOutputStream(new File(dir, name));
    }

    private void finishDownload(String name, long bytes) {
        if (Build.VERSION.SDK_INT >= 29 && pendingDownloadUri != null) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.IS_PENDING, 0);
            try { getContentResolver().update(pendingDownloadUri, cv, null, null); }
            catch (Exception ignored) {}
            pendingDownloadUri = null;
        }
    }

    private void saveDataUrl(String name, String dataUrl) {
        new Thread(() -> {
            try {
                int comma = dataUrl.indexOf(',');
                String b64 = comma >= 0 ? dataUrl.substring(comma + 1) : dataUrl;
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                OutputStream out = openDownloadStream(name, "audio/mpeg");
                out.write(bytes); out.flush(); out.close();
                finishDownload(name, bytes.length);
                runOnUiThread(() -> Toast.makeText(this,
                    "Download hoise: Downloads/" + name + " (" + (bytes.length / 1024) + " KB)",
                    Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                    "Download hoy nai: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQ && fileCallback != null) {
            Uri[] result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            if ((result == null || result.length == 0) && resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    result = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < result.length; i++)
                        result[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            if (result != null) for (Uri u : result) {
                try { getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
            }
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
