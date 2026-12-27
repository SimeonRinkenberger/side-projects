package com.simeon.home;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Midnight Ember home screen: clock, greeting, and one grid of everything installed. */
public class HomeActivity extends Activity {
    static final int COLS = 5;

    static final int NIGHT_TOP = 0xFF0A0B18;
    static final int NIGHT_MID = 0xFF161A38;
    static final int NIGHT_LOW = 0xFF1C1B3A;
    static final int EMBER = 0xFFFF6A3D;
    static final int EMBER_SOFT = 0x66FF6A3D;
    static final int VIOLET_GLOW = 0x667B5CFF;
    static final int TEAL_GLOW = 0x2229B6C8;
    static final int TEXT = 0xFFF4F1FA;
    static final int TEXT_DIM = 0xFFA9A3C6;
    static final int[][] TILE_FILLS = {
        {0xFF3B2470, 0xFF4A2A7A},
        {0xFF4A1E2C, 0xFF6E2A3A},
        {0xFF1D3B5C, 0xFF24557A},
        {0xFF1F4A44, 0xFF2A6B5E},
        {0xFF4A3418, 0xFF6E4C22},
    };

    static final String STORE = "com.android.vending";
    static final String TV_SETTINGS = "com.android.tv.settings";
    // System helpers that only clutter the grid.
    static final Set<String> HIDDEN = new HashSet<>(Arrays.asList(
        "com.mstar.netflixobserver",
        "com.airoha.btd",
        "com.google.android.tvlauncher",
        "com.google.android.leanbacklauncher"));

    static class App {
        String label;
        String pkg;          // null for built-in tiles
        Intent intent;
        Drawable banner;
        Drawable icon;
    }

