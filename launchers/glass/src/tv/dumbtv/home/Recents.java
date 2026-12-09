package tv.dumbtv.home;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * N TV Design: the Recent apps screen. Frosted glass like the Control Panel: the apps used most
 * recently as glass cards (OK opens one, hold OK or Menu closes it), free memory at the top, and
 * Clear all, which asks Android to close every app that is only cached in the background, the
 * same as the Control Panel's Memory tile. Nothing here can close the app in front or a system
 * service, and closed apps reopen as usual.
 *
 * Which apps were used comes from {@link Recent}: opens from this launcher always, plus apps opened
 * any other way when the launcher has usage access (N TV Design grants it when it installs this).
 */
public final class Recents extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int INK = 0xFF16171A, PAPER = 0xF2FFFFFF;
    private static final int MAX = 14;

    private static WeakReference<Recents> shown = new WeakReference<>(null);

    private final Handler main = new Handler(Looper.getMainLooper());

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
    private LinearLayout cards;
    private TextView empty;
    private Meter meter;
    private View clearAll;

    /** One recent app: its package, name, picture and when it was last used. */
    private static final class Entry {
        final String pkg;
        final CharSequence name;
        final Drawable art;
        final boolean banner;
        final long time;

        Entry(String pkg, CharSequence name, Drawable art, boolean banner, long time) {
            this.pkg = pkg;
            this.name = name;
            this.art = art;
            this.banner = banner;
            this.time = time;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0C0C0E);
        if (Glass.frost() != null) {
            ImageView blur = new ImageView(this);
            blur.setScaleType(ImageView.ScaleType.CENTER_CROP);
            blur.setImageBitmap(Glass.frost());
            root.addView(blur, new FrameLayout.LayoutParams(MATCH, MATCH));
        }
        View dim = new View(this);
        dim.setBackgroundColor(0xA60B0C0F);
        root.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(56), dp(44), dp(56), dp(32));
        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));

        // Top: the title and free memory on the left, Clear all on the right.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, 30, Ui.TEXT, Ui.MEDIUM);
        title.setText(R.string.recent_title);
        words.addView(title);
        meter = new Meter(this);
        meter.setWords(getString(R.string.meter_title), getString(R.string.meter_free),
                getString(R.string.meter_low));
        meter.setAccent(Config.get(this).accent());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        mlp.topMargin = dp(10);
        words.addView(meter, mlp);
        head.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1f));
        clearAll = button(getString(R.string.recent_clear_all), this::clearAll);
        head.addView(clearAll);
        page.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView hint = Ui.text(this, 14, Ui.MUTED, Ui.MEDIUM);
        hint.setText(R.string.recent_hint);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        hlp.topMargin = dp(18);
        page.addView(hint, hlp);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(4), dp(18), dp(4), dp(18));
        cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(cards, new FrameLayout.LayoutParams(WRAP, WRAP));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = dp(8);
        page.addView(scroll, slp);

        empty = Ui.text(this, 18, Ui.MUTED, Ui.MEDIUM);
        empty.setText(R.string.recent_empty);
        empty.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(WRAP, WRAP);
        elp.topMargin = dp(40);
        page.addView(empty, elp);

        setContentView(root);
        showMemory();
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = new WeakReference<>(this);
        showMemory();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (shown.get() == this) shown = new WeakReference<>(null);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f != null && f.getTag() instanceof Entry) {
                close(f, (Entry) f.getTag());
                return true;
            }
        }
        return super.onKeyDown(code, e);
    }

    // ---------------------------------------------------------------- the list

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
        List<Map.Entry<String, Long>> times = new ArrayList<>(Recent.times(c).entrySet());
        Collections.sort(times, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        List<Entry> out = new ArrayList<>();
        for (Map.Entry<String, Long> t : times) {
            String pkg = t.getKey();
            if (pkg.equals(c.getPackageName()) || launchIntent(pm, pkg) == null) continue;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                Drawable banner = info.loadBanner(pm);
                Drawable art = banner != null ? banner : info.loadIcon(pm);
                out.add(new Entry(pkg, info.loadLabel(pm), art, banner != null, t.getValue()));
            } catch (PackageManager.NameNotFoundException gone) {
                continue;
            }
            if (out.size() >= MAX) break;
        }
        return out;
    }

    private void show(List<Entry> list) {
        if (isFinishing()) return;
        cards.removeAllViews();
        for (Entry e : list) cards.addView(card(e));
        boolean none = list.isEmpty();
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        if (cards.getChildCount() > 0) {
            View first = cards.getChildAt(0);
            first.post(first::requestFocus);
        } else {
            clearAll.post(clearAll::requestFocus);
        }
    }

    /** A glass card: the app's TV banner (or its icon on a tinted plate), its name and when it was used. */
    private View card(Entry e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        card.setLongClickable(true);
        card.setTag(e);
        card.setPadding(dp(10), dp(10), dp(10), dp(12));
        card.setBackground(states(dp(22)));

        FrameLayout art = new FrameLayout(this);
        GradientDrawable plate = Ui.round(0x26FFFFFF, dp(14));
        art.setBackground(plate);
        art.setClipToOutline(true);
        ImageView picture = new ImageView(this);
        picture.setImageDrawable(e.art);
        if (e.banner) {
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.addView(picture, new FrameLayout.LayoutParams(MATCH, MATCH));
        } else {
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            art.addView(picture, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        }
        card.addView(art, new LinearLayout.LayoutParams(dp(224), dp(126)));

        TextView name = Ui.text(this, 16, Ui.TEXT, Ui.MEDIUM);
        name.setText(e.name);
        name.setSingleLine(true);
        name.setDuplicateParentStateEnabled(true);
        name.setTextColor(inked(Ui.TEXT, INK));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(224), WRAP);
        nlp.topMargin = dp(10);
        card.addView(name, nlp);

        TextView when = Ui.text(this, 13, Ui.MUTED, Ui.MEDIUM);
        when.setText(DateUtils.getRelativeTimeSpanString(e.time, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE));
        when.setSingleLine(true);
        when.setDuplicateParentStateEnabled(true);
        when.setTextColor(inked(Ui.MUTED, 0xB3000000));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(dp(224), WRAP);
        wlp.topMargin = dp(2);
        card.addView(when, wlp);

        card.setOnFocusChangeListener((v, has) ->
                v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(120).start());
        card.setOnClickListener(v -> open(e));
        card.setOnLongClickListener(v -> {
            close(v, e);
            return true;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        if (cards.getChildCount() > 0) lp.leftMargin = dp(18);
        card.setLayoutParams(lp);
        return card;
    }

    private static Intent launchIntent(PackageManager pm, String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        return i != null ? i : pm.getLaunchIntentForPackage(pkg);
    }

    // ---------------------------------------------------------------- actions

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

    /** Closes one app (only if it is in the background, which it is while this screen shows). */
    private void close(View card, Entry e) {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) am.killBackgroundProcesses(e.pkg);
        int at = cards.indexOfChild(card);
        cards.removeView(card);
        if (cards.getChildCount() > 0) {
            View next = cards.getChildAt(Math.min(at, cards.getChildCount() - 1));
            next.requestFocus();
            ((LinearLayout.LayoutParams) cards.getChildAt(0).getLayoutParams()).leftMargin = 0;
        } else {
            empty.setVisibility(View.VISIBLE);
            clearAll.requestFocus();
        }
        Toast.makeText(this, getString(R.string.recent_closed, e.name), Toast.LENGTH_SHORT).show();
        main.postDelayed(this::showMemory, 600);
    }

    /**
     * Asks Android to close every installed app that is only cached in the background, as the
     * Control Panel's Memory tile does, then says how much memory came back.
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
        cards.removeAllViews();
        empty.setVisibility(View.VISIBLE);
        clearAll.requestFocus();
        main.postDelayed(() -> {
            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long freed = Math.max(0, after.availMem - before.availMem) / (1024 * 1024);
            showMemory();
            Toast.makeText(this, getString(R.string.panel_freed, freed), Toast.LENGTH_SHORT).show();
        }, 800);
    }

    private void showMemory() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null && meter != null) meter.update(am);
    }

    // ---------------------------------------------------------------- looks

    private View button(String label, Runnable click) {
        TextView b = Ui.text(this, 16, Ui.TEXT, Ui.MEDIUM);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setClickable(true);
        b.setPadding(dp(26), dp(12), dp(26), dp(12));
        b.setBackground(states(dp(24)));
        b.setTextColor(inked(Ui.TEXT, INK));
        b.setOnFocusChangeListener((v, has) ->
                v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(120).start());
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private StateListDrawable states(float radius) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, Ui.round(PAPER, radius));
        GradientDrawable idle = Ui.round(0x33FFFFFF, radius);
        idle.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        bg.addState(new int[0], idle);
        return bg;
    }

    private static android.content.res.ColorStateList inked(int rest, int focused) {
        return new android.content.res.ColorStateList(new int[][] {{android.R.attr.state_focused}, {}},
                new int[] {focused, rest});
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
