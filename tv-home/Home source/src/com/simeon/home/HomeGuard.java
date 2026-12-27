package com.simeon.home;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Keeps the home screen in charge.
 *
 * Pressing power on the remote only wakes the TV from standby (no BOOT_COMPLETED), and the
 * firmware then resumes whatever was last on screen. The stock launcher also has a way of
 * coming back after updates. This service, which the system keeps running, fixes both:
 * it shows Home whenever the screen turns on, and replaces the stock launcher any time it appears.
 */
public class HomeGuard extends AccessibilityService {
    private static final String[] STOCK_LAUNCHERS = {
        "com.google.android.tvlauncher",
        "com.google.android.leanbacklauncher",
        "com.google.android.apps.tv.launcherx",
    };
    // Re-checks after waking, in case the firmware resumes an app a moment after the screen comes on.
    private static final long[] WAKE_CHECKS = {0, 1500, 4000};
    private static final long BOOT_WINDOW = 3 * 60 * 1000;
    private static final long WAKE_DEDUPE = 10 * 1000;

    /** Last time the user pressed any remote key. Wake checks back off once they have. */
    static volatile long lastKey;
    /** The running guard, for the phone remote's Back when its key helper isn't available. */
    static volatile HomeGuard instance;

    private final Handler handler = new Handler();
    private long wokeAt;

    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            onWake();
        }
    };

    private final Runnable wakeCheck = new Runnable() {
        @Override public void run() {
            if (lastKey < wokeAt) showHome(HomeGuard.this);
        }
    };

    static void showHome(Context c) {
        Intent i = new Intent(c, HomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        c.startActivity(i);
    }

    // The display turning on is seen ~3s sooner than the SCREEN_ON broadcast on this TV.
    private final DisplayManager.DisplayListener display = new DisplayManager.DisplayListener() {
        private int last = Display.STATE_ON;

        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY) return;
            int state = displays.getDisplay(id).getState();
            if (state == Display.STATE_ON && last != Display.STATE_ON) onWake();
            if (state != last) RemoteServer.power();
            last = state;
        }

        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
    };
    private DisplayManager displays;

    @Override protected void onServiceConnected() {
        instance = this;
        RemoteServer.start(this);
        displays = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        displays.registerDisplayListener(display, handler);
        registerReceiver(screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON));
        // Connected right after a cold boot: treat it like waking up.
        if (SystemClock.uptimeMillis() < BOOT_WINDOW) onWake();
    }

    @Override public boolean onUnbind(Intent intent) {
        instance = null;
        try { unregisterReceiver(screenOn); } catch (IllegalArgumentException ignored) { }
        displays.unregisterDisplayListener(display);
        handler.removeCallbacksAndMessages(null);
        return super.onUnbind(intent);
    }

    private void onWake() {
        long now = SystemClock.uptimeMillis();
        if (wokeAt != 0 && now - wokeAt < WAKE_DEDUPE) return; // display listener and broadcast both report the same wake
        wokeAt = now;
        RemoteServer.woke();
        handler.removeCallbacks(wakeCheck);
        for (long d : WAKE_CHECKS) handler.postDelayed(wakeCheck, d);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String pkg = e.getPackageName().toString();
        RemoteServer.foreground(pkg, e.getClassName() == null ? null : e.getClassName().toString());
        for (String s : STOCK_LAUNCHERS) {
            if (s.equals(pkg)) { showHome(this); return; }
        }
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_WAKEUP: case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_TV_POWER:
                break; // the press that turned the TV on doesn't count
            default:
                lastKey = SystemClock.uptimeMillis();
        }
        return false; // observe only; the key still goes where it was going
    }

    @Override public void onInterrupt() { }
}
