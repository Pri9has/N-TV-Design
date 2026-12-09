package tv.dumbtv.home;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * N TV Design: the Recent apps screen. A dark blue and violet backdrop; the apps opened since the last
 * Close All as big glass cards in a carousel, the focused one in front with a blue glow and its
 * neighbours turned away; a live RAM and storage panel and the time at the top right; Close All,
 * Manage Apps and Settings at the bottom.
 *
 * Which apps were used comes from {@link Recent}: opens from this launcher, plus apps opened any other
 * way when the launcher has usage access (N TV Design grants it). Closing an app, or Close All, records
 * the time: an app only comes back here once it is opened again after that.
 *
 * RAM is read from Android (ActivityManager.getMemoryInfo) every two seconds on a background thread
 * while the screen is showing, storage from the data partition every ten seconds; nothing is made up.
 */
public final class Recents extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MAX = 14;
    private static final int CARD_W = 380;
    private static final long RAM_EVERY_MS = 2000;
    private static final int STORAGE_EVERY = 5; // RAM reads

    static final int BLUE = 0xFF3D7BFF, VIOLET = 0xFF8A5CFF, GREEN = 0xFF2BD67B, CYAN = 0xFF29B6F6;
    private static final int TEXT = 0xFFF4F6FF, MUTED = 0xFFAEB7DA, FAINT = 0x80AEB7DA;
    private static final int CARD = 0xD9161B36, GLASS = 0x1FFFFFFF, EDGE = 0x33FFFFFF;
    private static final String CLEARED = "recents_cleared", ALL = "*all*";
    private static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    private static WeakReference<Recents> shown = new WeakReference<>(null);

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread worker;
    private volatile Handler work;
    private int reads;

    private HorizontalScrollView scroll;
    private LinearLayout cards;
    private TextView empty;
    private View closeAll;
    private TextView ramTotal, ramUsed, ramFree, storageLine;
    private Bar usedBar, freeBar, storageBar;
    private ImageView wifi;
    private Glyph wifiGlyph;

    /** One recent app: its package, name, pictures and when it was last used. */
    private static final class Entry {
        final String pkg;
        final CharSequence name;
        final Drawable banner, icon;
        final int tint;
        final long time;

        Entry(String pkg, CharSequence name, Drawable banner, Drawable icon, int tint, long time) {
            this.pkg = pkg;
            this.name = name;
            this.banner = banner;
            this.icon = icon;
            this.tint = tint;
            this.time = time;
        }
    }

    /**
     * The Recent apps button, from any app ({@link Guard}) or the home screen: opens this screen in a
     * task of its own, so leaving it goes back to the app that was playing; pressed again, closes it.
     */
    static void toggle(Context c) {
        Recents r = shown.get();
        if (r != null && !r.isFinishing()) {
            r.finish();
            return;
        }
        try {
            c.startActivity(new Intent(c, Recents.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(c.getApplicationContext(), R.string.could_not_open, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- building the screen

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.addView(new Backdrop(this), new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(36), dp(24), dp(36), dp(20));
        page.setClipChildren(false);
        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));

        page.addView(header(), new LinearLayout.LayoutParams(MATCH, WRAP));

        scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.setGravity(Gravity.CENTER_VERTICAL);
        cards.setClipChildren(false);
        cards.setPadding(0, dp(18), 0, dp(18));
        scroll.addView(cards, new FrameLayout.LayoutParams(WRAP, MATCH));
        FrameLayout middle = new FrameLayout(this);
        middle.setClipChildren(false);
        middle.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
        empty = text(20, MUTED, false);
        empty.setText(R.string.recent_empty);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        middle.addView(empty, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));
        page.addView(middle, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        page.addView(footer(), new LinearLayout.LayoutParams(MATCH, WRAP));

        setContentView(root);
        load();
    }

    /** Left: the icon tile, the title and the line under it. Right: the RAM and storage panel, then the time. */
    private View header() {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        ImageView tile = new ImageView(this);
        GradientDrawable tileBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF3D6BFF, 0xFF6A3DFF});
        tileBg.setCornerRadius(dp(18));
        tile.setBackground(tileBg);
        tile.setImageDrawable(new Screens(TEXT));
        tile.setPadding(dp(14), dp(14), dp(14), dp(14));
        tile.setElevation(dp(8));
        head.addView(tile, new LinearLayout.LayoutParams(dp(64), dp(64)));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(16), 0, dp(12), 0);
        TextView title = text(30, TEXT, true);
        title.setText(R.string.recent_title);
        title.setSingleLine(true);
        words.addView(title);
        TextView sub = text(15, MUTED, false);
        sub.setText(R.string.recent_subtitle);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(0, dp(6), 0, 0);
        words.addView(sub);
        head.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1f));

        head.addView(memoryPanel());

        LinearLayout time = glassBox(dp(22));
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.CENTER);
        time.setPadding(dp(14), dp(12), dp(14), dp(12));
        wifi = new ImageView(this);
        wifiGlyph = new Glyph(Glyph.WIFI, TEXT);
        wifi.setImageDrawable(wifiGlyph);
        time.addView(wifi, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextClock clock = new TextClock(this);
        clock.setTextSize(17);
        clock.setTextColor(TEXT);
        clock.setTypeface(BOLD);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(WRAP, WRAP);
        clp.topMargin = dp(6);
        time.addView(clock, clp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, MATCH);
        tlp.leftMargin = dp(12);
        head.addView(time, tlp);
        return head;
    }

    /** The glass RAM panel (total, then used and free, each with its own bar) and storage beside it. */
    private View memoryPanel() {
        LinearLayout panel = glassBox(dp(24));
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));
        panel.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout ram = new LinearLayout(this);
        ram.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView chip = new ImageView(this);
        chip.setImageDrawable(new RamChip());
        top.addView(chip, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(10), 0, 0, 0);
        TextView label = text(12, MUTED, false);
        label.setText(R.string.ram_title);
        label.setLetterSpacing(0.08f);
        names.addView(label);
        ramTotal = text(17, TEXT, true);
        ramTotal.setPadding(0, dp(3), 0, 0);
        names.addView(ramTotal);
        top.addView(names);
        ram.addView(top);
        ramUsed = meterLine(ram, R.string.ram_used);
        usedBar = bar(ram, VIOLET, BLUE);
        ramFree = meterLine(ram, R.string.ram_free);
        freeBar = bar(ram, 0xFF19C37D, GREEN);
        panel.addView(ram, new LinearLayout.LayoutParams(dp(200), WRAP));

        View rule = new View(this);
        rule.setBackgroundColor(EDGE);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), MATCH);
        rlp.leftMargin = dp(16);
        rlp.rightMargin = dp(16);
        panel.addView(rule, rlp);

        LinearLayout disk = new LinearLayout(this);
        disk.setOrientation(LinearLayout.VERTICAL);
        LinearLayout dtop = new LinearLayout(this);
        dtop.setGravity(Gravity.CENTER_VERTICAL);
        ImageView db = new ImageView(this);
        db.setImageDrawable(new Disk(TEXT));
        dtop.addView(db, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout dnames = new LinearLayout(this);
        dnames.setOrientation(LinearLayout.VERTICAL);
        dnames.setPadding(dp(10), 0, 0, 0);
        TextView dl = text(12, MUTED, false);
        dl.setText(R.string.storage_title);
        dl.setLetterSpacing(0.08f);
        dnames.addView(dl);
        storageLine = text(15, TEXT, true);
        storageLine.setPadding(0, dp(3), 0, 0);
        dnames.addView(storageLine);
        dtop.addView(dnames);
        disk.addView(dtop);
        storageBar = bar(disk, CYAN, BLUE);
        panel.addView(disk, new LinearLayout.LayoutParams(dp(150), WRAP));
        return panel;
    }

    /** "Used  2.6 GB": a small caption and a value, above its bar. */
    private TextView meterLine(LinearLayout parent, int caption) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(13, MUTED, false);
        name.setText(caption);
        row.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView value = text(13, TEXT, true);
        row.addView(value);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(8);
        parent.addView(row, lp);
        return value;
    }

    private Bar bar(LinearLayout parent, int from, int to) {
        Bar b = new Bar(this, from, to);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(7));
        lp.topMargin = dp(5);
        parent.addView(b, lp);
        return b;
    }

    /** ‹ on the left, the glass pill with Close All, Manage Apps and Settings in the middle, › on the right. */
    private View footer() {
        FrameLayout foot = new FrameLayout(this);
        foot.addView(round(false), new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.START | Gravity.CENTER_VERTICAL));
        foot.addView(round(true), new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END | Gravity.CENTER_VERTICAL));

        LinearLayout pill = glassBox(dp(30));
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(8), dp(6), dp(8), dp(6));
        closeAll = action(pill, new Trash(TEXT), getString(R.string.recent_close_all), this::clearAll);
        divider(pill);
        action(pill, new Glyph(Glyph.ROWS, TEXT), getString(R.string.recent_manage),
                () -> open(new Intent(Settings.ACTION_APPLICATION_SETTINGS)));
        divider(pill);
        action(pill, new Glyph(Glyph.SETTINGS, TEXT), getString(R.string.settings), () -> {
            if (!open(new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.LEANBACK_SETTINGS"))) {
                open(new Intent(Settings.ACTION_SETTINGS));
            }
        });
        foot.addView(pill, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));
        return foot;
    }

    private View action(LinearLayout pill, Drawable icon, String label, Runnable run) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setFocusable(true);
        b.setClickable(true);
        b.setPadding(dp(18), dp(10), dp(22), dp(10));
        b.setBackground(buttonStates(dp(24)));
        ImageView i = new ImageView(this);
        i.setImageDrawable(icon);
        b.addView(i, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView t = text(17, TEXT, true);
        t.setText(label);
        t.setPadding(dp(10), 0, 0, 0);
        b.addView(t);
        b.setOnFocusChangeListener((v, has) ->
                v.animate().scaleX(has ? 1.05f : 1f).scaleY(has ? 1.05f : 1f).setDuration(120).start());
        b.setOnClickListener(v -> run.run());
        pill.addView(b);
        return b;
    }

    private void divider(LinearLayout pill) {
        View d = new View(this);
        d.setBackgroundColor(EDGE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(28));
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        pill.addView(d, lp);
    }

    /** A round glass button that moves the carousel one card left or right. */
    private View round(boolean next) {
        TextView b = text(30, TEXT, false);
        b.setText(next ? "›" : "‹");
        b.setGravity(Gravity.CENTER);
        b.setPadding(0, 0, 0, dp(4));
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(buttonStates(dp(26)));
        b.setOnClickListener(v -> step(next ? 1 : -1));
        b.setOnFocusChangeListener((v, has) ->
                v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f).setDuration(120).start());
        return b;
    }

    // ---------------------------------------------------------------- live RAM and storage

    @Override
    protected void onResume() {
        super.onResume();
        shown = new WeakReference<>(this);
        worker = new HandlerThread("recents-memory");
        worker.start();
        work = new Handler(worker.getLooper());
        reads = 0;
        work.post(reader);
        showWifi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (shown.get() == this) shown = new WeakReference<>(null);
        Handler h = work;
        work = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        if (worker != null) worker.quitSafely();
        worker = null;
    }

    /** Reads memory (and every fifth time storage) off the UI thread, then shows it. */
    private final Runnable reader = new Runnable() {
        @Override
        public void run() {
            Handler h = work;
            if (h == null) return;
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            final long[] ram = new long[2];
            if (am != null) {
                ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(m);
                ram[0] = m.totalMem;
                ram[1] = m.availMem;
            }
            final long[] disk = reads % STORAGE_EVERY == 0 ? readStorage() : null;
            reads++;
            main.post(() -> showMemory(ram[0], ram[1], disk));
            h.postDelayed(this, RAM_EVERY_MS);
        }
    };

    private static long[] readStorage() {
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            return new long[] {fs.getTotalBytes(), fs.getAvailableBytes()};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void showMemory(long total, long avail, long[] disk) {
        if (isFinishing() || total <= 0) return;
        long used = Math.max(0, total - avail);
        ramTotal.setText(getString(R.string.ram_total, gb(total)));
        ramUsed.setText(gb(used));
        ramFree.setText(gb(avail));
        float usedShare = used / (float) total;
        usedBar.set(usedShare);
        freeBar.set(1f - usedShare);
        // Under 15% free the used bar turns warm, like the home screen's meter.
        boolean low = usedShare > 0.85f;
        usedBar.colors(low ? 0xFFFF9F43 : VIOLET, low ? 0xFFFF5E62 : BLUE);
        if (disk != null && disk[0] > 0) {
            long dUsed = Math.max(0, disk[0] - disk[1]);
            storageLine.setText(getString(R.string.storage_line, gb(dUsed), gb(disk[0])));
            storageBar.set(dUsed / (float) disk[0]);
        }
    }

    private static String gb(long bytes) {
        double g = bytes / 1073741824.0;
        return String.format(Locale.getDefault(), g >= 10 ? "%.0f GB" : "%.1f GB", g);
    }

    @SuppressWarnings("deprecation") // getActiveNetworkInfo: the API 25 way
    private void showWifi() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = cm == null ? null : cm.getActiveNetworkInfo();
        boolean on = n != null && n.isConnected();
        wifiGlyph.setColor(on ? TEXT : FAINT);
        wifi.setContentDescription(getString(on ? R.string.panel_connected : R.string.panel_not_connected));
    }

    // ---------------------------------------------------------------- the cards

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f != null && f.getTag() instanceof Entry) {
                menu(f, (Entry) f.getTag());
                return true;
            }
        }
        return super.onKeyDown(code, e);
    }

    /** Reads the recent apps off the UI thread ({@link Recent#times} is a binder call), then shows them. */
    private void load() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            final List<Entry> list = read(app);
            main.post(() -> show(list));
        }, "recents").start();
    }

    private static List<Entry> read(Context c) {
        PackageManager pm = c.getPackageManager();
        SharedPreferences cleared = c.getSharedPreferences(CLEARED, Context.MODE_PRIVATE);
        long all = cleared.getLong(ALL, 0);
        List<Map.Entry<String, Long>> times = new ArrayList<>(Recent.times(c).entrySet());
        Collections.sort(times, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        List<Entry> out = new ArrayList<>();
        for (Map.Entry<String, Long> t : times) {
            String pkg = t.getKey();
            long time = t.getValue();
            // Closed here, or Close All, since it was last used: it stays off the list until opened again.
            if (time <= Math.max(all, cleared.getLong(pkg, 0))) continue;
            if (pkg.equals(c.getPackageName()) || launchIntent(pm, pkg) == null) continue;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                Drawable icon = info.loadIcon(pm);
                out.add(new Entry(pkg, info.loadLabel(pm), info.loadBanner(pm), icon, tintOf(icon), time));
            } catch (PackageManager.NameNotFoundException gone) {
                continue;
            }
            if (out.size() >= MAX) break;
        }
        return out;
    }

    /** The icon's average colour, darkened, for the plate behind an app with no TV banner. */
    private static int tintOf(Drawable icon) {
        try {
            Bitmap b = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            icon.setBounds(0, 0, 8, 8);
            icon.draw(c);
            long r = 0, g = 0, bl = 0, n = 0;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int p = b.getPixel(x, y);
                    if (Color.alpha(p) < 128) continue;
                    r += Color.red(p);
                    g += Color.green(p);
                    bl += Color.blue(p);
                    n++;
                }
            }
            b.recycle();
            if (n == 0) return 0xFF2A3160;
            return Color.rgb((int) (r / n * 0.55), (int) (g / n * 0.55), (int) (bl / n * 0.55));
        } catch (RuntimeException e) {
            return 0xFF2A3160;
        }
    }

    private void show(List<Entry> list) {
        if (isFinishing()) return;
        cards.removeAllViews();
        for (Entry e : list) cards.addView(card(e));
        empty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        // Side padding so the first and the last card can stand in the middle of the screen.
        scroll.post(() -> {
            int side = Math.max(0, (scroll.getWidth() - dp(CARD_W + 10)) / 2);
            cards.setPadding(side, cards.getPaddingTop(), side, cards.getPaddingBottom());
            if (cards.getChildCount() > 0) {
                View first = cards.getChildAt(0);
                first.requestFocus();
                first.post(() -> arrange(first));
            } else {
                closeAll.requestFocus();
            }
        });
    }

    /** A glass card: the app's icon, name and when it was used, its banner big, and what OK and hold OK do. */
    private View card(Entry e) {
        FrameLayout frame = new FrameLayout(this);
        frame.setFocusable(true);
        frame.setClickable(true);
        frame.setLongClickable(true);
        frame.setTag(e);
        frame.setCameraDistance(8000 * getResources().getDisplayMetrics().density);
        Glow glow = new Glow(this);
        frame.setBackground(glow);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable bg = Ui.round(CARD, dp(26));
        bg.setStroke(Math.max(1, dp(1)), EDGE);
        card.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(e.icon);
        head.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView name = text(19, TEXT, true);
        name.setText(e.name);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(10), 0, dp(8), 0);
        head.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView when = text(14, MUTED, false);
        when.setText(DateUtils.getRelativeTimeSpanString(e.time, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE));
        head.addView(when);
        TextView dots = text(20, MUTED, true);
        dots.setText("⋮");
        dots.setPadding(dp(10), 0, dp(2), 0);
        head.addView(dots);
        card.addView(head);

        FrameLayout art = new FrameLayout(this);
        GradientDrawable plate = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {e.tint, 0xFF0F1330});
        plate.setCornerRadius(dp(18));
        art.setBackground(plate);
        art.setClipToOutline(true);
        if (e.banner != null) {
            ImageView banner = new ImageView(this);
            banner.setScaleType(ImageView.ScaleType.CENTER_CROP);
            banner.setImageDrawable(e.banner);
            art.addView(banner, new FrameLayout.LayoutParams(MATCH, MATCH));
        } else {
            ImageView big = new ImageView(this);
            big.setScaleType(ImageView.ScaleType.FIT_CENTER);
            big.setImageDrawable(e.icon);
            art.addView(big, new FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER));
        }
        TextView play = text(26, TEXT, true);
        play.setText("▶");
        play.setGravity(Gravity.CENTER);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0x66000000);
        disc.setStroke(Math.max(2, dp(2)), 0xCCFFFFFF);
        play.setBackground(disc);
        play.setPadding(dp(4), 0, 0, dp(2));
        play.setAlpha(0f);
        art.addView(play, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, dp((CARD_W - 32) * 9 / 16f));
        alp.topMargin = dp(12);
        card.addView(art, alp);

        TextView hint = text(14, MUTED, false);
        hint.setText(R.string.recent_card_hint);
        hint.setSingleLine(true);
        hint.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hlp.topMargin = dp(12);
        card.addView(hint, hlp);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(MATCH, WRAP);
        clp.setMargins(dp(5), dp(5), dp(5), dp(5));
        frame.addView(card, clp);

        frame.setOnFocusChangeListener((v, has) -> {
            play.animate().alpha(has ? 1f : 0f).setDuration(160).start();
            glow.on(has);
            if (has) arrange(v);
        });
        frame.setOnClickListener(v -> open(e));
        frame.setOnLongClickListener(v -> {
            menu(v, e);
            return true;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(CARD_W + 10), WRAP);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        frame.setLayoutParams(lp);
        frame.setScaleX(0.86f);
        frame.setScaleY(0.86f);
        frame.setAlpha(0.72f);
        return frame;
    }

    /** The focused card comes to the middle at full size; the others shrink, dim and turn away from it. */
    private void arrange(View focused) {
        int at = cards.indexOfChild(focused);
        if (at < 0) return;
        for (int i = 0; i < cards.getChildCount(); i++) {
            View c = cards.getChildAt(i);
            boolean me = i == at;
            c.animate().scaleX(me ? 1f : 0.86f).scaleY(me ? 1f : 0.86f)
                    .rotationY(me ? 0f : i < at ? 14f : -14f).alpha(me ? 1f : 0.72f)
                    .translationZ(me ? dp(12) : 0).setDuration(200).start();
        }
        int x = focused.getLeft() + focused.getWidth() / 2 - scroll.getWidth() / 2;
        scroll.smoothScrollTo(Math.max(0, x), 0);
    }

    /** ‹ and ›: the card before or after the focused one, or the first card when none has the focus. */
    private void step(int by) {
        if (cards.getChildCount() == 0) return;
        View f = getCurrentFocus();
        int at = f == null ? -1 : cards.indexOfChild(f);
        int next = at < 0 ? 0 : Math.max(0, Math.min(cards.getChildCount() - 1, at + by));
        View target = cards.getChildAt(next);
        target.requestFocus();
        arrange(target);
    }

    private static Intent launchIntent(PackageManager pm, String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        return i != null ? i : pm.getLaunchIntentForPackage(pkg);
    }

    // ---------------------------------------------------------------- actions

    private void menu(View card, Entry e) {
        Popup.show(this, card, e.name, new String[] {getString(R.string.recent_open),
                getString(R.string.recent_close), getString(R.string.tile_app_info)}, which -> {
                    if (which == 0) open(e);
                    else if (which == 1) close(card, e);
                    else open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", e.pkg, null)));
                });
    }

    private void open(Entry e) {
        Intent i = launchIntent(getPackageManager(), e.pkg);
        if (i == null) {
            Toast.makeText(this, R.string.could_not_open, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            Recent.opened(this, e.pkg);
            finish();
        } catch (ActivityNotFoundException | SecurityException x) {
            Toast.makeText(this, R.string.could_not_open, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean open(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** Closes one app (it is in the background while this screen shows) and keeps it off the list. */
    private void close(View card, Entry e) {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) am.killBackgroundProcesses(e.pkg);
        getSharedPreferences(CLEARED, MODE_PRIVATE).edit().putLong(e.pkg, System.currentTimeMillis()).apply();
        int at = cards.indexOfChild(card);
        cards.removeView(card);
        if (cards.getChildCount() > 0) {
            View next = cards.getChildAt(Math.min(at, cards.getChildCount() - 1));
            next.requestFocus();
            next.post(() -> arrange(next));
        } else {
            empty.setVisibility(View.VISIBLE);
            closeAll.requestFocus();
        }
        Toast.makeText(this, getString(R.string.recent_closed, e.name), Toast.LENGTH_SHORT).show();
        refreshSoon();
    }

    /**
     * Asks Android to close every installed app that is only cached in the background, as the Control
     * Panel's Memory tile does, empties the list until apps are opened again, and says what came back.
     */
    private void clearAll() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return;
        ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(before);
        for (ApplicationInfo a : getPackageManager().getInstalledApplications(0)) {
            if ((a.flags & ApplicationInfo.FLAG_SYSTEM) != 0 || a.packageName.equals(getPackageName())) continue;
            am.killBackgroundProcesses(a.packageName);
        }
        for (int i = 0; i < cards.getChildCount(); i++) {
            Object tag = cards.getChildAt(i).getTag();
            if (tag instanceof Entry) am.killBackgroundProcesses(((Entry) tag).pkg);
        }
        getSharedPreferences(CLEARED, MODE_PRIVATE).edit().putLong(ALL, System.currentTimeMillis()).apply();
        cards.removeAllViews();
        empty.setVisibility(View.VISIBLE);
        closeAll.requestFocus();
        main.postDelayed(() -> {
            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long freed = Math.max(0, after.availMem - before.availMem) / (1024 * 1024);
            Toast.makeText(this, getString(R.string.panel_freed, freed), Toast.LENGTH_SHORT).show();
        }, 800);
        refreshSoon();
    }

    /** Reads memory again shortly after something was closed, without waiting for the next read. */
    private void refreshSoon() {
        Handler h = work;
        if (h == null) return;
        h.removeCallbacks(reader);
        h.postDelayed(reader, 700);
    }

    // ---------------------------------------------------------------- looks

    private TextView text(float sp, int color, boolean bold) {
        TextView t = Ui.text(this, sp, color, bold ? BOLD : Ui.MEDIUM);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** A frosted panel: translucent white, a thin light edge, rounded. */
    private LinearLayout glassBox(float radius) {
        LinearLayout box = new LinearLayout(this);
        GradientDrawable g = Ui.round(GLASS, radius);
        g.setStroke(Math.max(1, dp(1)), EDGE);
        box.setBackground(g);
        return box;
    }

    /** Glass at rest; blue to violet with a light edge when focused. */
    private StateListDrawable buttonStates(float radius) {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable on = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {BLUE, VIOLET});
        on.setCornerRadius(radius);
        on.setStroke(Math.max(1, dp(1)), 0x99FFFFFF);
        s.addState(new int[] {android.R.attr.state_focused}, on);
        s.addState(new int[0], Ui.round(0x14FFFFFF, radius));
        return s;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    // ---------------------------------------------------------------- drawn pieces

    /** The backdrop: deep navy to violet, with soft blue and violet light and two faint waves. */
    private static final class Backdrop extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wave = new Path();

        Backdrop(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, w, h, new int[] {0xFF070B24, 0xFF0D1440, 0xFF1A0B3D},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            glow(c, w * 0.85f, h * 0.05f, w * 0.45f, 0x553D7BFF);
            glow(c, w * 0.05f, h * 0.75f, w * 0.40f, 0x558A5CFF);
            glow(c, w * 0.55f, h * 0.55f, w * 0.30f, 0x2229B6F6);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, h * 0.004f));
            for (int i = 0; i < 2; i++) {
                float y = h * (0.30f + 0.08f * i);
                wave.reset();
                wave.moveTo(-w * 0.1f, y + h * 0.25f);
                wave.cubicTo(w * 0.25f, y - h * 0.15f, w * 0.6f, y + h * 0.35f, w * 1.1f, y - h * 0.05f);
                paint.setColor(i == 0 ? 0x223D7BFF : 0x188A5CFF);
                c.drawPath(wave, paint);
            }
        }

        private void glow(Canvas c, float x, float y, float r, int color) {
            paint.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, paint);
        }
    }

    /** The focused card's blue glow: a few soft rings around the card's edge, fading in and out. */
    private static final class Glow extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float unit;
        private float level;
        private ValueAnimator anim;

        Glow(Context c) {
            unit = c.getResources().getDisplayMetrics().density;
            paint.setStyle(Paint.Style.STROKE);
        }

        void on(boolean focused) {
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(level, focused ? 1f : 0f).setDuration(180);
            anim.addUpdateListener(a -> {
                level = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            anim.start();
        }

        @Override
        public void draw(Canvas c) {
            if (level <= 0f) return;
            Rect b = getBounds();
            float radius = 30 * unit;
            for (int i = 3; i >= 0; i--) {
                float inset = (5 - i * 1.2f) * unit;
                r.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
                paint.setStrokeWidth((i == 0 ? 3 : 2 + i * 2.5f) * unit);
                int a = (int) (level * (i == 0 ? 255 : 70 - i * 15));
                paint.setColor((a << 24) | (i == 0 ? 0x5C9DFF : 0x3D7BFF));
                c.drawRoundRect(r, radius + i * unit, radius + i * unit, paint);
            }
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(ColorFilter cf) {}

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** A rounded progress bar with a two-colour fill and a faint glow, easing to each new value. */
    static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int from, to;
        private float value = -1f, shownValue;
        private ValueAnimator anim;

        Bar(Context c, int from, int to) {
            super(c);
            this.from = from;
            this.to = to;
            track.setColor(0x24FFFFFF);
        }

        void colors(int from, int to) {
            if (from == this.from && to == this.to) return;
            this.from = from;
            this.to = to;
            invalidate();
        }

        void set(float v) {
            float target = Math.max(0f, Math.min(1f, v));
            if (value < 0f) {
                value = target;
                shownValue = target;
                invalidate();
                return;
            }
            if (target == value) return;
            value = target;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(shownValue, target).setDuration(500);
            anim.addUpdateListener(a -> {
                shownValue = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth(), rad = h / 2f;
            r.set(0, 0, w, h);
            c.drawRoundRect(r, rad, rad, track);
            if (shownValue <= 0f) return;
            float end = Math.max(h, w * shownValue);
            fill.setShader(new LinearGradient(0, 0, end, 0, from, to, Shader.TileMode.CLAMP));
            halo.setShader(new LinearGradient(0, 0, end, 0, (from & 0x00FFFFFF) | 0x40000000,
                    (to & 0x00FFFFFF) | 0x40000000, Shader.TileMode.CLAMP));
            r.set(0, -h * 0.35f, end, h * 1.35f);
            c.drawRoundRect(r, rad * 1.6f, rad * 1.6f, halo);
            r.set(0, 0, end, h);
            c.drawRoundRect(r, rad, rad, fill);
        }
    }

    /** A memory chip: a rounded body with pins on every side and "RAM" on it, in blue and violet. */
    private static final class RamChip extends Drawable {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint words = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        RamChip() {
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setColor(0xFFDDE4FF);
            words.setColor(0xFFFFFFFF);
            words.setTextAlign(Paint.Align.CENTER);
            words.setTypeface(BOLD);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()) / 24f;
            c.save();
            c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
            c.scale(s, s);
            line.setStrokeWidth(1.4f);
            for (int i = 0; i < 4; i++) {
                float p = 7.5f + i * 3f;
                c.drawLine(p, 1.5f, p, 4.5f, line);
                c.drawLine(p, 19.5f, p, 22.5f, line);
                c.drawLine(1.5f, p, 4.5f, p, line);
                c.drawLine(19.5f, p, 22.5f, p, line);
            }
            body.setShader(new LinearGradient(4.5f, 4.5f, 19.5f, 19.5f, BLUE, VIOLET, Shader.TileMode.CLAMP));
            r.set(4.5f, 4.5f, 19.5f, 19.5f);
            c.drawRoundRect(r, 3f, 3f, body);
            line.setStrokeWidth(1f);
            c.drawRoundRect(r, 3f, 3f, line);
            words.setTextSize(5.2f);
            c.drawText("RAM", 12f, 13.9f, words);
            c.restore();
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(ColorFilter cf) {}

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** A line drawing on a 24-unit grid: the storage stack, the two screens of the title tile, a bin. */
    private abstract static class Line extends Drawable {
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        final Path path = new Path();

        Line(int color) {
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(1.8f);
            line.setColor(color);
        }

        abstract void art(Canvas c);

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height()) / 24f;
            c.save();
            c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
            c.scale(s, s);
            art(c);
            c.restore();
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(ColorFilter cf) {}

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class Disk extends Line {
        Disk(int color) {
            super(color);
        }

        @Override
        void art(Canvas c) {
            r.set(4, 3, 20, 8);
            c.drawOval(r, line);
            c.drawLine(4, 5.5f, 4, 18.5f, line);
            c.drawLine(20, 5.5f, 20, 18.5f, line);
            r.set(4, 9.5f, 20, 14.5f);
            c.drawArc(r, 0, 180, false, line);
            r.set(4, 16, 20, 21);
            c.drawArc(r, 0, 180, false, line);
        }
    }

    private static final class Screens extends Line {
        Screens(int color) {
            super(color);
        }

        @Override
        void art(Canvas c) {
            r.set(2.5f, 3.5f, 16.5f, 13.5f);
            c.drawRoundRect(r, 2, 2, line);
            r.set(7.5f, 9.5f, 21.5f, 19.5f);
            line.setStyle(Paint.Style.FILL);
            line.setColor(0xFF4F63FF);
            c.drawRoundRect(r, 2, 2, line);
            line.setStyle(Paint.Style.STROKE);
            line.setColor(TEXT);
            c.drawRoundRect(r, 2, 2, line);
            c.drawLine(12, 22, 17, 22, line);
        }
    }

    private static final class Trash extends Line {
        Trash(int color) {
            super(color);
        }

        @Override
        void art(Canvas c) {
            c.drawLine(4, 6.5f, 20, 6.5f, line);
            path.reset();
            path.moveTo(9, 6.5f);
            path.lineTo(9.8f, 3.5f);
            path.lineTo(14.2f, 3.5f);
            path.lineTo(15, 6.5f);
            c.drawPath(path, line);
            path.reset();
            path.moveTo(6, 6.5f);
            path.lineTo(7.2f, 20.5f);
            path.lineTo(16.8f, 20.5f);
            path.lineTo(18, 6.5f);
            c.drawPath(path, line);
            c.drawLine(10, 10, 10.4f, 17, line);
            c.drawLine(14, 10, 13.6f, 17, line);
        }
    }
}
