package com.simeon.home;

import android.accessibilityservice.AccessibilityService;
import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The phone remote: a small web server on port 8080 that serves the remote page and takes its commands over a WebSocket.
 *
 * Keys for the browser go straight to it (pointer, touchpad, typing). Keys for every other app go through
 * {@link Injector}, a helper this starts as the shell user, since apps can't press keys in other apps.
 * Without the helper, Back, Home and volume still work through the home guard and the audio service.
 */
final class RemoteServer {
    static final int PORT = 8080;
    private static final String TAG = "HomeRemote";
    private static final long REPEAT_DELAY = 400, REPEAT_EVERY = 60, MAX_HOLD = 15000;
    private static final long RELAUNCH_GAP = 15000;
    // The browser handles these itself; everything else goes to whatever app is on screen.
    private static final Set<Integer> BROWSER_KEYS = new HashSet<>();
    static {
        for (int k : new int[]{KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_CHANNEL_UP,
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_GUIDE,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP,
                KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD}) BROWSER_KEYS.add(k);
    }

    /** Apps whose search page opens from a web address; others are tried with Android's own search request. */
    private static final Map<String, String> APP_SEARCH = new HashMap<>();
    static {
        APP_SEARCH.put("com.google.android.youtube.tv", "https://www.youtube.com/results?search_query=");
        APP_SEARCH.put("com.google.android.youtube", "https://www.youtube.com/results?search_query=");
        APP_SEARCH.put("com.netflix.ninja", "https://www.netflix.com/search?q=");
        APP_SEARCH.put("com.amazon.amazonvideo.livingroom", "https://app.primevideo.com/search?phrase=");
    }

    private static RemoteServer instance;

    static synchronized void start(Context c) {
        if (instance != null) return;
        instance = new RemoteServer(c.getApplicationContext());
        instance.listen();
    }

    /** Something the remote shows changed (app on screen, browser page, helper state). */
    static void changed() {
        RemoteServer r = instance;
        if (r != null) r.worker.post(r.pushState);
    }

    /** The home guard saw a new window; ignore anything that isn't a full-screen app (keyboards, toasts, dialogs). */
    static void foreground(String pkg, String cls) {
        RemoteServer r = instance;
        if (r == null || pkg == null || cls == null || pkg.equals(r.fgPkg)) return;
        try {
            ActivityInfo ai = r.app.getPackageManager().getActivityInfo(new ComponentName(pkg, cls), 0);
            r.fgPkg = pkg;
            r.fgLabel = pkg.equals(r.app.getPackageName()) ? "Home" : String.valueOf(ai.applicationInfo.loadLabel(r.app.getPackageManager()));
            changed();
        } catch (PackageManager.NameNotFoundException notAnActivity) { }
    }

    /** The screen went on or off. */
    static void power() { changed(); }

    /** The TV just woke up: make sure the key helper is still there, and drop a sleep timer set before it was turned off. */
    static void woke() {
        final RemoteServer r = instance;
        if (r != null) r.worker.post(new Runnable() { public void run() { r.sleepIn(0); r.ensureHelper(); } });
    }

    /** The address to give the phone, e.g. http://192.168.40.5:8080, or null when the TV is offline. */
    static String address() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return "http://" + a.getHostAddress() + (PORT == 80 ? "" : ":" + PORT);
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private final Context app;
    private final PowerManager power;
    private final Handler worker;    // commands, key repeats and helper I/O, in order, off the main thread
    private final ExecutorService launcher = Executors.newSingleThreadExecutor(); // waits on adb, which can take a while
    private final List<Client> clients = new CopyOnWriteArrayList<>();
    private final Map<Integer, Held> held = new HashMap<>();
    private final String token;
    private final Map<String, byte[]> iconCache = new HashMap<>();

    private volatile String fgPkg = "", fgLabel = "";
    private volatile String helper = "starting"; // ok | starting | allow | unavailable
    private volatile boolean launching;
    private long lastLaunch = -RELAUNCH_GAP;
    private Socket helperSocket;
    private OutputStream helperOut;
    private long sleepAt; // when the sleep timer ends (elapsedRealtime), 0 when it's off. Worker thread.

