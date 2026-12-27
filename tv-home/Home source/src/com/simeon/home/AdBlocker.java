package com.simeon.home;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Network ad and tracker blocking for the browser.
 *
 * WebView can't run extensions like uBlock Origin, so this blocks requests to the servers on the same
 * public host lists uBlock Origin ships with (Peter Lowe's list), plus the StevenBlack unified list.
 * Lists are cached on the TV and refreshed weekly in the background.
 */
final class AdBlocker {
    private static final String TAG = "AdBlocker";
    private static final String[] LISTS = {
        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
    };
    private static final long REFRESH = 7L * 24 * 60 * 60 * 1000;
    private static final Set<String> NOT_HOSTS = new HashSet<>(java.util.Arrays.asList(
        "localhost", "localhost.localdomain", "local", "broadcasthost", "0.0.0.0", "ip6-localhost", "ip6-loopback"));

    private static volatile Set<String> blocked = Collections.emptySet();
    private static boolean started;

    private AdBlocker() { }

    /** Loads the cached list, then refreshes it from the internet if it's missing or a week old. */
    static synchronized void start(Context context) {
        if (started) return;
        started = true;
        final File cache = new File(context.getFilesDir(), "blocklist.txt");
        new Thread(new Runnable() {
            @Override public void run() {
                if (cache.exists()) blocked = read(cache);
                if (!cache.exists() || System.currentTimeMillis() - cache.lastModified() > REFRESH) refresh(cache);
            }
        }, "adblock-lists").start();
    }

    /** True if this host or any parent domain (ads.example.com -> example.com) is on a list. */
    static boolean blocks(Uri url) {
        String host = url.getHost();
        if (host == null) return false;
        Set<String> set = blocked;
        if (set.isEmpty()) return false;
        host = host.toLowerCase();
        while (true) {
            if (set.contains(host)) return true;
            int dot = host.indexOf('.');
            if (dot < 0 || host.indexOf('.', dot + 1) < 0) return false; // stop at the registrable domain
            host = host.substring(dot + 1);
        }
    }

    private static void refresh(File cache) {
        Set<String> fresh = new HashSet<>();
        for (String list : LISTS) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(list).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                    parse(r, fresh);
                } finally {
                    c.disconnect();
                }
            } catch (Exception e) {
                Log.w(TAG, "Couldn't fetch " + list, e);
            }
        }
        if (fresh.size() < 1000) return; // a failed download shouldn't wipe out a good cached list
        blocked = fresh;
        File tmp = new File(cache.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8")) {
            for (String h : fresh) w.write(h + "\n");
        } catch (Exception e) {
            Log.w(TAG, "Couldn't save list", e);
            return;
        }
        tmp.renameTo(cache);
        Log.i(TAG, "Blocklist updated: " + fresh.size() + " hosts");
    }

    private static Set<String> read(File cache) {
        Set<String> set = new HashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(cache), "UTF-8"))) {
            parse(r, set);
        } catch (Exception e) {
            Log.w(TAG, "Couldn't read cached list", e);
        }
        return set;
    }

    /** Accepts hosts-file lines ("0.0.0.0 ads.example.com"), adblock domain rules ("||ads.example.com^") and bare hosts. */
    private static void parse(BufferedReader r, Set<String> out) throws java.io.IOException {
        String line;
        while ((line = r.readLine()) != null) {
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash);
            line = line.trim();
            if (line.isEmpty() || line.startsWith("!")) continue;
            String host;
            if (line.startsWith("||") && line.endsWith("^")) {
                host = line.substring(2, line.length() - 1);
            } else {
                String[] parts = line.split("\\s+");
                host = parts.length >= 2 ? parts[1] : parts[0];
            }
            host = host.toLowerCase();
            if (host.indexOf('.') > 0 && !NOT_HOSTS.contains(host) && host.matches("[a-z0-9._-]+")) out.add(host);
        }
    }
}
