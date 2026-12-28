package com.simeon.home;

import android.app.Activity;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import android.text.Html;
import android.text.InputType;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A web browser driven entirely by the TV remote.
 *
 * Arrows move an on-screen pointer (hold to speed up); pushing it against an edge scrolls the page.
 * OK clicks whatever is under the pointer, including the toolbar. Back goes back a page.
 * Channel up/down page through long articles. Menu or Search jumps to the address bar.
 * The phone remote drives it too, as a touchpad and keyboard (the remote* methods, called from {@link RemoteServer}).
 */
public class BrowserActivity extends Activity {
    static final String START = "about:blank";
    static final String SEARCH = "https://www.google.com/search?q=";
    static final int MAX_RECENT = 8;
    static final long HIDE_POINTER_AFTER = 5000;
    static final String EXTRA_GO = "go";

    /** The browser while it's on screen, for the phone remote. */
    static volatile BrowserActivity live;
    volatile String pageUrl = "", pageTitle = "";
    /** A text box (on the page or the address bar) has focus, so the phone offers its keyboard. */
    volatile boolean editing;

    static final String[][] QUICK = {
        {"FMHY", "https://fmhy.net", "#7B5CFF"},
        {"Google", "https://www.google.com", "#4285F4"},
        {"Wikipedia", "https://en.wikipedia.org", "#9AA0A6"},
        {"Weather", "https://weather.com", "#2BA6DE"},
        {"News", "https://news.google.com", "#E8453C"},
        {"Reddit", "https://www.reddit.com", "#FF5700"},
        {"Amazon", "https://www.amazon.com", "#FF9900"},
        {"IMDb", "https://www.imdb.com", "#F5C518"},
        {"Maps", "https://www.google.com/maps", "#34A853"},
    };

    private FrameLayout root;
    private LinearLayout content; // toolbar + page, everything under the pointer layer
    private LinearLayout bar;
    private EditText address;
    private View progress;
    private TextView shield;
    private WebView web;
    private Pointer pointer;
    private WebChromeClient chrome;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenDone;
    private SharedPreferences prefs;
    private InputMethodManager imm;
    private final Handler handler = new Handler();

    // Pointer motion while an arrow is held.
    private float px, py;
    private int dirX, dirY;
    private long heldSince, lastArrowAt;
    private boolean moving;

    // Ads, trackers and pop-ups stopped on the current page. Written from WebView's network thread.
    private final AtomicInteger blockedCount = new AtomicInteger();
    private final Runnable showBlocked = new Runnable() {
        @Override public void run() {
            int n = blockedCount.get();
            shield.setText(n == 0 ? "" : n + " blocked");
        }
    };

    // Hides the empty boxes left where blocked ads would have been.
    private static final String HIDE_AD_SLOTS = "(function(){if(document.getElementById('__homeAdHide'))return;"
        + "var s=document.createElement('style');s.id='__homeAdHide';"
        + "s.textContent='ins.adsbygoogle,.adsbygoogle,[id^=\"google_ads_iframe\"],[id^=\"div-gpt-ad\"],"
        + "iframe[src*=\"doubleclick.net\"],iframe[src*=\"googlesyndication.com\"],iframe[src*=\"amazon-adsystem.com\"]"
        + "{display:none!important}';(document.head||document.documentElement).appendChild(s);})()";

    /**
     * Players put their bar away a few seconds after the mouse last moved. Here a page never sees the mouse, so when a video starts
     * by itself, or Couch presses play, the bar would stay up for good. So each start gets one small move of a made-up mouse.
     */
    private static final String HIDE_PLAYER_BAR = "(function(){if(window.__couchBar)return;window.__couchBar=1;var due=new WeakSet();"
        + "function move(v){if(v.tagName!='VIDEO'||v.paused||v.offsetWidth<innerWidth/2)return;var r=v.getBoundingClientRect();"
        + "[0,9].forEach(function(d){var x=r.left+r.width/2+d,y=r.top+r.height/2+d,e=document.elementFromPoint(x,y)||v,"
        + "o={bubbles:true,cancelable:true,composed:true,view:window,clientX:x,clientY:y,screenX:x,screenY:y,pointerType:'mouse'};"
        + "e.dispatchEvent(new PointerEvent('pointermove',o));e.dispatchEvent(new MouseEvent('mousemove',o))})}"
        + "function soon(v){setTimeout(function(){move(v)},1000)}"
        + "function all(){[].forEach.call(document.querySelectorAll('video'),soon)}"
        // Only after a start: "playing" also comes after every hiccup, and the bar shouldn't pop up for those.
        + "document.addEventListener('play',function(e){due.add(e.target)},true);"
        + "document.addEventListener('playing',function(e){if(due.delete(e.target))soon(e.target)},true);"
        + "document.addEventListener('fullscreenchange',all);document.addEventListener('webkitfullscreenchange',all);all()})()";