    private RemoteServer(Context c) {
        app = c;
        power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        stayReachable();
        HandlerThread t = new HandlerThread("remote");
        t.start();
        worker = new Handler(t.getLooper());
        SharedPreferences p = c.getSharedPreferences("remote", Context.MODE_PRIVATE);
        String tk = p.getString("token", null);
        if (tk == null) {
            byte[] b = new byte[16];
            new SecureRandom().nextBytes(b);
            tk = Base64.encodeToString(b, Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING);
            p.edit().putString("token", tk).apply();
        }
        token = tk;
    }

    private void listen() {
        new Thread("remote-http") {
            @Override public void run() {
                while (true) {
                    try (ServerSocket server = new ServerSocket()) {
                        server.setReuseAddress(true);
                        server.bind(new InetSocketAddress(PORT));
                        while (true) {
                            final Socket s = server.accept();
                            new Thread("remote-client") {
                                @Override public void run() { serve(s); }
                            }.start();
                        }
                    } catch (IOException e) {
                        Log.w(TAG, "server: " + e);
                        SystemClock.sleep(3000);
                    }
                }
            }
        }.start();
        worker.post(new Runnable() { public void run() { ensureHelper(); } });
        worker.postDelayed(keepAlive, 20000);
    }

    // ---- HTTP ----

    private void serve(Socket s) {
        try {
            s.setSoTimeout(20000);
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String request = line(in);
            if (request == null) return;
            Map<String, String> headers = new HashMap<>();
            for (String h; (h = line(in)) != null && !h.isEmpty(); ) {
                int i = h.indexOf(':');
                if (i > 0) headers.put(h.substring(0, i).trim().toLowerCase(Locale.US), h.substring(i + 1).trim());
            }
            String[] parts = request.split(" ");
            if (parts.length < 2) return;
            String path = parts[1], query = "";
            int q = path.indexOf('?');
            if (q >= 0) { query = path.substring(q + 1); path = path.substring(0, q); }

            // Only the remote page itself and apps may connect: not some web page that's open on a phone or computer here.
            String host = headers.get("host"), origin = headers.get("origin");
            if (host == null || !host.matches("(?i)(\\d+(\\.\\d+){3}|\\[[0-9a-f:]+\\]|localhost|[^.:]+|.*\\.(local|lan|home))(:\\d+)?")
                || origin != null && !origin.equalsIgnoreCase("http://" + host)) {
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
                return;
            }
            if (path.equals("/ws") && headers.containsKey("sec-websocket-key")) {
                webSocket(s, in, out, headers.get("sec-websocket-key"));
                return;
            }
            switch (path) {
                case "/": case "/index.html":
                    respond(out, "text/html; charset=utf-8", page(), false);
                    break;
                case "/manifest.webmanifest":
                    respond(out, "application/manifest+json", ("{\"name\":\"TV Remote\",\"short_name\":\"TV Remote\",\"start_url\":\"/\",\"display\":\"standalone\","
                        + "\"background_color\":\"#0A0B18\",\"theme_color\":\"#0A0B18\",\"icons\":[{\"src\":\"/icon.png\",\"sizes\":\"192x192\",\"type\":\"image/png\"}]}").getBytes("UTF-8"), true);
                    break;
                case "/icon.png":
                    respond(out, "image/png", appIcon(), true);
                    break;
                case "/apps":
                    respond(out, "application/json", apps().getBytes("UTF-8"), false);
                    break;
                case "/appicon":
                    byte[] icon = icon(URLDecoder.decode(query.replaceFirst("^pkg=", ""), "UTF-8"));
                    if (icon != null) respond(out, "image/png", icon, true);
                    else out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
                    break;
                default:
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
            }
            out.flush();
        } catch (Exception e) {
            Log.d(TAG, "client: " + e);
        } finally {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != -1; ) {
            if (c == '\n') return b.toString();
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IOException("line too long");
        }
        return b.length() == 0 ? null : b.toString();
    }

