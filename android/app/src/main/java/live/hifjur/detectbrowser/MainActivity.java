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
        final java.util.ArrayDeque<String> debugReq = new java.util.ArrayDeque<>();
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
    private static final String[] EXT = {".mp3", ".m4a", ".wav", ".ogg", ".aac", ".flac", ".opus"};
    private OutputStream chunkOut; private String chunkName; private long chunkBytes;

    private Tab cur() { return tabs.get(active); }

    // v1.6 detection hooks: Alyven-style players often have NO .mp3 request —
    // audio arrives as fetch/XHR blob, WebAudio decodeAudioData, or MediaSource
    // (MSE/HLS) chunks. Hook all of those + createObjectURL + performance entries,
    // keep the actual Blob in-page so download works even if the URL is revoked.
    private static final String HOOK_JS =
        "(function(){if(window.__hifjurHook)return;window.__hifjurHook=1;" +
        "window.__hifjurStore=window.__hifjurStore||{};" +
        "function rep(u){try{if(u&&window.HifjurDetect)HifjurDetect.onAudio(''+u)}catch(e){}}" +
        "function isAudioUrl(u){u=(''+u).toLowerCase();return /\\.(mp3|m4a|wav|ogg|aac|flac|opus)(\\?|#|$)/.test(u)||((/audio|song|music|track|stream/.test(u))&&(/mp3|format=|type=audio|\\.m4a/.test(u)));}" +
        "try{var cou=URL.createObjectURL.bind(URL);URL.createObjectURL=function(o){var u=cou(o);try{if(o instanceof Blob&&o.size>10000){window.__hifjurStore[u]=o;if(o.type.indexOf('audio')===0)rep(u);}}catch(e){}return u;};}catch(e){}" +
        "try{var OA=window.Audio;window.Audio=function(src){var a=new OA(src);if(src){try{rep(new URL(src,location.href).href)}catch(e){rep(src)}}return a;};}catch(e){}" +
        "['play','loadedmetadata','canplay'].forEach(function(ev){document.addEventListener(ev,function(e){var x=e.target;if(x&&(x.tagName==='AUDIO'||x.tagName==='VIDEO')&&x.currentSrc)rep(x.currentSrc);},true);});" +
        "try{var of=window.fetch;window.fetch=function(input,init){var url=(typeof input==='string')?input:(input&&input.url);return of.apply(this,arguments).then(function(r){try{var ct=(r.headers.get('content-type')||'').toLowerCase();if(ct.indexOf('audio/')===0||ct.indexOf('video/')===0||ct.indexOf('octet-stream')>=0||isAudioUrl(url)){r.clone().blob().then(function(b){if(b.size>200000||(b.size>10000&&ct.indexOf('audio/')===0)){var k='stored:'+url;window.__hifjurStore[k]=b;rep(k);}}).catch(function(){});}}catch(e){}return r;});};}catch(e){}" +
        "try{var xo=XMLHttpRequest.prototype.open,xs=XMLHttpRequest.prototype.send;" +
        "XMLHttpRequest.prototype.open=function(m,u){this.__hurl=u;return xo.apply(this,arguments);};" +
        "XMLHttpRequest.prototype.send=function(){var x=this;x.addEventListener('load',function(){try{var ct=(x.getResponseHeader('content-type')||'').toLowerCase();if(ct.indexOf('audio/')===0||ct.indexOf('octet-stream')>=0||isAudioUrl(x.__hurl)){var b=null;if(x.response instanceof Blob)b=x.response;else if(x.response instanceof ArrayBuffer)b=new Blob([x.response],{type:ct||'audio/mpeg'});if(b&&(b.size>200000||(b.size>10000&&ct.indexOf('audio/')===0))){var k='stored:'+x.__hurl;window.__hifjurStore[k]=b;rep(k);}}}catch(e){}});return xs.apply(this,arguments);};}catch(e){}" +
        "try{if(window.MediaSource){var oms=MediaSource.prototype.addSourceBuffer;MediaSource.prototype.addSourceBuffer=function(mime){var sb=oms.call(this,mime);try{if((''+mime).indexOf('audio')>=0){sb.__hc=[];var oa=sb.appendBuffer.bind(sb);sb.appendBuffer=function(d){try{var u=(d instanceof ArrayBuffer)?new Uint8Array(d):new Uint8Array(d.buffer,d.byteOffset,d.byteLength);sb.__hc.push(u.slice());var tot=0;sb.__hc.forEach(function(c){tot+=c.length});if(tot>50000){window.__hifjurStore['mse:audio']=new Blob(sb.__hc,{type:'audio/mp4'});rep('mse:audio');}}catch(e){}return oa(d);};}}catch(e){}return sb;};}}catch(e){}" +
        "try{var AC=window.AudioContext||window.webkitAudioContext;if(AC){var od=AC.prototype.decodeAudioData;AC.prototype.decodeAudioData=function(buf){try{if(buf&&buf.byteLength>10000){window.__hifjurStore['webaudio:audio']=new Blob([buf.slice(0)],{type:'audio/mpeg'});rep('webaudio:audio');}}catch(e){}return od.apply(this,arguments);};}}catch(e){}" +
        "try{var d=Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype,'src');if(d&&d.set){Object.defineProperty(HTMLMediaElement.prototype,'src',{get:d.get,set:function(v){try{rep(new URL(v,location.href).href)}catch(e){rep(v)}return d.set.call(this,v);}});}}catch(e){}" +
        "try{var osa=Element.prototype.setAttribute;Element.prototype.setAttribute=function(k,v){try{if((''+k).toLowerCase()==='src'&&(this.tagName==='AUDIO'||this.tagName==='VIDEO'||this.tagName==='SOURCE'))rep(new URL(v,location.href).href);}catch(e){}return osa.apply(this,arguments);};}catch(e){}" +
        "try{var po=new PerformanceObserver(function(l){l.getEntries().forEach(function(en){if(en.initiatorType==='audio'||isAudioUrl(en.name))rep(en.name);});});po.observe({entryTypes:['resource']});}catch(e){}" +
        "window.__hifjurScan=function(){var f=null;document.querySelectorAll('audio,video').forEach(function(x){if(x.currentSrc)f=x.currentSrc;});" +
        "if(!f){try{performance.getEntriesByType('resource').forEach(function(en){if(en.initiatorType==='audio'||isAudioUrl(en.name))f=en.name;});}catch(e){}}" +
        "if(!f){var ks=Object.keys(window.__hifjurStore||{});if(ks.length)f=ks[ks.length-1];}" +
        "if(f)rep(f);return f||'';};" +
        "window.__hifjurDownloadStored=function(key,name){function send(blob){blob.arrayBuffer().then(function(ab){var u=new Uint8Array(ab);var CH=262144;var tot=Math.ceil(u.length/CH);if(!tot){HifjurDetect.onBlobError('empty file');return;}" +
        "for(var i=0;i<tot;i++){var str='';var part=u.subarray(i*CH,(i+1)*CH);for(var j=0;j<part.length;j+=8192)str+=String.fromCharCode.apply(null,part.subarray(j,j+8192));HifjurDetect.onBlobChunk(name,btoa(str),i===tot-1);}}).catch(function(e){HifjurDetect.onBlobError(''+e)});}" +
        "var b=window.__hifjurStore[key];if(b){send(b);return;}" +
        "fetch(key).then(function(r){return r.blob()}).then(send).catch(function(e){HifjurDetect.onBlobError(''+e)});};" +
        "})();";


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
        else if ("test_blob".equals(mode)) {
            // Blob-audio detect+download test: make a WAV blob in-page (no .mp3
            // request at all, like Alyven), play it, then download via stored blob.
            cur().web.loadDataWithBaseURL("https://example.com/",
                "<html><body><h2>Blob test</h2><script>" +
                "var sr=44100,n=sr*2,buf=new ArrayBuffer(44+n*2),v=new DataView(buf);" +
                "function ws(o,s){for(var i=0;i<s.length;i++)v.setUint8(o+i,s.charCodeAt(i))}" +
                "ws(0,'RIFF');v.setUint32(4,36+n*2,true);ws(8,'WAVEfmt ');v.setUint32(16,16,true);" +
                "v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,sr,true);" +
                "v.setUint32(28,sr*2,true);v.setUint16(32,2,true);v.setUint16(34,16,true);" +
                "ws(36,'data');v.setUint32(40,n*2,true);" +
                "for(var i=0;i<n;i++)v.setInt16(44+i*2,Math.sin(i/20)*12000,true);" +
                "var b=new Blob([buf],{type:'audio/wav'});var u=URL.createObjectURL(b);" +
                "var a=new Audio(u);a.play();" +
                "setTimeout(function(){if(window.__hifjurScan)__hifjurScan();" +
                "if(window.__hifjurDownloadStored)__hifjurDownloadStored(u,'hifjur-blob-test.wav');},3500);" +
                "</" + "script></body></html>",
                "text/html", "utf-8", null);
        }
        else if ("test_alyven".equals(mode)) {
            // Alyven-like: fetch arraybuffer (octet-stream, no .mp3 in URL) -> decodeAudioData
            cur().web.loadDataWithBaseURL("https://example.com/",
                "<html><body><h2>Alyven-like test</h2><script>" +
                "var sr=44100,n=sr*3,buf=new ArrayBuffer(44+n*2),v=new DataView(buf);" +
                "function ws(o,s){for(var i=0;i<s.length;i++)v.setUint8(o+i,s.charCodeAt(i))}" +
                "ws(0,'RIFF');v.setUint32(4,36+n*2,true);ws(8,'WAVEfmt ');v.setUint32(16,16,true);" +
                "v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,sr,true);" +
                "v.setUint32(28,sr*2,true);v.setUint16(32,2,true);v.setUint16(34,16,true);" +
                "ws(36,'data');v.setUint32(40,n*2,true);" +
                "for(var i=0;i<n;i++)v.setInt16(44+i*2,Math.sin(i/20)*12000,true);" +
                "var b=new Blob([buf],{type:'application/octet-stream'});var u=URL.createObjectURL(b);" +
                "fetch(u).then(function(r){return r.arrayBuffer()}).then(function(ab){" +
                "var ctx=new (window.AudioContext||window.webkitAudioContext)();" +
                "return ctx.decodeAudioData(ab);}).then(function(){" +
                "setTimeout(function(){if(window.__hifjurScan)__hifjurScan();" +
                "if(window.__hifjurDownloadStored)__hifjurDownloadStored('webaudio:audio','hifjur-alyven-test.mp3');},1500);" +
                "}).catch(function(e){document.body.innerHTML+='<p>ERR '+e+'</p>'});" +
                "</" + "script></body></html>",
                "text/html", "utf-8", null);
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
            public void onAudio(String url) {
                android.util.Log.i("HifjurDetect", "audio=" + url);
                maybeMedia(t, url);
            }
            @JavascriptInterface
            public synchronized void onBlobChunk(String name, String b64, boolean last) {
                try {
                    if (chunkOut == null || !name.equals(chunkName)) {
                        chunkName = name; chunkBytes = 0;
                        chunkOut = openDownloadStream(name, name.endsWith(".wav") ? "audio/wav" : name.endsWith(".m4a") ? "audio/mp4" : name.endsWith(".ogg") ? "audio/ogg" : "audio/mpeg");
                    }
                    byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                    chunkOut.write(bytes); chunkBytes += bytes.length;
                    if (last) {
                        chunkOut.flush(); chunkOut.close(); chunkOut = null;
                        finishDownload(name, chunkBytes);
                        final long done = chunkBytes;
                        runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            "Download hoise: Downloads/" + name + " (" + (done / 1024) + " KB)",
                            Toast.LENGTH_LONG).show());
                    }
                } catch (Exception e) {
                    try { if (chunkOut != null) chunkOut.close(); } catch (Exception ignored) {}
                    chunkOut = null;
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Download hoy nai: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }
            @JavascriptInterface
            public void onBlobData(String name, String dataUrl) { saveDataUrl(name, dataUrl); }
            @JavascriptInterface
            public void onBlobError(String msg) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "Download hoy nai: " + msg, Toast.LENGTH_LONG).show());
            }
        }, "HifjurDetect");

        // v1.7: true document_start hooks (all frames) — evaluateJavascript on
        // onPageStarted was too late for Alyven (player/fetch already ran).
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, HOOK_JS,
                        java.util.Collections.singleton("*"));
            }
        } catch (Exception ignored) {}

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl() == null ? "" : req.getUrl().toString();
                String method = req.getMethod() == null ? "GET" : req.getMethod();
                java.util.Map<String, String> h = req.getRequestHeaders();
                String range = h.get("Range"); if (range == null) range = h.get("range");
                String dest = h.get("Sec-Fetch-Dest");
                String accept = h.get("Accept");
                // debug ring: last requests, shown when detect fails (screenshot tells us)
                synchronized (t.debugReq) {
                    String short_ = url.length() > 110 ? url.substring(0, 110) : url;
                    t.debugReq.addLast(method + " " + short_
                            + (range != null ? " [Range]" : "")
                            + (dest != null ? " [" + dest + "]" : ""));
                    while (t.debugReq.size() > 14) t.debugReq.removeFirst();
                }
                maybeMedia(t, url);
                String low = url.toLowerCase(Locale.US);
                boolean staticAsset = low.contains(".js") || low.contains(".css")
                        || low.contains(".png") || low.contains(".jpg") || low.contains(".jpeg")
                        || low.contains(".gif") || low.contains(".svg") || low.contains(".webp")
                        || low.contains(".woff") || low.contains(".ico") || low.contains(".json")
                        || low.contains(".html");
                // HLS playlist/segments
                if (low.contains(".m3u8")) { setAudio(t, url); }
                // Media playback almost always sends Range (signed CDN, no extension):
                // proxy those (and audio-dest) GETs, sniff Content-Type, record if audio.
                boolean mediaLike = "audio".equals(dest) || "video".equals(dest)
                        || (accept != null && accept.contains("audio/"))
                        || (range != null && !staticAsset && !"image".equals(dest));
                if ("GET".equals(method) && mediaLike && url.startsWith("http")) {
                    WebResourceResponse proxied = proxySniff(t, url, h);
                    if (proxied != null) return proxied;
                }
                // API JSON may carry the real audio URL: proxy GET json-ish, parse, return as-is
                if ("GET".equals(method) && url.startsWith("http") && !staticAsset
                        && (low.contains("/api/") || low.contains("track") || low.contains("song"))
                        && accept != null && accept.contains("json")) {
                    WebResourceResponse proxied = proxyJsonScan(t, url, h);
                    if (proxied != null) return proxied;
                }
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
                view.evaluateJavascript(HOOK_JS, null);
                runOnUiThread(() -> {
                    if (tabs.indexOf(t) == active) { address.setText(url); updateBadge(); }
                });
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                // SPA hash route change (alyvenmusic #generator): hooks may be gone
                view.evaluateJavascript(HOOK_JS, null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (tabs.indexOf(t) == active) address.setText(url);
                t.cookies.flush();
                saveTabs();
                view.evaluateJavascript(HOOK_JS, null);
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


    private void setAudio(Tab t, String url) {
        if (url == null || url.equals(t.currentAudio)) return;
        t.currentAudio = url;
        android.util.Log.i("HifjurDetect", "audio=" + url);
        runOnUiThread(() -> { if (tabs.indexOf(t) == active) updateBadge(); });
    }

    // Forward a media-like GET ourselves so we can read Content-Type even when
    // the signed URL has no extension (Alyven). Returns null to let WebView load
    // normally if anything goes wrong.
    private WebResourceResponse proxySniff(Tab t, String url, java.util.Map<String, String> headers) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                String k = e.getKey();
                if (k.equalsIgnoreCase("Host") || k.equalsIgnoreCase("Content-Length")) continue;
                conn.setRequestProperty(k, e.getValue());
            }
            String cookies = t.cookies.getCookie(url);
            if (cookies != null) conn.setRequestProperty("Cookie", cookies);
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) { conn.disconnect(); return null; }
            String ct = conn.getContentType();
            String ctl = ct == null ? "" : ct.toLowerCase(Locale.US);
            long len = conn.getContentLengthLong();
            boolean audio = ctl.startsWith("audio/") || ctl.contains("mpegurl")
                    || (ctl.contains("octet-stream") && (len > 300000 || len < 0));
            if (audio && !ctl.startsWith("video/")) setAudio(t, url);
            java.util.Map<String, String> respHeaders = new java.util.HashMap<>();
            for (java.util.Map.Entry<String, java.util.List<String>> e : conn.getHeaderFields().entrySet()) {
                if (e.getKey() == null || e.getValue().isEmpty()) continue;
                String k = e.getKey().toLowerCase(Locale.US);
                if (k.equals("content-encoding") || k.equals("transfer-encoding")
                        || k.equals("connection")) continue;
                respHeaders.put(e.getKey(), e.getValue().get(0));
            }
            String mime = ctl.isEmpty() ? "application/octet-stream" : ctl.split(";")[0].trim();
            WebResourceResponse resp = new WebResourceResponse(mime, null, code,
                    code == 206 ? "Partial Content" : "OK", respHeaders,
                    new BufferedInputStream(conn.getInputStream()));
            return resp;
        } catch (Exception e) {
            return null;
        }
    }

    private WebResourceResponse proxyJsonScan(Tab t, String url, java.util.Map<String, String> headers) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase("Host")) continue;
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            String cookies = t.cookies.getCookie(url);
            if (cookies != null) conn.setRequestProperty("Cookie", cookies);
            if (conn.getResponseCode() != 200) { conn.disconnect(); return null; }
            byte[] body = readAll(conn.getInputStream(), 4_000_000);
            String text = new String(body, "UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "https?:\\\\/\\\\/[^\"\'\\s]+|https?://[^\"\'\\s]+").matcher(text);
            while (m.find()) {
                String found = m.group().replace("\\/", "/");
                String fl = found.toLowerCase(Locale.US);
                if (fl.contains(".mp3") || fl.contains(".m4a") || fl.contains(".m3u8")
                        || fl.contains("/audio/")) { setAudio(t, found); break; }
            }
            String ct = conn.getContentType();
            return new WebResourceResponse(
                    ct == null ? "application/json" : ct.split(";")[0].trim(), "utf-8",
                    new ByteArrayInputStream(body));
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0 && out.size() < max) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private void maybeMedia(Tab t, String url) {
        if (url == null) return;
        if (url.startsWith("blob:") || url.startsWith("data:audio")
                || url.startsWith("stored:") || url.startsWith("mse:")
                || url.startsWith("webaudio:")) {
            t.currentAudio = url;
            runOnUiThread(() -> { if (tabs.indexOf(t) == active) updateBadge(); });
            return;
        }
        String low = url.toLowerCase(Locale.US);
        int q = low.indexOf('?');
        String path = q >= 0 ? low.substring(0, q) : low;
        boolean pattern = (low.contains("/audio/") || low.contains("format=mp3")
                || low.contains("type=audio") || low.contains(".mp3"))
                && !path.endsWith(".jpg") && !path.endsWith(".png")
                && !path.endsWith(".js") && !path.endsWith(".css");
        for (String e : EXT) {
            if (path.endsWith(e) || pattern) {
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
        // Scan page first (audio element / performance / stored blob) in case
        // the hook was injected after the song already started (SPA players).
        t.web.evaluateJavascript(HOOK_JS + ";window.__hifjurScan&&window.__hifjurScan()", null);
        t.web.postDelayed(() -> showMediaListNow(t), 450);
    }

    private void showMediaListNow(Tab t) {
        String url = t.currentAudio;
        if (url == null) {
            StringBuilder dbg = new StringBuilder(
                    "Gaan bajaiya abar tap koro.\n\nLast requests (screenshot pathale bujhbo):\n");
            synchronized (t.debugReq) {
                if (t.debugReq.isEmpty()) dbg.append("(kono request nai)");
                for (String r : t.debugReq) dbg.append("• ").append(r).append("\n");
            }
            new AlertDialog.Builder(this)
                    .setTitle("Ekhono gaan detect hoy nai")
                    .setMessage(dbg.toString())
                    .setPositiveButton("Thik ase", null)
                    .show();
            return;
        }
        String name = displayName(url);
        new AlertDialog.Builder(this)
                .setTitle("Audio download (1)")
                .setItems(new String[]{name}, (d, which) -> download(t, url, null))
                .setNegativeButton("Bondho", null)
                .show();
    }

    private String displayName(String url) {
        if (url.startsWith("stored:")) return URLUtil.guessFileName(url.substring(7), null, null);
        if (url.startsWith("mse:")) return "audio-" + System.currentTimeMillis() + ".m4a";
        if (url.startsWith("webaudio:") || url.startsWith("blob:"))
            return "audio-" + System.currentTimeMillis() + ".mp3";
        return URLUtil.guessFileName(url, null, null);
    }

    private void download(Tab t, String url, String mime) {
        // v1.5: in-app downloader. DownloadManager silently failed on Yinso/CDN
        // (no Referer, signed-URL/redirect + notification issues) — fetch ourselves
        // with the tab's cookies/UA/Referer, show progress, save to Downloads.
        if (url.startsWith("blob:") || url.startsWith("data:")
                || url.startsWith("stored:") || url.startsWith("mse:")
                || url.startsWith("webaudio:")) {
            String name = displayName(url);
            if (!name.contains(".")) name = name + ".mp3";
            if (url.startsWith("data:")) { saveDataUrl(name, url); return; }
            Toast.makeText(this, "Download shuru...", Toast.LENGTH_SHORT).show();
            // Use the Blob kept in-page by the hooks (chunked base64 bridge);
            // falls back to fetch(blob:) inside the page if not stored.
            t.web.evaluateJavascript(HOOK_JS + ";window.__hifjurDownloadStored("
                + org.json.JSONObject.quote(url) + ","
                + org.json.JSONObject.quote(name) + ")", null);
            return;
        }
        if (url.toLowerCase(Locale.US).contains(".m3u8")) { downloadHls(t, url); return; }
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


    private void downloadHls(Tab t, String playlistUrl) {
        Toast.makeText(this, "Download shuru (stream)...", Toast.LENGTH_SHORT).show();
        String ua = t.web.getSettings().getUserAgentString();
        new Thread(() -> {
            try {
                String text = new String(readAll(openWithCookies(t, playlistUrl, ua), 2_000_000), "UTF-8");
                java.util.List<String> segs = new ArrayList<>();
                String variant = null;
                for (String line : text.split("\n")) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String abs = new URL(new URL(playlistUrl), line).toString();
                    if (line.contains(".m3u8")) variant = abs; else segs.add(abs);
                }
                if (segs.isEmpty() && variant != null) { downloadHls(t, variant); return; }
                if (segs.isEmpty()) throw new IOException("stream segment nai");
                String name = "audio-" + System.currentTimeMillis() + ".m4a";
                OutputStream out = openDownloadStream(name, "audio/mp4");
                long done = 0;
                for (String seg : segs) {
                    byte[] b = readAll(openWithCookies(t, seg, ua), 64_000_000);
                    out.write(b); done += b.length;
                }
                out.flush(); out.close();
                finishDownload(name, done);
                final long d = done;
                runOnUiThread(() -> Toast.makeText(this,
                        "Download hoise: Downloads/" + name + " (" + (d / 1024) + " KB)",
                        Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Download hoy nai: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private InputStream openWithCookies(Tab t, String url, String ua) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(20000); conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", ua);
        String cookies = t.cookies.getCookie(url);
        if (cookies != null) conn.setRequestProperty("Cookie", cookies);
        if (conn.getResponseCode() != 200) throw new IOException("Server " + conn.getResponseCode());
        return new BufferedInputStream(conn.getInputStream());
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