    int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        AdBlocker.start(getApplicationContext());
        prefs = getSharedPreferences("browser", MODE_PRIVATE);
        imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);

        root = new FrameLayout(this);
        root.setBackgroundColor(HomeActivity.NIGHT_TOP);
        LinearLayout col = content = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(8), dp(16), dp(8));
        bar.setBackgroundColor(0xFF12122A);
        bar.addView(button(Icon.BACK, new Runnable() { public void run() { if (web.canGoBack()) web.goBack(); } }));
        bar.addView(button(Icon.FORWARD, new Runnable() { public void run() { if (web.canGoForward()) web.goForward(); } }));
        bar.addView(button(Icon.RELOAD, new Runnable() { public void run() { web.reload(); } }));
        bar.addView(button(Icon.HOME, new Runnable() { public void run() { showStart(); } }));

        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextColor(HomeActivity.TEXT);
        address.setHintTextColor(HomeActivity.TEXT_DIM);
        address.setHint("Search or type a web address");
        address.setTextSize(16);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        address.setPadding(dp(18), 0, dp(18), 0);
        address.setBackground(pill());
        address.setFocusable(false);
        address.setClickable(true);
        address.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editAddress(); }
        });
        address.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                go(address.getText().toString());
                return true;
            }
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, dp(44), 1);
        ap.setMargins(dp(12), 0, dp(12), 0);
        bar.addView(address, ap);

        shield = new TextView(this);
        shield.setTextColor(HomeActivity.TEXT_DIM);
        shield.setTextSize(13);
        shield.setSingleLine(true);
        shield.setPadding(0, 0, dp(8), 0);
        bar.addView(shield);

        bar.addView(button(Icon.ZOOM_OUT, new Runnable() { public void run() { web.zoomOut(); } }));
        bar.addView(button(Icon.ZOOM_IN, new Runnable() { public void run() { web.zoomIn(); } }));
        col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));

        progress = new View(this);
        progress.setBackgroundColor(HomeActivity.EMBER);
        progress.setPivotX(0);
        col.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        web = new WebView(this);
        setUpWeb();
        col.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(col);

        pointer = new Pointer(this);
        root.addView(pointer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        root.post(new Runnable() {
            @Override public void run() {
                // Start the pointer in the middle of the page once sizes are known.
                px = root.getWidth() / 2f;
                py = (web.getTop() + web.getBottom()) / 2f;
                movePointer(0, 0);
            }
        });
        web.requestFocus();

        if (!open(getIntent())) showStart();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        open(intent);
    }

    /** Loads a link or search handed over by another app. Returns false if there was nothing to open. */
    private boolean open(Intent i) {
        if (i == null) return false;
        if (i.getStringExtra(EXTRA_GO) != null) {
            go(i.getStringExtra(EXTRA_GO));
            return true;
        }
        if (Intent.ACTION_WEB_SEARCH.equals(i.getAction()) && i.getStringExtra(SearchManager.QUERY) != null) {
            go(i.getStringExtra(SearchManager.QUERY));
            return true;
        }
        if (i.getData() != null) {
            web.loadUrl(i.getData().toString());
            return true;
        }
        return false;
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        showPointer();
        live = this;
        RemoteServer.changed();
    }

    @Override protected void onPause() {
        if (live == this) live = null;
        RemoteServer.changed();
        stopMove();
        web.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        web.destroy();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (!has) stopMove();
    }

    private void setUpWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        // New windows go through onCreateWindow, where pop-ups the user didn't click for are dropped.
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Sites (Google sign-in especially) refuse "embedded" browsers; present as plain Chrome.
        s.setUserAgentString(s.getUserAgentString().replace("; wv)", ")").replace("Version/4.0 ", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setBackgroundColor(HomeActivity.NIGHT_TOP);

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                if (scheme.equals("http") || scheme.equals("https")) {
                    // Pages that bounce you to an ad server on their own (no click) get stopped.
                    if (!req.hasGesture() && AdBlocker.blocks(u)) { countBlocked(); return true; }
                    return false;
                }
                if (scheme.equals("about") || scheme.equals("data")) return false;
                // intent:, market:, etc. belong to apps (Play Store links, for example).
                try {
                    Intent i = scheme.equals("intent") ? Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, u);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(BrowserActivity.this, "No app on this TV can open that link", Toast.LENGTH_SHORT).show();
                }
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                if (!req.isForMainFrame() && AdBlocker.blocks(req.getUrl())) {
                    countBlocked();
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError e) {
                if (req.isForMainFrame()) tryAnother(e.getErrorCode());
            }

            @Override public void onPageCommitVisible(WebView v, String url) {
                guess = null;
                arriving = false;
                v.evaluateJavascript(HIDE_PLAYER_BAR, null);
            }

            @Override public void onPageStarted(WebView v, String url, Bitmap favicon) {
                arriving = true;
                blockedCount.set(0);
                shield.post(showBlocked);
                pausedInFrame = false;
                showAddress(url);
                pageUrl = shown(url);
                pageTitle = "";
                setEditing(address.isFocused());
                RemoteServer.changed();
            }

            @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
                noteVisit(url);
                showAddress(url);
                pageUrl = shown(url);
                RemoteServer.changed();
            }

            @Override public void onPageFinished(WebView v, String url) {
                arriving = false;
                showAddress(url);
                pageUrl = shown(url);
                pageTitle = pageUrl.isEmpty() ? "Start page" : v.getTitle() == null ? "" : v.getTitle();
                RemoteServer.changed();
                if (url != null && url.startsWith("http")) {
                    remember(url, v.getTitle());
                    v.evaluateJavascript(HIDE_AD_SLOTS, null);
                    v.evaluateJavascript(HIDE_PLAYER_BAR, null);
                }
            }
        });

        web.setWebChromeClient(chrome = new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                loaded = p;
                progress.setScaleX(p / 100f);
                progress.setVisibility(p >= 100 ? View.INVISIBLE : View.VISIBLE);
            }

            /**
             * A page wants a new window. Ones opened without a click are pop-ups and get dropped.
             * Clicked links (target=_blank) open here in the same view, since the TV has no tabs,
             * unless they lead to an ad server.
             */
            @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean userGesture, Message result) {
                if (!userGesture) { countBlocked(); return false; }
                final WebView catcher = new WebView(BrowserActivity.this);
                catcher.setWebViewClient(new WebViewClient() {
                    private boolean taken;

                    private void take(String url) {
                        if (taken || url == null || url.equals(START)) return;
                        taken = true;
                        if (AdBlocker.blocks(Uri.parse(url))) countBlocked();
                        else web.loadUrl(url);
                        handler.post(new Runnable() { public void run() { catcher.destroy(); } });
                    }

                    @Override public boolean shouldOverrideUrlLoading(WebView c, WebResourceRequest req) {
                        take(req.getUrl().toString());
                        return true;
                    }

                    @Override public void onPageStarted(WebView c, String url, Bitmap favicon) {
                        c.stopLoading();
                        take(url);
                    }
                });
                ((WebView.WebViewTransport) result.obj).setWebView(catcher);
                result.sendToTarget();
                return true;
            }

            @Override public void onShowCustomView(View view, CustomViewCallback done) {
                if (fullscreen != null) { done.onCustomViewHidden(); return; }
                fullscreen = view;
                fullscreenDone = done;
                fullscreen.setBackgroundColor(0xFF000000);
                root.addView(fullscreen, root.indexOfChild(pointer), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }

            @Override public void onHideCustomView() {
                if (fullscreen == null) return;
                root.removeView(fullscreen);
                fullscreen = null;
                fullscreenDone.onCustomViewHidden();
                fullscreenDone = null;
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String ua, String disposition, String mime, long length) {
                Toast.makeText(BrowserActivity.this, "Downloads aren't supported on the TV", Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ---- Remote control ----

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;

        if (address.isFocused()) {
            // Typing in the address bar: keys belong to the text field and keyboard.
            if (code == KeyEvent.KEYCODE_BACK) {
                if (!down) leaveAddress();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }

        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:  return arrow(e, -1, 0);
            case KeyEvent.KEYCODE_DPAD_RIGHT: return arrow(e, 1, 0);
            case KeyEvent.KEYCODE_DPAD_UP:    return arrow(e, 0, -1);
            case KeyEvent.KEYCODE_DPAD_DOWN:  return arrow(e, 0, 1);

            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                showPointer();
                if (down && e.getRepeatCount() == 0) pointer.setPressed(true);
                if (!down) { pointer.setPressed(false); click(); }
                return true;

            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                if (down) scrollPage(-0.8f);
                return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (down) scrollPage(0.8f);
                return true;

            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_INFO:
                if (!down) editAddress();
                return true;

            case KeyEvent.KEYCODE_BACK:
                if (!down) back();
                return true;

            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
                if (down && e.getRepeatCount() == 0) media(code);
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (down && e.getRepeatCount() % 5 == 0) media(code); // held: a step about three times a second
                return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // ---- Playback: web pages don't get the remote's play and pause keys, so these act on the page's video ----

    /**
     * Acts on the page's main player. Players inside another site's frame are out of its reach, so there it moves the
     * keyboard to the biggest frame and answers "frame".
     */
    private static final String MEDIA = "(function(act){var all=[],frames=[];"
        + "(function look(d){[].push.apply(all,d.querySelectorAll('video,audio'));"
        + "[].forEach.call(d.querySelectorAll('iframe'),function(f){try{look(f.contentDocument)}catch(e){frames.push(f)}})})(document);"
        + "function area(m){return m.offsetWidth*m.offsetHeight}"
        + "function big(a,b){return area(b)-area(a)}"
        + "all=all.filter(function(m){return m.currentSrc&&!(m.muted&&frames.length)});" // a muted preview isn't what they're watching
        + "var m=all.sort(function(a,b){return a.paused-b.paused||big(a,b)})[0];"
        + "if(!m){var f=frames.sort(big)[0];if(!f)return 'none';"
        + "if(document.activeElement.tagName!='IFRAME')f.focus();return 'frame'}"
        + "if(act=='toggle')act=m.paused?'play':'pause';"
        + "if(act=='play')m.play();else if(act=='pause')m.pause();else m.currentTime+=act;return 'done'})";

    private void media(final int code) {
        final String act;
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY: act = "'play'"; break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: act = "'toggle'"; break;
            case KeyEvent.KEYCODE_MEDIA_REWIND: act = "-10"; break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: act = "10"; break;
            default: act = "'pause'";
        }
        web.evaluateJavascript(MEDIA + "(" + act + ")", new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String found) {
                if ("\"frame\"".equals(found)) mediaInFrame(code);
            }
        });
    }

    /** Set after pausing a player in a frame. The sound can't tell: its channel stays open for a while after a pause. */
    private boolean pausedInFrame;

    /** Presses the shortcuts nearly every web player shares: space to play or pause, arrows to skip. */
    private void mediaInFrame(int code) {
        if (code == KeyEvent.KEYCODE_MEDIA_REWIND) { typeKey(KeyEvent.KEYCODE_DPAD_LEFT); return; }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) { typeKey(KeyEvent.KEYCODE_DPAD_RIGHT); return; }
        boolean playing = !pausedInFrame && ((AudioManager) getSystemService(Context.AUDIO_SERVICE)).isMusicActive();
        boolean play = code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && !playing;
        if (play == playing) return;
        typeKey(KeyEvent.KEYCODE_SPACE);
        pausedInFrame = !play;
    }

    private void countBlocked() {
        blockedCount.incrementAndGet();
        shield.removeCallbacks(showBlocked);
        shield.post(showBlocked);
    }

    private void back() {
        if (fullscreen != null) chrome.onHideCustomView();
        else if (web.canGoBack()) web.goBack();
        else finish();
    }

    private boolean arrow(KeyEvent e, int x, int y) {
        showPointer();
        if (e.getAction() == KeyEvent.ACTION_UP) { stopMove(); return true; }
        long now = SystemClock.uptimeMillis();
        lastArrowAt = now;
        if (!moving || dirX != x || dirY != y) {
            dirX = x;
            dirY = y;
            heldSince = now;
            step(dp(6)); // a quick tap always nudges the pointer a little
            if (!moving) { moving = true; Choreographer.getInstance().postFrameCallback(frame); }
        }
        return true;
    }

    private void stopMove() {
        if (moving) probeUnderPointer(); // settle on what's under the pointer where it stopped
        moving = false;
        dirX = dirY = 0;
        Choreographer.getInstance().removeFrameCallback(frame);
    }

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            if (!moving) return;
            long now = SystemClock.uptimeMillis();
            // Safety net: if the key-up never arrives, stop instead of drifting forever.
            if (now - lastArrowAt > 800) { stopMove(); return; }
            float held = Math.min((now - heldSince) / 900f, 1f);
            step(dp(2.2f) + held * held * dp(15));
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    /** Moves the pointer; when it's already against an edge, scroll the page that way instead. */
    private void step(float amount) {
        float maxX = root.getWidth() - 1, maxY = root.getHeight() - 1;
        boolean atEdge = (dirX < 0 && px <= 0) || (dirX > 0 && px >= maxX) || (dirY < 0 && py <= 0) || (dirY > 0 && py >= maxY);
        if (atEdge) scrollAt(dirX * amount * 2.5f, dirY * amount * 2.5f);
        else movePointer(dirX * amount, dirY * amount);
    }

    private void movePointer(float dx, float dy) {
        px = Math.max(0, Math.min(px + dx, Math.max(0, root.getWidth() - 1)));
        py = Math.max(0, Math.min(py + dy, Math.max(0, root.getHeight() - 1)));
        pointer.moveTo(px, py);
        // Hover only for the toolbar buttons; a page would latch onto the first hover and keep a stale highlight.
        if (fullscreen == null && py < web.getTop()) sendMouse(MotionEvent.ACTION_HOVER_MOVE, MotionEvent.TOOL_TYPE_MOUSE, InputDevice.SOURCE_MOUSE);
        long now = SystemClock.uptimeMillis();
        if (now - lastProbe > 120) { lastProbe = now; probeUnderPointer(); }
    }

    private long lastProbe;

    /**
     * Fills the pointer in when it's over a link or button. Pages can't show their own hover highlight here:
     * with an accessibility service running (the home guard), WebView takes hover events as accessibility gestures.
     */
    private void probeUnderPointer() {
        if (fullscreen != null || py < web.getTop() || py >= web.getBottom()) { pointer.setOverLink(false); return; }
        @SuppressWarnings("deprecation") float scale = web.getScale();
        float x = (px - web.getLeft()) / scale, y = (py - web.getTop()) / scale;
        web.evaluateJavascript("(function(x,y){var e=document.elementFromPoint(x,y);"
            + "return !!(e&&e.closest('a[href],button,input,select,textarea,label,summary,[role=button],[role=link],[role=tab],[role=menuitem],[onclick]'))})(" + x + "," + y + ")",
            new android.webkit.ValueCallback<String>() {
                @Override public void onReceiveValue(String v) { pointer.setOverLink("true".equals(v)); }
            });
    }

    private void click() {
        pausedInFrame = false; // may have pressed play on the page itself
        sendMouse(MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN);
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                sendMouse(MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN);
            }
        }, 40);
    }

    private long downTime;

    private void sendMouse(int action, int tool, int source) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
        pp.id = 0;
        pp.toolType = tool;
        MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
        pc.x = px;
        pc.y = py;
        pc.pressure = 1;
        pc.size = 1;
        MotionEvent ev = MotionEvent.obtain(action == MotionEvent.ACTION_HOVER_MOVE ? now : downTime, now, action, 1,
            new MotionEvent.PointerProperties[]{pp}, new MotionEvent.PointerCoords[]{pc}, 0, 0, 1, 1, 0, 0, source, 0);
        // Skip the pointer layer so events land on the toolbar and page underneath.
        // (Pages don't see hover while the home guard, an accessibility service, is on; see probeUnderPointer.)
        View target = fullscreen != null ? fullscreen : content;
        if (action == MotionEvent.ACTION_HOVER_MOVE) target.dispatchGenericMotionEvent(ev);
        else target.dispatchTouchEvent(ev);
        ev.recycle();
    }

    /** Scrolls whatever is under the pointer (an inner panel or the whole page) by a distance in screen pixels. */
    private void scrollAt(float dx, float dy) {
        if (fullscreen != null) return;
        @SuppressWarnings("deprecation") float scale = web.getScale();
        // The column fills the screen from the top, so the web view's bounds are already in pointer coordinates.
        float x = (Math.max(web.getLeft(), Math.min(px, web.getRight() - 1)) - web.getLeft()) / scale;
        float y = (Math.max(web.getTop(), Math.min(py, web.getBottom() - 1)) - web.getTop()) / scale;
        web.evaluateJavascript("(function(x,y,dx,dy){var e=document.elementFromPoint(x,y);"
            + "while(e&&e!==document.body&&e!==document.documentElement){var s=getComputedStyle(e);"
            + "if(dy&&/(auto|scroll)/.test(s.overflowY)&&e.scrollHeight>e.clientHeight+1){var b=e.scrollTop;e.scrollTop+=dy;if(e.scrollTop!==b)return;}"
            + "if(dx&&/(auto|scroll)/.test(s.overflowX)&&e.scrollWidth>e.clientWidth+1){var c=e.scrollLeft;e.scrollLeft+=dx;if(e.scrollLeft!==c)return;}"
            + "e=e.parentElement;}window.scrollBy(dx,dy);})(" + x + "," + y + "," + dx / scale + "," + dy / scale + ")", null);
    }

    private void scrollPage(float fraction) {
        showPointer();
        scrollAt(0, web.getHeight() * fraction);
    }

    private final Runnable hidePointer = new Runnable() {
        @Override public void run() { pointer.animate().alpha(0).setDuration(400).start(); }
    };

    private void showPointer() {
        handler.removeCallbacks(hidePointer);
        if (!address.isFocused()) {
            pointer.animate().cancel();
            pointer.setAlpha(1);
            handler.postDelayed(hidePointer, HIDE_POINTER_AFTER);
        }
    }

    // ---- Phone remote (called on RemoteServer's thread; everything hops to the UI thread) ----

    private static final String EDITABLE = "(function(){var e=document.activeElement;return !!e&&(e.isContentEditable||e.tagName=='TEXTAREA'"
        + "||e.tagName=='INPUT'&&!/^(button|submit|reset|checkbox|radio|range|color|file|image|hidden)$/i.test(e.type))})()";
    private long remoteDownAt;
    private boolean dragging;

    void remoteKey(final int code, final boolean down, final int repeat) {
        handler.post(new Runnable() {
            @Override public void run() {
                long now = SystemClock.uptimeMillis();
                if (down && repeat == 0) remoteDownAt = now;
                dispatchKeyEvent(new KeyEvent(remoteDownAt, now, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, code, repeat, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
            }
        });
    }

    /** Touchpad motion, in dp: the pointer follows the finger. While dragging, the page sees the finger move too. */
    void remoteMove(final float dx, final float dy) {
        handler.post(new Runnable() {
            @Override public void run() {
                if (address.isFocused()) leaveAddress();
                showPointer();
                float d = getResources().getDisplayMetrics().density;
                movePointer(dx * d, dy * d);
                if (dragging) sendMouse(MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN);
                handler.removeCallbacks(settle);
                handler.postDelayed(settle, 150);
            }
        });
    }

    private final Runnable settle = new Runnable() {
        @Override public void run() { probeUnderPointer(); }
    };

    void remoteClick() {
        handler.post(new Runnable() {
            @Override public void run() {
                if (address.isFocused()) leaveAddress();
                showPointer();
                pointer.setPressed(true);
                handler.postDelayed(new Runnable() { public void run() { pointer.setPressed(false); } }, 150);
                click();
                checkEditing();
            }
        });
    }

    /** Touchpad press-and-hold: the finger goes down where the pointer is (to drag a slider, say) until let go. */
    void remoteTouch(final boolean down) {
        handler.post(new Runnable() {
            @Override public void run() {
                if (down == dragging) return;
                showPointer();
                dragging = down;
                pointer.setPressed(down);
                sendMouse(down ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN);
                if (!down) checkEditing();
            }
        });
    }

    void remoteScroll(final float dx, final float dy) {
        handler.post(new Runnable() {
            @Override public void run() {
                showPointer();
                float d = getResources().getDisplayMetrics().density;
                scrollAt(dx * d, dy * d);
            }
        });
    }

    /** Text typed on the phone goes into whatever has focus here, the way a hardware keyboard's would. */
    void remoteText(final String text) {
        handler.post(new Runnable() {
            @Override public void run() {
                if (address.isFocused()) {
                    int a = Math.max(0, Math.min(address.getSelectionStart(), address.getSelectionEnd()));
                    int b = Math.max(address.getSelectionStart(), address.getSelectionEnd());
                    address.getText().replace(a, Math.max(a, b), text);
                    return;
                }
                hideKeyboard();
                KeyEvent[] keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray());
                if (keys != null) for (KeyEvent k : keys) web.dispatchKeyEvent(k);
                else web.evaluateJavascript("document.execCommand('insertText',false," + JSONObject.quote(text) + ")", null);
            }
        });
    }

    void remoteDelete() {
        handler.post(new Runnable() {
            @Override public void run() {
                if (address.isFocused()) {
                    int a = Math.min(address.getSelectionStart(), address.getSelectionEnd());
                    int b = Math.max(address.getSelectionStart(), address.getSelectionEnd());
                    if (a != b) address.getText().delete(Math.max(a, 0), b);
                    else if (a > 0) address.getText().delete(a - 1, a);
                    return;
                }
                typeKey(KeyEvent.KEYCODE_DEL);
            }
        });
    }

    // ---- Reading and using the page for the voice app (RemoteServer calls these on a thread of their own, which may wait) ----

    /** A new page is on its way, so what's in the web view is still the old one. */
    private volatile boolean arriving;
    /** How much of the page is in, in percent. It drops as soon as a link is followed, well before the next page shows. */
    private volatile int loaded = 100;
    /** A page that was still loading after a full wait, so it isn't given another one that long. */
    private String slow;
    private static String pageScript;

    /**
     * Does one thing on the page, waits for it to settle, and answers with the page as text (JSON), its controls numbered.
     * Or with one word when it couldn't: "gone", "theirs" (a button the person has to press themselves), "private", "notbox", "nochoice".
     */
    String page(String act, int n, String text, boolean enter) throws Exception {
        if (!act.equals("look")) waitForPage(6000);
        if (arriving && !act.equals("look")) return "{\"loading\":true}"; // its numbers belong to the page that's leaving
        if (act.equals("click")) {
            if ("woke".equals(onPage("wake", 0, ""))) Thread.sleep(300);
            if (!"ok".equals(onPage("show", n, ""))) return "gone";
            Thread.sleep(250);
            final org.json.JSONObject at = new org.json.JSONObject(onPage("point", n, ""));
            if (at.getBoolean("theirs")) return "theirs";
            final boolean hit = at.getBoolean("hit");
            final float x = (float) at.getDouble("x"), y = (float) at.getDouble("y");
            handler.post(new Runnable() {
                @Override public void run() {
                    if (fullscreen != null) chrome.onHideCustomView();
                    if (address.isFocused()) leaveAddress();
                    @SuppressWarnings("deprecation") float scale = web.getScale();
                    px = web.getLeft() + x * scale;
                    py = web.getTop() + y * scale;
                    movePointer(0, 0);
                    showPointer();
                    if (hit) { click(); checkEditing(); }
                }
            });
            if (!hit) onPage("press", n, "");
            Thread.sleep(700);
        } else if (act.equals("fill")) {
            String done = onPage(enter ? "fillenter" : "fill", n, text);
            if (!"ok".equals(done)) return done.isEmpty() ? "gone" : done;
            if (enter) {
                handler.post(new Runnable() {
                    @Override public void run() { typeKey(KeyEvent.KEYCODE_ENTER); }
                });
            }
            Thread.sleep(enter ? 800 : 300);
        } else if (act.equals("scroll")) {
            onPage("scroll", n, "");
            Thread.sleep(400);
        }
        boolean ready = waitForPage(15000);
        if (arriving) return "{\"loading\":true}"; // the web view still has the page before it
        if ("woke".equals(onPage("wake", 0, ""))) Thread.sleep(300);
        String page = onPage("look", 0, "");
        if (page.isEmpty()) return "failed";
        return ready ? page : new JSONObject(page).put("loading", true).toString();
    }

    /**
     * Waits until the page is there and nothing on it has changed for a moment. A page that's plainly still loading (the next one
     * hasn't arrived, it's blank, or it shows a spinner) gets up to `most` ms; one that only keeps changing gets six seconds.
     * False when it's still loading after that.
     */
    private boolean waitForPage(long most) throws Exception {
        String before = "";
        long start = SystemClock.uptimeMillis(), busyAt = start;
        while (true) {
            String now = onPage("pulse", 0, "");
            // A finished page that starts loading again is on its way to the next one.
            boolean busy = arriving || now.isEmpty() || now.startsWith("busy") || now.startsWith("complete") && loaded < 100;
            if (!busy && now.startsWith("complete") && now.equals(before)) return true;
            long at = SystemClock.uptimeMillis();
            if (busy) busyAt = at;
            else if (at - busyAt > 6000) return true;
            String url = String.valueOf(pageUrl);
            if (busy && at - start > (!arriving && url.equals(slow) ? Math.min(most, 5000) : most)) {
                if (!arriving && most > 6000) slow = url;
                if (loaded >= 100) arriving = false; // it was never a page: a download, say
                return false;
            }
            before = busy ? "" : now;
            Thread.sleep(300);
        }
    }

    private String onPage(String act, int n, String text) throws Exception {
        if (pageScript == null) {
            try (java.io.InputStream in = getResources().openRawResource(getResources().getIdentifier("page", "raw", getPackageName()))) {
                pageScript = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A").next();
            }
        }
        final String js = pageScript + "(" + JSONObject.quote(act) + "," + n + "," + JSONObject.quote(text) + ")";
        final java.util.concurrent.ArrayBlockingQueue<String> answer = new java.util.concurrent.ArrayBlockingQueue<>(1);
        handler.post(new Runnable() {
            @Override public void run() {
                web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String v) { answer.offer(v == null ? "null" : v); }
                });
            }
        });
        String v = answer.poll(act.equals("pulse") ? 3 : 8, java.util.concurrent.TimeUnit.SECONDS);
        Object o = v == null ? null : new org.json.JSONTokener(v).nextValue();
        return o instanceof String ? (String) o : "";
    }

    /** The pages stayed on lately, newest first, so a show can carry on at the episode it was left on. */
    private void noteVisit(final String url) {
        if (url == null || !url.startsWith("http")) return;
        // A few seconds on, the page has its title, and the ones only passed through are gone.
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!url.equals(web.getUrl())) return;
                String title = web.getTitle();
                List<String> keep = new ArrayList<>();
                keep.add(url + "\t" + (title == null ? "" : title.replaceAll("\\s+", " ")));
                for (String line : prefs.getString("visited", "").split("\n")) {
                    if (!line.isEmpty() && !line.startsWith(url + "\t") && keep.size() < MAX_VISITED) keep.add(line);
                }
                prefs.edit().putString("visited", android.text.TextUtils.join("\n", keep)).apply();
            }
        }, 4000);
    }

    private static final int MAX_VISITED = 150;
    private static final String COMMON = " the and for with from that this play watch put open turn show movie film find search season episode next last second first page site click your tv ";

    private static final java.util.regex.Pattern CARRY_ON = java.util.regex.Pattern.compile("(?i)\\b(episode|carry on|continue|left off|keep watching)\\b");
    private static final java.util.regex.Pattern EPISODE = java.util.regex.Pattern.compile("(?i)\\bs\\d+\\W{0,3}e\\d+|\\bepisode\\b|/watch/|/episode");

    /** Up to three pages stayed on before whose title has the words asked for, best match first, then newest. "The next episode" gets the last episode. JSON. */
    static String visitedBefore(android.content.Context c, String words) {
        java.util.Set<String> want = new java.util.HashSet<>(words(words));
        final java.util.Map<String, Integer> score = new java.util.LinkedHashMap<>();
        for (String line : c.getSharedPreferences("browser", MODE_PRIVATE).getString("visited", "").split("\n")) {
            String[] p = line.split("\t");
            if (p.length < 2) continue;
            if (want.isEmpty() && score.isEmpty() && CARRY_ON.matcher(words).find() && EPISODE.matcher(p[1] + " " + p[0]).find()) score.put(line, 1);
            java.util.Set<String> has = new java.util.HashSet<>(words(p[1]));
            has.retainAll(want);
            if (!has.isEmpty()) score.put(line, has.size());
        }
        List<String> best = new ArrayList<>(score.keySet());
        java.util.Collections.sort(best, new java.util.Comparator<String>() { // keeps newest first among equals
            @Override public int compare(String a, String b) { return score.get(b) - score.get(a); }
        });
        org.json.JSONArray out = new org.json.JSONArray();
        for (String line : best.subList(0, Math.min(3, best.size()))) {
            String[] p = line.split("\t");
            out.put(new org.json.JSONArray().put(p[0]).put(p[1]));
        }
        return out.toString();
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (w.length() > 2 && !COMMON.contains(" " + w + " ")) out.add(w);
        return out;
    }

    void remoteEnter() {
        handler.post(new Runnable() {
            @Override public void run() {
                if (address.isFocused()) go(address.getText().toString());
                else typeKey(KeyEvent.KEYCODE_ENTER);
            }
        });
    }

    void remoteNav(final String what) {
        handler.post(new Runnable() {
            @Override public void run() {
                switch (what) {
                    case "back": back(); break;
                    case "forward": if (web.canGoForward()) web.goForward(); break;
                    case "reload": web.reload(); break;
                    case "start": showStart(); break;
                    case "zoomin": web.zoomIn(); break;
                    case "zoomout": web.zoomOut(); break;
                    case "pageup": scrollPage(-0.8f); break;
                    case "pagedown": scrollPage(0.8f); break;
                    case "address": editAddress(); break;
                }
            }
        });
    }

    void remoteOpen(final String text) {
        handler.post(new Runnable() {
            @Override public void run() { go(text); }
        });
    }

    /** Straight to the page, past this activity's remote handling (where Enter would click). */
    private void typeKey(int code) {
        hideKeyboard();
        long now = SystemClock.uptimeMillis();
        web.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
        web.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    /** Typing from the phone: the TV's on-screen keyboard would only cover the page. */
    private void hideKeyboard() {
        imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
    }

    /** After a click, see whether it landed in a text box, so the phone can offer its keyboard. */
    private void checkEditing() {
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (fullscreen != null) return;
                web.evaluateJavascript(EDITABLE, new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String v) {
                        boolean e = "true".equals(v);
                        if (e) hideKeyboard(); // the click came from the phone, so typing will too
                        setEditing(e);
                    }
                });
            }
        }, 350);
    }

    private void setEditing(boolean e) {
        if (editing == e) return;
        editing = e;
        RemoteServer.changed();
    }

    // ---- Address bar ----

    private void editAddress() {
        stopMove();
        pointer.setAlpha(0);
        address.setFocusable(true);
        address.setFocusableInTouchMode(true);
        address.requestFocus();
        address.selectAll();
        imm.showSoftInput(address, InputMethodManager.SHOW_IMPLICIT);
        setEditing(true);
    }

    private void leaveAddress() {
        imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.setFocusable(false);
        address.setFocusableInTouchMode(false);
        web.requestFocus();
        showAddress(web.getUrl());
        showPointer();
        setEditing(false);
    }

    private void showAddress(String url) {
        if (address.isFocused()) return;
        address.setText(shown(url));
    }

    private static String shown(String url) {
        return url == null || url.equals(START) || url.startsWith("data:") ? "" : url;
    }

    private void go(String text) {
        String t = text.trim();
        guess = null;
        if (t.isEmpty()) showStart();
        else {
            arriving = true;
            String url = WebAddress.from(t);
            if (url != null && !t.contains("://")) { guess = url; typed = t; }
            web.loadUrl(url != null ? url : SEARCH + Uri.encode(t));
        }
        leaveAddress();
    }

    // An address typed without "https://" is partly a guess, so when it doesn't open there's something else to try.
    private String guess, typed;

    /** The site may not do https, or there may be no such site and it was meant as a search. */
    private void tryAnother(int error) {
        final String next;
        if (guess == null) return;
        if (error == WebViewClient.ERROR_HOST_LOOKUP) { next = SEARCH + Uri.encode(typed); guess = null; }
        else if (guess.startsWith("https://")) next = guess = "http://" + guess.substring(8);
        else return;
        handler.post(new Runnable() {
            @Override public void run() { web.loadUrl(next); }
        });
    }

    // ---- Start page ----

    private void remember(String url, String title) {
        List<String> keep = new ArrayList<>();
        keep.add(url + "\t" + (title == null || title.isEmpty() ? url : title));
        for (String line : prefs.getString("recent", "").split("\n")) {
            if (line.isEmpty() || line.startsWith(url + "\t")) continue;
            if (keep.size() < MAX_RECENT) keep.add(line);
        }
        prefs.edit().putString("recent", android.text.TextUtils.join("\n", keep)).apply();
    }

    private void showStart() {
        StringBuilder h = new StringBuilder();
        h.append("<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><style>")
         .append("*{box-sizing:border-box}html,body{margin:0;min-height:100%}")
         .append("body{font-family:sans-serif;color:#F4F1FA;background:radial-gradient(circle at 100% 0,#3a2a7066,transparent 55%),radial-gradient(circle at 0 100%,#ff6a3d40,transparent 50%),#0A0B18;padding:40px 56px}")
         .append("h1{font-weight:300;font-size:34px;margin:8px 0 22px}")
         .append("form{display:flex;gap:12px;margin-bottom:34px}")
         .append("input{flex:1;font-size:22px;padding:16px 22px;border-radius:999px;border:2px solid #ffffff22;background:#ffffff12;color:#fff;outline:none}")
         .append("input:focus{border-color:#FF6A3D}")
         .append("button{font-size:20px;padding:0 30px;border-radius:999px;border:0;background:#FF6A3D;color:#fff}")
         .append("button:hover{filter:brightness(1.15)}")
         .append(".label{font-size:13px;letter-spacing:.2em;text-transform:uppercase;color:#FF6A3D;margin:0 0 14px}")
         .append(".grid{display:grid;grid-template-columns:repeat(3,1fr);gap:16px;margin-bottom:34px}")
         .append("a{color:inherit;text-decoration:none}")
         .append(".tile{display:flex;align-items:center;gap:14px;padding:16px;border-radius:16px;background:#ffffff0d;border:2px solid #ffffff12;font-size:19px}")
         .append(".tile:hover,.row:hover{border-color:#FF6A3D;background:#ffffff1a}")
         .append(".dot{width:42px;height:42px;border-radius:12px;display:flex;align-items:center;justify-content:center;font-weight:700;font-size:20px;color:#fff;flex:none}")
         .append(".row{display:block;padding:12px 16px;border-radius:12px;border:2px solid transparent;margin-bottom:6px}")
         .append(".row b{font-weight:500;font-size:18px;display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}")
         .append(".row span{color:#A9A3C6;font-size:14px}")
         .append(".help{color:#A9A3C6;font-size:14px;margin-top:26px;line-height:1.6}")
         .append("</style></head><body>")
         .append("<h1>Where to?</h1>")
         .append("<form onsubmit=\"var v=this.q.value.trim();if(/^[^ ]+\\.[^ ]+$/.test(v)){location.href=(/^https?:/i.test(v)?'':'https://')+v;return false}\" action='").append(SEARCH.substring(0, SEARCH.indexOf('?'))).append("'>")
         .append("<input name=q placeholder='Search Google or type a web address' autocomplete=off><button>Search</button></form>")
         .append("<p class=label>Quick links</p><div class=grid>");
        for (String[] q : QUICK) {
            h.append("<a class=tile href='").append(q[1]).append("'><span class=dot style='background:").append(q[2]).append("'>")
             .append(q[0].charAt(0)).append("</span>").append(q[0]).append("</a>");
        }
        h.append("</div>");
        String recent = prefs.getString("recent", "");
        if (!recent.isEmpty()) {
            h.append("<p class=label>Recently visited</p>");
            for (String line : recent.split("\n")) {
                String[] p = line.split("\t", 2);
                if (p.length < 2) continue;
                String host = Uri.parse(p[0]).getHost();
                h.append("<a class=row href='").append(Html.escapeHtml(p[0])).append("'><b>").append(Html.escapeHtml(p[1]))
                 .append("</b><span>").append(Html.escapeHtml(host == null ? p[0] : host)).append("</span></a>");
            }
        }
        h.append("<p class=help>Arrows move the pointer &middot; OK clicks &middot; push against an edge to scroll"
            + " &middot; Channel &uarr;&darr; jumps a page &middot; Back goes back</p></body></html>");
        web.loadDataWithBaseURL(null, h.toString(), "text/html", "utf-8", null);
    }

    // ---- Views ----

    private View button(int icon, final Runnable action) {
        ImageView v = new ImageView(this);
        v.setImageDrawable(new Icon(icon));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.setPadding(dp(10), dp(10), dp(10), dp(10));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, circle(0x88FF6A3D));
        bg.addState(new int[]{android.R.attr.state_hovered}, circle(0x33FFFFFF));
        bg.addState(new int[]{}, new ColorDrawable(0));
        v.setBackground(bg);
        v.setClickable(true);
        v.setFocusable(false);
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { action.run(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        lp.setMargins(dp(2), 0, dp(2), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private Drawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private Drawable pill() {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable on = new GradientDrawable();
        on.setCornerRadius(dp(22));
        on.setColor(0x22FFFFFF);
        on.setStroke(dp(2), HomeActivity.EMBER);
        GradientDrawable hover = new GradientDrawable();
        hover.setCornerRadius(dp(22));
        hover.setColor(0x26FFFFFF);
        hover.setStroke(dp(2), 0x55FFFFFF);
        GradientDrawable off = new GradientDrawable();
        off.setCornerRadius(dp(22));
        off.setColor(0x16FFFFFF);
        s.addState(new int[]{android.R.attr.state_focused}, on);
        s.addState(new int[]{android.R.attr.state_hovered}, hover);
        s.addState(new int[]{}, off);
        return s;
    }

    /** The on-screen pointer: an ember ring with a white center; half-filled over links, filled while OK is held. */
    static class Pointer extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float x, y;
        private final float r;
        private boolean overLink;

        void setOverLink(boolean over) {
            if (over == overLink) return;
            overLink = over;
            invalidate();
        }

        Pointer(Context c) {
            super(c);
            r = 12 * c.getResources().getDisplayMetrics().density;
            setClickable(false);
            setFocusable(false);
        }

        void moveTo(float nx, float ny) {
            x = nx;
            y = ny;
            invalidate();
        }

        @Override public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x55000000);
            c.drawCircle(x, y, r + r * 0.35f, p);
            p.setColor(isPressed() ? 0xCCFF6A3D : overLink ? 0x88FF6A3D : 0x40FFFFFF);
            c.drawCircle(x, y, overLink ? r * 1.15f : r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.25f);
            p.setColor(HomeActivity.EMBER);
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(x, y, r * 0.28f, p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) { return false; }
    }

    /** Toolbar glyphs drawn as strokes so they look the same on every TV font. */
    static class Icon extends Drawable {
        static final int BACK = 0, FORWARD = 1, RELOAD = 2, HOME = 3, ZOOM_OUT = 4, ZOOM_IN = 5;
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(int kind) {
            this.kind = kind;
            p.setColor(0xFFF4F1FA);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height(), s = Math.min(w, h);
            float cx = getBounds().centerX(), cy = getBounds().centerY(), u = s / 2f * 0.8f;
            p.setStrokeWidth(s * 0.1f);
            Path path = new Path();
            switch (kind) {
                case BACK: case FORWARD: {
                    float d = kind == BACK ? -1 : 1;
                    path.moveTo(cx - d * u, cy);
                    path.lineTo(cx + d * u, cy);
                    path.moveTo(cx + d * u * 0.1f, cy - u * 0.8f);
                    path.lineTo(cx + d * u, cy);
                    path.lineTo(cx + d * u * 0.1f, cy + u * 0.8f);
                    break;
                }
                case RELOAD: {
                    RectF o = new RectF(cx - u * 0.85f, cy - u * 0.85f, cx + u * 0.85f, cy + u * 0.85f);
                    path.addArc(o, -60, 300);
                    float ax = cx + u * 0.85f * (float) Math.cos(Math.toRadians(-60));
                    float ay = cy + u * 0.85f * (float) Math.sin(Math.toRadians(-60));
                    path.moveTo(ax - u * 0.55f, ay - u * 0.1f);
                    path.lineTo(ax, ay);
                    path.lineTo(ax + u * 0.05f, ay - u * 0.55f);
                    break;
                }
                case HOME:
                    path.moveTo(cx - u, cy - u * 0.05f);
                    path.lineTo(cx, cy - u * 0.9f);
                    path.lineTo(cx + u, cy - u * 0.05f);
                    path.moveTo(cx - u * 0.68f, cy - u * 0.3f);
                    path.lineTo(cx - u * 0.68f, cy + u * 0.85f);
                    path.lineTo(cx + u * 0.68f, cy + u * 0.85f);
                    path.lineTo(cx + u * 0.68f, cy - u * 0.3f);
                    break;
                case ZOOM_OUT: case ZOOM_IN: {
                    float r = u * 0.62f, gx = cx - u * 0.18f, gy = cy - u * 0.18f;
                    path.addCircle(gx, gy, r, Path.Direction.CW);
                    path.moveTo(gx + r * 0.72f, gy + r * 0.72f);
                    path.lineTo(cx + u, cy + u);
                    path.moveTo(gx - r * 0.5f, gy);
                    path.lineTo(gx + r * 0.5f, gy);
                    if (kind == ZOOM_IN) { path.moveTo(gx, gy - r * 0.5f); path.lineTo(gx, gy + r * 0.5f); }
                    break;
                }
            }
            c.drawPath(path, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 48; }
        @Override public int getIntrinsicHeight() { return 48; }
    }
}