    private static void respond(OutputStream out, String type, byte[] body, boolean cache) throws IOException {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
            + "\r\nCache-Control: " + (cache ? "max-age=86400" : "no-cache") + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.write(body);
    }

    private byte[] page() throws IOException {
        int id = app.getResources().getIdentifier("remote", "raw", app.getPackageName());
        try (InputStream in = app.getResources().openRawResource(id)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }

    /** Launchable apps, the same ones the home screen shows. */
    private String apps() throws JSONException {
        PackageManager pm = app.getPackageManager();
        List<JSONObject> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                String pkg = r.activityInfo.packageName;
                if (pkg.equals(app.getPackageName()) || pkg.equals(HomeActivity.TV_SETTINGS) || HomeActivity.HIDDEN.contains(pkg) || !seen.add(pkg)) continue;
                String label = pkg.equals(HomeActivity.STORE) ? "App Store" : String.valueOf(r.loadLabel(pm));
                list.add(new JSONObject().put("label", label).put("pkg", pkg));
            }
        }
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return a.optString("label").compareToIgnoreCase(b.optString("label")); }
        });
        JSONArray a = new JSONArray();
        for (JSONObject o : list) a.put(o);
        return a.toString();
    }

    private byte[] icon(String pkg) {
        synchronized (iconCache) {
            if (iconCache.containsKey(pkg)) return iconCache.get(pkg);
        }
        byte[] png = null;
        try {
            Drawable d = app.getPackageManager().getApplicationIcon(pkg);
            Bitmap b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 96, 96);
            d.draw(new Canvas(b));
            png = png(b);
        } catch (PackageManager.NameNotFoundException ignored) { }
        synchronized (iconCache) { iconCache.put(pkg, png); }
        return png;
    }

    /** The home-screen icon for the remote page: the browser pointer's ember ring on a night tile. */
    private byte[] appIcon() {
        int n = 192;
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, n, n, HomeActivity.NIGHT_TOP, HomeActivity.NIGHT_LOW, Shader.TileMode.CLAMP));
        c.drawRect(new RectF(0, 0, n, n), p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(n * 0.07f);
        p.setColor(HomeActivity.EMBER);
        c.drawCircle(n / 2f, n / 2f, n * 0.27f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(HomeActivity.TEXT);
        c.drawCircle(n / 2f, n / 2f, n * 0.08f, p);
        return png(b);
    }

    private static byte[] png(Bitmap b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return o.toByteArray();
    }

    // ---- WebSocket ----

    private class Client {
        final Socket socket;
        final OutputStream out;

        Client(Socket s, OutputStream o) { socket = s; out = o; }

        synchronized void send(int opcode, byte[] data) throws IOException {
            ByteArrayOutputStream f = new ByteArrayOutputStream(data.length + 10);
            f.write(0x80 | opcode);
            if (data.length < 126) {
                f.write(data.length);
            } else if (data.length < 65536) {
                f.write(126);
                f.write(data.length >> 8);
                f.write(data.length & 0xff);
            } else {
                f.write(127);
                for (int i = 7; i >= 0; i--) f.write(i >= 4 ? 0 : (data.length >> (8 * i)) & 0xff);
            }
            f.write(data);
            out.write(f.toByteArray());
            out.flush();
        }

        void sendText(String s) {
            try { send(1, s.getBytes("UTF-8")); } catch (IOException e) { drop(this); }
        }
    }

    private void webSocket(Socket s, InputStream in, OutputStream out, String key) throws Exception {
        String accept = Base64.encodeToString(MessageDigest.getInstance("SHA-1")
            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("UTF-8")), Base64.NO_WRAP);
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
            + accept + "\r\n\r\n").getBytes("UTF-8"));
        out.flush();
        s.setSoTimeout(0);
        final Client c = new Client(s, out);
        clients.add(c);
        worker.post(pushState);
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        try {
            while (true) {
                int b0 = in.read(), b1 = in.read();
                if (b0 < 0 || b1 < 0) break;
                int op = b0 & 0x0f;
                long len = b1 & 0x7f;
                if (len == 126) len = (in.read() << 8) | in.read();
                else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | in.read(); }
                if (len > 1 << 16) break;
                byte[] mask = new byte[4];
                if ((b1 & 0x80) != 0) readFully(in, mask);
                byte[] data = new byte[(int) len];
                readFully(in, data);
                for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];
                if (op == 8) { c.send(8, new byte[0]); break; }
                if (op == 9) { c.send(10, data); continue; }
                if (op != 0 && op != 1) continue;
                message.write(data);
                if ((b0 & 0x80) == 0) continue; // more fragments to come
                final String text = message.toString("UTF-8");
                message.reset();
                worker.post(new Runnable() {
                    @Override public void run() { command(c, text); }
                });
            }
        } finally {
            drop(c);
        }
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        for (int off = 0; off < b.length; ) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new IOException("closed");
            off += n;
        }
    }

    private void drop(final Client c) {
        if (!clients.remove(c)) return;
        try { c.socket.close(); } catch (IOException ignored) { }
        // A phone that vanished mid-press must not leave a key held down.
        worker.post(new Runnable() {
            @Override public void run() {
                for (Held h : new ArrayList<>(held.values())) if (h.owner == c) release(h.code);
            }
        });
    }

    private final Runnable keepAlive = new Runnable() {
        @Override public void run() {
            for (Client c : clients) {
                try { c.send(9, new byte[0]); } catch (IOException e) { drop(c); }
            }
            worker.postDelayed(this, 20000);
        }
    };

    private final Runnable pushState = new Runnable() {
        @Override public void run() {
            if (clients.isEmpty()) return;
            String s = state();
            for (Client c : clients) c.sendText(s);
        }
    };

    private String state() {
        try {
            BrowserActivity b = BrowserActivity.live;
            JSONObject o = new JSONObject()
                .put("t", "state")
                .put("v", 6) // from 5 on, commands with an id are answered, and "sleep" and "search" exist; from 6 on, "page" and "visited"
                .put("on", power.isInteractive())
                .put("app", b != null ? "Browser" : fgLabel)
                .put("pkg", fgPkg)
                .put("browser", b != null)
                .put("helper", helper);
            if (sleepAt > 0) o.put("sleepMin", (int) Math.ceil(Math.max(0, sleepAt - SystemClock.elapsedRealtime()) / 60000.0));
            if (b != null) o.put("url", b.pageUrl).put("title", b.pageTitle).put("editing", b.editing);
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    // ---- Commands from the phone (worker thread) ----

    private void command(Client c, String text) {
        JSONObject j;
        try { j = new JSONObject(text); } catch (JSONException e) { return; }
        BrowserActivity b = BrowserActivity.live;
        String result = "ok";
        String type = j.optString("t");
        // Counts as using the TV, so the home guard doesn't cover what's about to open with Home after waking it.
        if (!type.equals("hello") && !type.equals("wake")) HomeGuard.lastKey = SystemClock.uptimeMillis();
        switch (type) {
            case "hello":
                c.sendText(state());
                break;
            case "key": {
                int code = j.optInt("code");
                String a = j.optString("a", "press");
                if (a.equals("down")) hold(c, code);
                else if (a.equals("up")) release(code);
                else { key(code, true, 0); key(code, false, 0); }
                break;
            }
            case "text":
                if (b != null) b.remoteText(j.optString("s"));
                else helperSend("text " + enc(j.optString("s")));
                break;
            case "del":
                for (int i = 0, n = Math.min(j.optInt("n", 1), 200); i < n; i++) {
                    if (b != null) b.remoteDelete();
                    else { key(KeyEvent.KEYCODE_DEL, true, 0); key(KeyEvent.KEYCODE_DEL, false, 0); }
                }
                break;
            case "enter":
                if (b != null) b.remoteEnter();
                else { key(KeyEvent.KEYCODE_ENTER, true, 0); key(KeyEvent.KEYCODE_ENTER, false, 0); }
                break;
            case "move":
                if (b != null) b.remoteMove((float) j.optDouble("x", 0), (float) j.optDouble("y", 0));
                break;
            case "scroll":
                if (b != null) b.remoteScroll((float) j.optDouble("x", 0), (float) j.optDouble("y", 0));
                break;
            case "click":
                if (b != null) b.remoteClick();
                break;
            case "touch":
                if (b != null) b.remoteTouch("down".equals(j.optString("a")));
                break;
            case "nav":
                if (b != null) b.remoteNav(j.optString("a"));
                break;
            case "open":
                open(j.optString("q"));
                break;
            case "visited":
                result = BrowserActivity.visitedBefore(app, j.optString("q"));
                break;
            case "page":
                usePage(c, j);
                return;
            case "launch":
                if (!launch(j.optString("pkg"))) result = "missing";
                break;
            case "search":
                result = search(j.optString("pkg"), j.optString("q"));
                break;
            case "wake":
                wake();
                break;
            case "sleep":
                if (j.optInt("min") > 0 && !canSleep()) { result = "unavailable"; break; }
                sleepIn(j.optInt("min"));
                break;
            default:
                result = "unknown";
        }
        answer(c, j, result);
    }

    /** The voice app numbers its commands so it can say whether they worked; the remote page doesn't. */
    private static void answer(Client c, JSONObject command, String result) {
        if (!command.has("id")) return;
        try {
            c.sendText(new JSONObject().put("t", "ack").put("id", command.opt("id")).put("result", result).toString());
        } catch (JSONException ignored) { }
    }

    /** Page work waits for pages to load, so it has its own thread and the remote's buttons stay quick. */
    private final java.util.concurrent.ExecutorService pages = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** When the browser was last asked to open. */
    private volatile long openedAt = -15000;

    private void usePage(final Client c, final JSONObject j) {
        pages.execute(new Runnable() {
            @Override public void run() {
                String result = "nobrowser";
                try {
                    // It may be opening right now, which takes a while when the TV has just been turned on.
                    long until = Math.max(SystemClock.elapsedRealtime(), openedAt + 15000);
                    while (BrowserActivity.live == null && SystemClock.elapsedRealtime() < until) Thread.sleep(300);
                    BrowserActivity b = BrowserActivity.live;
                    if (b != null) result = b.page(j.optString("a", "look"), j.optInt("n"), j.optString("s"), j.optBoolean("enter"));
                } catch (Exception e) {
                    Log.w(TAG, "page: " + e);
                    result = "failed";
                }
                answer(c, j, result);
            }
        });
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (IOException e) { return ""; }
    }

    private void open(String q) {
        if (q.trim().isEmpty()) return;
        BrowserActivity b = BrowserActivity.live;
        if (b != null) { b.remoteOpen(q); return; }
        openedAt = SystemClock.elapsedRealtime();
        app.startActivity(new Intent(app, BrowserActivity.class).putExtra(BrowserActivity.EXTRA_GO, q)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** False when that app isn't on the TV or won't open. */
    private boolean launch(String pkg) {
        Intent i;
        if (pkg.equals("home")) { HomeGuard.showHome(app); return true; }
        if (pkg.equals("browser")) i = new Intent(app, BrowserActivity.class);
        else if (pkg.equals("settings")) i = new Intent(Settings.ACTION_SETTINGS);
        else {
            PackageManager pm = app.getPackageManager();
            i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        }
        return start(i);
    }

    private boolean start(Intent i) {
        try {
            app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            Log.w(TAG, "start " + i + ": " + e);
            return false;
        }
    }

    /** Searches inside an app: "ok", "opened" when the app only opened (it takes no searches from outside), or "missing". */
    private String search(String pkg, String q) {
        List<Intent> tries = new ArrayList<>();
        if (APP_SEARCH.containsKey(pkg)) tries.add(new Intent(Intent.ACTION_VIEW, Uri.parse(APP_SEARCH.get(pkg) + Uri.encode(q))));
        tries.add(new Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, q));
        for (Intent i : tries) {
            i.setPackage(pkg);
            if (i.resolveActivity(app.getPackageManager()) != null && start(i)) return "ok";
        }
        return launch(pkg) ? "opened" : "missing";
    }

    // ---- Turning on from the phone ----

    /**
     * Keeps the processor and Wi-Fi up while the screen is off, so the phone can still reach the TV to turn it on.
     * Without this it suspends in standby and leaves the network. Costs some standby power.
     */
    private void stayReachable() {
        cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "home:reachable");
        cpuLock.acquire();
        WifiManager wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        if (wifi == null) return;
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "home:reachable");
        wifiLock.acquire();
    }

    // Both kept: a lock nobody holds on to is garbage-collected, and that releases it.
    private PowerManager.WakeLock cpuLock;
    private WifiManager.WifiLock wifiLock;

    @SuppressWarnings("deprecation")
    private void wake() {
        if (power.isInteractive()) return;
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE,
            "home:wake").acquire(5000);
        // The remote's own route too, for firmware that ignores apps.
        if (helperSend("key " + KeyEvent.KEYCODE_WAKEUP + " down 0")) helperSend("key " + KeyEvent.KEYCODE_WAKEUP + " up 0");
    }

    // ---- Sleep timer (worker thread) ----

    /** Whether anything here can turn the TV off: the key helper, or (Android 9+) the home guard. */
    private boolean canSleep() {
        return helperOut != null || helperConnect() || (Build.VERSION.SDK_INT >= 28 && HomeGuard.instance != null);
    }

    /** Turns the TV off in this many minutes; 0 cancels. */
    private void sleepIn(int minutes) {
        worker.removeCallbacks(sleepWarning);
        worker.removeCallbacks(sleepNow);
        boolean wasOn = sleepAt > 0;
        sleepAt = 0;
        if (minutes > 0) {
            long ms = Math.min(minutes, 12 * 60) * 60000L;
            sleepAt = SystemClock.elapsedRealtime() + ms;
            if (ms > 60000) worker.postDelayed(sleepWarning, ms - 60000);
            worker.postDelayed(sleepNow, ms);
        }
        if (wasOn || sleepAt > 0) changed();
    }

    private final Runnable sleepWarning = new Runnable() {
        @Override public void run() {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() { Toast.makeText(app, "Turning off in 1 minute", Toast.LENGTH_LONG).show(); }
            });
        }
    };

    private final Runnable sleepNow = new Runnable() {
        @Override public void run() {
            sleepAt = 0;
            changed();
            // SLEEP rather than POWER, which would turn the TV back on if it were already off.
            if (helperSend("key " + KeyEvent.KEYCODE_SLEEP + " down 0")) helperSend("key " + KeyEvent.KEYCODE_SLEEP + " up 0");
            else if (Build.VERSION.SDK_INT >= 28 && HomeGuard.instance != null)
                HomeGuard.instance.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
        }
    };

    // ---- Keys ----

    private class Held implements Runnable {
        final int code;
        final Client owner;
        final long since = SystemClock.uptimeMillis();
        int repeat;

        Held(int code, Client owner) { this.code = code; this.owner = owner; }

        @Override public void run() {
            if (SystemClock.uptimeMillis() - since > MAX_HOLD) { release(code); return; }
            key(code, true, ++repeat);
            worker.postDelayed(this, REPEAT_EVERY);
        }
    }

    /** Key held on the phone: press it, then repeat like a real remote until it's let go. */
    private void hold(Client c, int code) {
        release(code);
        Held h = new Held(code, c);
        held.put(code, h);
        key(code, true, 0);
        worker.postDelayed(h, REPEAT_DELAY);
    }

    private void release(int code) {
        Held h = held.remove(code);
        if (h == null) return;
        worker.removeCallbacks(h);
        key(code, false, 0);
    }

    private void key(int code, boolean down, int repeat) {
        BrowserActivity b = BrowserActivity.live;
        if (b != null && BROWSER_KEYS.contains(code)) { b.remoteKey(code, down, repeat); return; }
        if (helperSend("key " + code + " " + (down ? "down" : "up") + " " + repeat)) return;
        if (down && repeat == 0) fallbackKey(code);
    }

    /** What still works without the helper. */
    private void fallbackKey(int code) {
        AudioManager audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        HomeGuard guard = HomeGuard.instance;
        switch (code) {
            case KeyEvent.KEYCODE_HOME: HomeGuard.showHome(app); break;
            case KeyEvent.KEYCODE_BACK: if (guard != null) guard.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); break;
            case KeyEvent.KEYCODE_VOLUME_UP: audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); break;
            case KeyEvent.KEYCODE_VOLUME_DOWN: audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); break;
            case KeyEvent.KEYCODE_VOLUME_MUTE: audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI); break;
        }
    }

    // ---- The key helper (Injector) ----

    private boolean helperSend(String line) {
        for (int attempt = 0; attempt < 2; attempt++) {
            if (helperOut == null && !helperConnect()) break;
            try {
                helperOut.write((line + "\n").getBytes("UTF-8"));
                helperOut.flush();
                return true;
            } catch (IOException e) {
                helperClose();
            }
        }
        ensureHelper();
        return false;
    }

    private boolean helperConnect() {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", Injector.PORT), 400);
            s.setSoTimeout(1500);
            s.setTcpNoDelay(true);
            OutputStream o = s.getOutputStream();
            o.write((token + "\nping\n").getBytes("UTF-8"));
            o.flush();
            // A helper from before an app update still answers for a few seconds; only this version's will do.
            String pong = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8")).readLine();
            if (!("pong " + app.getApplicationInfo().sourceDir).equals(pong)) throw new IOException("wrong helper");
            s.setSoTimeout(0);
            helperSocket = s;
            helperOut = o;
            setHelper("ok");
            return true;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) { }
            return false;
        }
    }

    private void helperClose() {
        try { if (helperSocket != null) helperSocket.close(); } catch (IOException ignored) { }
        helperSocket = null;
        helperOut = null;
    }

    /** Connects to the helper, starting it through adb if it isn't running. Worker thread. */
    private void ensureHelper() {
        if (helperOut != null || helperConnect() || launching) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunch < RELAUNCH_GAP) return;
        lastLaunch = now;
        launching = true;
        setHelper("starting");
        final String apk = app.getApplicationInfo().sourceDir;
        launcher.execute(new Runnable() {
            @Override public void run() {
                String result = "unavailable";
                try {
                    // First, two settings that keep the TV on Wi-Fi with its screen off (see stayReachable).
                    // The trailing sleep keeps the shell alive until setsid has detached the helper: when the shell
                    // exits, adbd ends the session and would take a not-yet-detached helper down with it.
                    // Stops a helper left from an earlier install first. Neither Injecto[r] nor Inj""ector matches
                    // the pattern as written, so pkill can't hit this shell's own command line.
                    String out = Adb.shell(app, "settings put global wifi_sleep_policy 2; dumpsys deviceidle whitelist +" + app.getPackageName() + " >/dev/null 2>&1;"
                        + " pkill -f 'com.simeon.home.Injecto[r]'; sleep 0.3; S=$(command -v setsid);"
                        + " CLASSPATH=" + apk + " $S nohup app_process / com.simeon.home.Inj\"\"ector " + token
                        + " </dev/null >/data/local/tmp/home-remote.log 2>&1 & sleep 2", 90000, new Runnable() {
                            @Override public void run() { setHelper("allow"); }
                        });
                    if (!out.trim().isEmpty()) Log.i(TAG, "helper launch said: " + out.trim());
                    result = "starting";
                } catch (Adb.NotAllowed e) {
                    result = "allow";
                } catch (IOException e) {
                    Log.w(TAG, "starting helper: " + e);
                }
                final String r = result;
                worker.post(new Runnable() {
                    @Override public void run() {
                        launching = false;
                        if (r.equals("starting")) {
                            // The TV's first start of the helper after an install can take several seconds.
                            for (int i = 0; i < 75 && !helperConnect(); i++) SystemClock.sleep(200);
                            if (helperOut == null) setHelper("unavailable");
                        } else {
                            setHelper(r);
                        }
                    }
                });
            }
        });
    }

    private void setHelper(String s) {
        if (s.equals(helper)) return;
        helper = s;
        Log.i(TAG, "helper: " + s);
        changed();
    }
}