    private final Handler handler = new Handler();
    private TextView clock, date, greet, hint;
    private GridLayout grid;
    private ScrollView scroll;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Date now = new Date();
            clock.setText(new SimpleDateFormat("h:mm", Locale.getDefault()).format(now));
            date.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now));
            int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            greet.setText(h < 5 ? "Late night" : h < 12 ? "Good morning" : h < 17 ? "Good afternoon" : h < 22 ? "Good evening" : "Late night");
            handler.postDelayed(this, 60000 - System.currentTimeMillis() % 60000 + 50);
        }
    };

    private final BroadcastReceiver packagesChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            load();
        }
    };

    int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);

        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{NIGHT_TOP, NIGHT_MID, NIGHT_LOW});
        GradientDrawable violet = new GradientDrawable();
        violet.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        violet.setColors(new int[]{VIOLET_GLOW, 0x00000000});
        violet.setGradientRadius(dp(700));
        violet.setGradientCenter(1f, 0f);
        GradientDrawable ember = new GradientDrawable();
        ember.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        ember.setColors(new int[]{EMBER_SOFT, 0x00000000});
        ember.setGradientRadius(dp(560));
        ember.setGradientCenter(0f, 1f);
        GradientDrawable teal = new GradientDrawable();
        teal.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        teal.setColors(new int[]{TEAL_GLOW, 0x00000000});
        teal.setGradientRadius(dp(520));
        teal.setGradientCenter(0.5f, 0.6f);

        FrameLayout root = new FrameLayout(this);
        root.setBackground(new LayerDrawable(new Drawable[]{base, violet, teal, ember}));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(56), dp(44), dp(56), 0);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.BOTTOM);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        greet = new TextView(this);
        greet.setTextColor(EMBER);
        greet.setTextSize(15);
        greet.setLetterSpacing(0.2f);
        greet.setAllCaps(true);
        greet.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        left.addView(greet);
        date = new TextView(this);
        date.setTextColor(TEXT);
        date.setTextSize(26);
        date.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        left.addView(date);
        header.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        clock = new TextView(this);
        clock.setTextColor(TEXT);
        clock.setTextSize(68);
        clock.setIncludeFontPadding(false);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setShadowLayer(dp(18), 0, 0, 0x557B5CFF);
        header.addView(clock);
        col.addView(header);

        View rule = new View(this);
        rule.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{EMBER, 0xFF7B5CFF, 0x007B5CFF}));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1.5f));
        rp.setMargins(0, dp(18), 0, 0);
        col.addView(rule, rp);

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setPadding(0, dp(24), 0, dp(40));
        scroll.setVerticalScrollBarEnabled(false);
        grid = new GridLayout(this);
        grid.setColumnCount(COLS);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        scroll.addView(grid);
        col.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        hint = new TextView(this);
        hint.setTextColor(0x99A9A3C6);
        hint.setTextSize(12);
        hint.setPadding(dp(10), 0, 0, dp(18));
        col.addView(hint);

        root.addView(col);
        setContentView(root);

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packagesChanged, f);

        load();
        RemoteServer.start(this);
    }

    @Override protected void onResume() {
        super.onResume();
        String remote = RemoteServer.address();
        hint.setText("Hold OK on an app to uninstall it or see its settings"
            + (remote == null ? "" : "    \u00B7    Phone remote: open " + remote.replace("http://", "") + " on your phone"));
        handler.removeCallbacks(tick);
        tick.run();
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override protected void onDestroy() {
        unregisterReceiver(packagesChanged);
        super.onDestroy();
    }

    /** HOME pressed while already home: jump back to the first tile. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        scroll.smoothScrollTo(0, 0);
        if (grid.getChildCount() > 0) grid.getChildAt(0).requestFocus();
    }

    @Override public void onBackPressed() {
        // Home is the bottom of the stack; nothing to go back to.
    }

    void load() {
        PackageManager pm = getPackageManager();
        List<App> apps = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        App store = null;

        for (String cat : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(cat);
            for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
                ActivityInfo ai = r.activityInfo;
                String pkg = ai.packageName;
                if (pkg.equals(getPackageName()) || pkg.equals(TV_SETTINGS) || HIDDEN.contains(pkg) || !seen.add(pkg)) continue;
                App a = new App();
                a.pkg = pkg;
                a.label = String.valueOf(r.loadLabel(pm));
                a.intent = new Intent(Intent.ACTION_MAIN).addCategory(cat)
                    .setComponent(new ComponentName(pkg, ai.name))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                a.banner = ai.loadBanner(pm);
                if (a.banner == null) {
                    try { a.banner = pm.getApplicationBanner(pkg); } catch (PackageManager.NameNotFoundException ignored) { }
                }
                if (a.banner == null) a.icon = r.loadIcon(pm);
                if (pkg.equals(STORE)) { a.label = "App Store"; store = a; } else apps.add(a);
            }
        }
        Collections.sort(apps, new Comparator<App>() {
            @Override public int compare(App x, App y) { return x.label.compareToIgnoreCase(y.label); }
        });

        // Built-ins lead the grid: App Store, Browser, Settings.
        List<App> all = new ArrayList<>();
        if (store != null) all.add(store);
        App browser = new App();
        browser.label = "Browser";
        browser.intent = new Intent(this, BrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        browser.banner = new BrowserBanner();
        all.add(browser);
        App settings = new App();
        settings.label = "Settings";
        settings.intent = new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        settings.icon = getResources().getDrawable(android.R.drawable.ic_menu_preferences, null);
        all.add(settings);
        all.addAll(apps);

        View focused = getCurrentFocus();
        int keep = focused != null ? Math.max(0, grid.indexOfChild(focused)) : 0;
        grid.removeAllViews();
        for (int i = 0; i < all.size(); i++) grid.addView(tile(all.get(i), i));
        if (grid.getChildCount() > 0) grid.getChildAt(Math.min(keep, grid.getChildCount() - 1)).requestFocus();
    }

    private View tile(final App a, int index) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setFocusable(true);
        t.setClickable(true);
        t.setClipChildren(false);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.setMargins(dp(10), dp(10), dp(10), dp(14));
        t.setLayoutParams(lp);

        final float r = dp(14);
        final FrameLayout card = new FrameLayout(this);
        int[] fill = TILE_FILLS[index % TILE_FILLS.length];
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, a.banner != null ? new int[]{0xFF14142A, 0xFF14142A} : fill);
        bg.setCornerRadius(r);
        card.setBackground(bg);
        card.setClipToOutline(true);
        final GradientDrawable ring = new GradientDrawable();
        ring.setColor(0x00000000);
        ring.setCornerRadius(r);
        ring.setStroke(dp(1), 0x22FFFFFF);
        card.setForeground(ring);

        ImageView img = new ImageView(this);
        if (a.banner != null) {
            img.setImageDrawable(a.banner);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            img.setImageDrawable(a.icon);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(img, new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER));
        }
        t.addView(card, new LinearLayout.LayoutParams(dp(150), dp(84)));

        final TextView label = new TextView(this);
        label.setText(a.label);
        label.setTextColor(TEXT_DIM);
        label.setTextSize(14);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        label.setPadding(0, dp(10), 0, 0);
        t.addView(label, new LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT));

        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                float s = has ? 1.08f : 1f;
                card.animate().scaleX(s).scaleY(s).translationY(has ? -dp(4) : 0).setDuration(140).start();
                ring.setStroke(has ? dp(2.5f) : dp(1), has ? EMBER : 0x22FFFFFF);
                card.setElevation(has ? dp(16) : 0);
                card.setOutlineSpotShadowColor(EMBER);
                card.setOutlineAmbientShadowColor(EMBER);
                label.setTextColor(has ? TEXT : TEXT_DIM);
                label.setTypeface(Typeface.create(has ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(a.intent);
                } catch (Exception e) {
                    Toast.makeText(HomeActivity.this, "Couldn't open " + a.label, Toast.LENGTH_SHORT).show();
                }
            }
        });
        if (a.pkg != null) {
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg, null));
                    info.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(info); } catch (Exception e) {
                        Toast.makeText(HomeActivity.this, "No settings for " + a.label, Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
            });
        }
        return t;
    }

    /** Banner for the built-in browser, styled like the store banners: globe on the left, name on the right. */
    static class BrowserBanner extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, w, h, 0xFF14365A, 0xFF4B2F8F, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);

            float cx = w * 0.24f, cy = h / 2f, rad = h * 0.27f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(h * 0.035f);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx, cy, rad, p);
            c.drawOval(new RectF(cx - rad * 0.45f, cy - rad, cx + rad * 0.45f, cy + rad), p);
            c.drawLine(cx - rad, cy, cx + rad, cy, p);
            c.drawLine(cx, cy - rad, cx, cy + rad, p);
            float lat = rad * 0.5f, half = (float) Math.sqrt(rad * rad - lat * lat);
            c.drawLine(cx - half, cy - lat, cx + half, cy - lat, p);
            c.drawLine(cx - half, cy + lat, cx + half, cy + lat, p);
            p.setColor(EMBER);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx + rad * 0.78f, cy - rad * 0.78f, h * 0.06f, p);

            p.setColor(0xFFFFFFFF);
            p.setTextSize(h * 0.22f);
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            c.drawText("Browser", w * 0.45f, cy + h * 0.08f, p);
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        @Override public int getIntrinsicWidth() { return 320; }
        @Override public int getIntrinsicHeight() { return 180; }
    }
}
