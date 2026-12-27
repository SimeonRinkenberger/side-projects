package com.simeon.home;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;

/**
 * Presses keys in any app for the phone remote.
 *
 * Not part of the app proper: {@link RemoteServer} starts it through {@link Adb} as
 * {@code CLASSPATH=<this apk> app_process / com.simeon.home.Injector <token>}, so it runs as the shell user,
 * which (unlike an app) may inject input. It listens on 127.0.0.1 only, for lines of:
 * <pre>
 *   &lt;token&gt;                   first line; anything else and the connection is dropped
 *   key &lt;code&gt; down|up &lt;repeat&gt;
 *   text &lt;url-encoded&gt;
 *   ping                      answered with "pong &lt;apk it runs from&gt;"
 * </pre>
 * It exits by itself once the app is updated (its APK disappears), so the new version can start a fresh one.
 */
public final class Injector {
    static final int PORT = 8781;

    private static Object inputManager;
    private static Method inject;
    private static final long[] downAt = new long[512];

    public static void main(String[] args) throws Exception {
        final String token = args[0];
        final File apk = new File(System.getProperty("java.class.path"));

        Class<?> c;
        try {
            c = Class.forName("android.hardware.input.InputManagerGlobal"); // Android 14+
        } catch (ClassNotFoundException e) {
            c = Class.forName("android.hardware.input.InputManager");
        }
        inputManager = c.getMethod("getInstance").invoke(null);
        inject = c.getMethod("injectInputEvent", InputEvent.class, int.class);

        ServerSocket server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT)); // throws if one is already running
        System.err.println("Injector listening on " + PORT);

        Thread watch = new Thread() {
            @Override public void run() {
                while (true) {
                    SystemClock.sleep(5000);
                    if (!apk.exists()) { System.err.println("App updated; exiting"); System.exit(0); }
                }
            }
        };
        watch.setDaemon(true);
        watch.start();

        while (true) {
            final Socket s = server.accept();
            new Thread() {
                @Override public void run() { serve(s, token); }
            }.start();
        }
    }

    private static void serve(Socket s, String token) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            OutputStream out = s.getOutputStream();
            if (!token.equals(in.readLine())) return;
            String line;
            while ((line = in.readLine()) != null) {
                String[] p = line.split(" ", 4);
                switch (p[0]) {
                    case "key":
                        key(Integer.parseInt(p[1]), "down".equals(p[2]), Integer.parseInt(p[3]));
                        break;
                    case "text":
                        text(URLDecoder.decode(p[1], "UTF-8"));
                        break;
                    case "ping":
                        out.write(("pong " + System.getProperty("java.class.path") + "\n").getBytes("UTF-8"));
                        out.flush();
                        break;
                }
            }
        } catch (Exception e) {
            System.err.println("Client: " + e);
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private static void key(int code, boolean down, int repeat) throws Exception {
        if (code <= 0 || code >= downAt.length) return;
        long now = SystemClock.uptimeMillis();
        if (down && repeat == 0) downAt[code] = now;
        long when = downAt[code] == 0 ? now : downAt[code];
        send(new KeyEvent(when, now, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, code, repeat, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
        if (!down) downAt[code] = 0;
    }

    /** Types text the way a hardware keyboard would; characters it has no key for are sent as a text event. */
    private static void text(String t) throws Exception {
        KeyCharacterMap map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            i += ch.length();
            KeyEvent[] events = map.getEvents(ch.toCharArray());
            if (events != null) {
                for (KeyEvent e : events) send(KeyEvent.changeTimeRepeat(e, SystemClock.uptimeMillis(), 0));
            } else {
                send(new KeyEvent(SystemClock.uptimeMillis(), ch, KeyCharacterMap.VIRTUAL_KEYBOARD, 0));
            }
        }
    }

    private static void send(KeyEvent e) throws Exception {
        inject.invoke(inputManager, e, 0); // 0 = asynchronous, don't wait for the app to handle it
    }
}
