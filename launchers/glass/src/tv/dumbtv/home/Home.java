package tv.dumbtv.home;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class Home extends Activity {
    /** How long Menu is held to open Options while the child lock is on. */
    static final long UNLOCK_MS = 3000;
    /** How long the Recent apps button is held to turn the child lock off. */
    static final long HOLD_MS = 2000;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String APPSTORE = "com.amazon.venezia";
    /** Preferences file and key of the app opened last, for {@link #landOnLast}. */
    private static final String LAST = "last_opened";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService colorIo = Executors.newSingleThreadExecutor();
    private final List<TextView> chips = new ArrayList<>();
    private Config cfg;
    private TvInputManager tv;
    private int applied = -1, appsGeneration;
    /** Whether the home screen is the resumed activity; Guard reads it on the same main thread. */
    static boolean inFront;
    private boolean resumed, landed, unlockOpened;
    /** Quick presses of Menu while locked, for a remote that sends no repeats while held. */
    private long menuFirst;
    private int menuPresses;
    private String lastFocusedKind;
    private final Map<String, String> lastIds = new HashMap<>();
    private FrameLayout root;
    private LinearLayout column;
    private ImageView wall;
    private View shade;
    private View tint;
    private LinearLayout head;
    private TextView clock, date, greeting;
    private LinearLayout whenBox;
    private View balance;
    private Meter meter;
    /** N TV Design: the clock and weather (Options › Clock & weather), and the weather line under Classic. */
    private ClockWidget widget, weatherLine;
    private Weather.Now weatherNow;
    private boolean weatherBusy;
    private Row apps, allApps, inputs, watch;
    private Motion motion;
    /** Options › Focus backdrop: the selected app's art, blurred, between the wallpaper and the dim. */
    private ImageView back;
    private TextView callout;
    private Dock dockFx;
    private Spot spot;
    private ValueAnimator backAnim;
    private Item backItem;
    private Runnable backJob;
    private float wallLuminance;
    private String frostKey;
    private boolean wallReleased;
    /** What the Continue Watching row last showed, to skip a rebuild that would move the focus. */
    private String watchShown = "";
    private int wallGeneration;
    private Hero hero;
    /** Options › Home position › Bottom: the empty stretch between the clock and the rows. */
    private View spacer;
    private int libraryGeneration;
    private Map<String, Long> recent = new HashMap<>();
    private Tile moving;
    private String wallKey;
    private String backgroundMode;
    private ValueAnimator colorAnimation;
    private int displayedColor, targetColor;
    private boolean tintWallpaper;
    /** Options › Icon pack and the picked icons as the tiles' art was last loaded for. UI thread. */
    private String artState = "";
    /** Icon packs read so far by package, null for one that would not load; io thread only. */
    private final Map<String, IconPack> packs = new HashMap<>();
    /** The installed icon packs, package -> name, read on io; UI thread. */
    private Map<String, String> iconPacks = new HashMap<>();

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            Uri data = i.getData();
            String changed = data == null ? null : data.getSchemeSpecificPart();
            if (changed != null) {
                // Forget what was read from that package, a pack that would not load included:
                // a pack installed again while another was chosen must load when chosen.
                io.execute(() -> packs.remove(changed));
                loadIconPacks();
                if (artState.contains(changed)) {
                    for (Item it : apps.all) it.artRequested = false;
                }
            }
            loadApps(changed);
        }
    };

    private final BroadcastReceiver time = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            tick();
        }
    };

    private final TvInputManager.TvInputCallback inputWatch = new TvInputManager.TvInputCallback() {
        @Override
        public void onInputStateChanged(String id, int state) {
            loadInputs();
        }

        @Override
        public void onInputAdded(String id) {
            loadInputs();
        }

        @Override
        public void onInputRemoved(String id) {
            loadInputs();
        }

        @Override
        public void onInputUpdated(String id) {
            loadInputs();
        }
    };

    private final class Row {
        final String kind;
        final TextView title;
        final HorizontalScrollView scroll;
        final LinearLayout strip;
        final Grid grid;
        FrameLayout.LayoutParams stripLp;
        List<Item> all = new ArrayList<>();

        Row(String kind, String name, LinearLayout parent) {
            this.kind = kind;
            int edge = dp(56), bleed = dp(14);
            title = Ui.text(Home.this, 12, Ui.FAINT, Ui.MEDIUM);
            title.setText(name.toUpperCase(Locale.ROOT));
            title.setLetterSpacing(0.14f);
            title.setPadding(edge, dp(20), edge, dp(2));
            strip = new LinearLayout(Home.this);
            strip.setClipChildren(false);
            strip.setClipToPadding(false);
            strip.setPadding(bleed, dp(12), bleed, dp(8));
            scroll = new HorizontalScrollView(Home.this) {
                /**
                 * Scrolls only as far as the focused tile needs, with a margin so the next tile
                 * peeks in, as on Apple TV: a row that starts at its first tile stays there
                 * until the focus nears the right edge, instead of re-centring on every move.
                 */
                @Override
                protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) {
                    if (dockFx != null && dockFx.owns(this)) return dockFx.scrollDelta(r);
                    if (getChildCount() == 0) return 0;
                    int view = getWidth() - getPaddingLeft() - getPaddingRight();
                    int range = Math.max(0, getChildAt(0).getWidth() - view);
                    int margin = Math.min(view / 4, r.width() / 2 + dp(24));
                    int x = getScrollX(), target = x;
                    if (r.left - margin < x) target = r.left - margin;
                    else if (r.right + margin > x + view) target = r.right + margin - view;
                    target = Math.max(0, Math.min(range, target));
                    return target - x;
                }
            };
            scroll.setFocusable(false);
            scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                glassMoved();
                if (dockFx != null && dockFx.owns((HorizontalScrollView) v)) dockFx.update();
            });
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setClipChildren(false);
            scroll.setClipToPadding(false);
            scroll.setPadding(edge - bleed, 0, edge - bleed, 0);
            stripLp = new FrameLayout.LayoutParams(WRAP, WRAP);
            scroll.addView(strip, stripLp);
            grid = new Grid(Home.this);
            grid.setPadding(edge, dp(12), edge, dp(8));
            parent.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
            parent.addView(scroll, new LinearLayout.LayoutParams(MATCH, WRAP));
            parent.addView(grid, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        /** Whichever container currently holds the tiles, following Options › Layout. */
        ViewGroup tiles() {
            return "grid".equals(cfg.get(Config.LAYOUT)) ? grid : strip;
        }

        void setVisible(boolean on) {
            boolean gridMode = "grid".equals(cfg.get(Config.LAYOUT));
            title.setVisibility(on ? View.VISIBLE : View.GONE);
            scroll.setVisibility(on && !gridMode ? View.VISIBLE : View.GONE);
            grid.setVisibility(on && gridMode ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Recover.install(this);
        Future<List<Item>> catalog = io.submit(() -> Catalog.apps(this));
        cfg = Config.get(this);
        Future<Map<String, Long>> times = recentFor(Catalog.APPS) == null ? null
                : io.submit(() -> Recent.times(this));
        tv = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
        setContentView(build());

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);
        Keeper.start(this);
        if (tv != null) tv.registerCallback(inputWatch, ui);
        firstApps(catalog, times);
        loadInputs();
        loadIconPacks();
    }

    private void loadIconPacks() {
        io.execute(() -> {
            Map<String, String> found = IconPack.installed(getPackageManager());
            ui.post(() -> iconPacks = found);
        });
    }

    /**
     * Waits for the app list and loads the art of the tiles that fit on screen, so the first
     * frame is complete. After a cold start that frame is what people see first: loading in the
     * background drew the Inputs row alone, focused HDMI 1 for ~0.3 s, then popped the apps and
     * their banners in.
     */
    private void firstApps(Future<List<Item>> catalog, Future<Map<String, Long>> times) {
        artState = artState();
        try {
            apps.all = catalog.get();
            if (times != null) recent = times.get();
        } catch (ExecutionException e) {
            loadApps(null);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            loadApps(null);
            return;
        }
        int fit = getResources().getDisplayMetrics().widthPixels / (cardSize()[0] + dp(18)) + 1;
        boolean cornerIcon = wantsIcon();
        List<Item> first = new ArrayList<>();
        List<Runnable> jobs = new ArrayList<>();
        // A chosen icon pack is read by parsing its whole appfilter; the first frame does not wait
        // for that, and its tiles load their art as they are drawn, like every later tile.
        if (!IconPack.OFF.equals(cfg.get(IconPack.KEY, IconPack.OFF))) return;
        for (Item it : Catalog.visible(cfg, Catalog.APPS, apps.all, recentFor(Catalog.APPS))) {
            if (fit-- <= 0) break;
            first.add(it);
            jobs.add(artJob(it, cornerIcon));
        }
        try {
            io.submit(() -> {
                for (Runnable job : jobs) job.run();
            }).get();
        } catch (ExecutionException e) {
            return; // the tiles load their art as they are drawn
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        for (Item it : first) it.artRequested = true;
    }

    /** What the tiles' art depends on besides the apps themselves. */
    private String artState() {
        return cfg.get(IconPack.KEY, IconPack.OFF) + "|" + cfg.joined(IconPack.CHOSEN);
    }

    /** Loads one tile's art: the settings are read here, on the UI thread; run it on io. */
    private Runnable artJob(Item it, boolean cornerIcon) {
        String pack = cfg.get(IconPack.KEY, IconPack.OFF);
        String chosen = cfg.get(IconPack.CHOSEN + it.id, null);
        return () -> {
            Catalog.art(getPackageManager(), it, cornerIcon, replacementArt(it, chosen, pack));
            // Some apps ship a banner that is only a plain background (FireTV Troubleshooting:
            // all orange): show their icon instead, so the tile says what it is.
            if (it.banner != null && FocusColor.blank(it.banner)) {
                it.banner = null;
                if (it.icon == null && it.info != null) it.icon = it.info.loadIcon(getPackageManager());
            }
        };
    }

    /**
     * The picture that replaces an app's own art: the icon picked for it from the chosen pack,
     * then the chosen pack's match. Null keeps the app's own. io thread only.
     */
    private Drawable replacementArt(Item it, String chosen, String pack) {
        if (IconPack.OWN.equals(chosen)) return null;
        IconPack p = iconPack(pack);
        if (p == null) return null;
        // A picked icon belongs to the pack it came from and only counts while that pack is the
        // chosen one: switching packs needs no tile fixed by hand, switching back restores it.
        String picked = IconMatch.picked(chosen, pack);
        Drawable d = picked == null ? null : p.picture(picked);
        return d != null ? d : p.drawable(it);
    }

    /** An icon pack by package, read once. io thread only. */
    private IconPack iconPack(String pkg) {
        if (!packs.containsKey(pkg)) {
            IconPack p = IconPack.load(getPackageManager(), pkg);
            packs.put(pkg, p);
            if (p != null) Keeper.note("icon pack " + pkg + ": " + p.size() + " apps");
        }
        return packs.get(pkg);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        inFront = true;
        Guard.arrived(this);
        Filter.wake(this);
        cfg.refresh();
        cfg.visited();
        if (cfg.version() != applied) apply();
        else background();
        refreshRecent();
        refreshWeather();
        loadLibrary();
        loadWatch();
        if (wallKey != null && "on".equals(cfg.get(Config.MOTION))) motion.start();
        hero.start();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(time, f);
        tick();
    }

    @Override
    public void onEnterAnimationComplete() {
        Guard.shown();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        inFront = false;
        hero.stop();
        motion.stop();
        stopColorAnimation();
        targetColor = 0;
        unregisterReceiver(time);
        if (moving != null) stopMoving();
    }

    /**
     * An app is in front: the sharp wallpaper (8 MB at 1080p) is let go and decoded again on the
     * way back, with the blurred frost shown meanwhile, so it comes into focus instead of popping.
     */
    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;
        motion.stop();
        wall.setImageDrawable(null);
        // wallKey stays: it is what the frost, tone and Focus effect were made for. Only the
        // sharp picture is gone, and background() decodes it again on the way back.
        wallReleased = true;
        // Bitmap memory is only handed back when the collector runs, and this app makes so little
        // Java garbage that it may not run for minutes. Once the render thread has dropped its
        // last frame, ask for a collection so the 8 MB really goes back while the app plays.
        ui.postDelayed(() -> {
            if (!resumed) Runtime.getRuntime().gc();
        }, 1500);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(packages);
        if (tv != null) tv.unregisterCallback(inputWatch);
        io.shutdownNow();
        colorIo.shutdownNow();
        super.onDestroy();
    }

    /**
     * Android 9 keeps a hidden window's GPU context (about 35 MB on this TV) unless memory is
     * critical. Dropping it while an app plays costs one context rebuild on the way back.
     */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_COMPLETE) return;
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object global = wmg.getMethod("getInstance").invoke(null);
            wmg.getMethod("trimMemory", int.class).invoke(global, TRIM_MEMORY_COMPLETE);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // not reachable on this build: the context simply stays
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A home screen already in front gets no onResume: settings and wallpapers sent from the
        // phone app arrive this way, so read them here too.
        cfg.refresh();
        if (cfg.version() != applied) apply();
        if (moving != null) stopMoving();
        if (intent.getBooleanExtra(Panel.FOCUS_INPUTS, false) && dock()) {
            ui.postDelayed(() -> {
                ViewGroup s = apps.strip;
                View last = s.getChildCount() > 0 ? s.getChildAt(s.getChildCount() - 1) : null;
                if (last != null) {
                    last.requestFocus();
                    showInputs(last);
                }
            }, 150);
            return;
        }
        if (intent.getBooleanExtra(Panel.FOCUS_INPUTS, false)) {
            ui.postDelayed(() -> {
                View first = inputs.tiles().getChildCount() > 0 ? inputs.tiles().getChildAt(0) : null;
                if (first != null) first.requestFocus();
            }, 150);
            return;
        }
        if (resumed) focusFirst();
    }

    @Override
    public void onBackPressed() {
        focusFirst();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (moving == null) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    shift(-1);
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    shift(1);
                    break;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // In a grid, up and down move the tile a whole line; a strip has no lines.
                    if (moving.getParent() instanceof Grid) {
                        int cols = ((Grid) moving.getParent()).columns();
                        shift(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP ? -cols : cols);
                    }
                    break;
                default:
                    stopMoving();
            }
        }
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (!Guard.on() && code == RecentKey.code(cfg) && code != 0) {
            if (!e.isCanceled()) {
                if (e.getEventTime() - e.getDownTime() >= HOLD_MS && locked()) {
                    unlock(this);
                    apply();
                } else if (!locked()) {
                    Recents.toggle(this);
                }
            }
            return true;
        }
        return super.onKeyUp(code, e);
    }

    /**
     * Holding the Recent apps button turns the child lock off, from the home screen or, through
     * {@link Guard}, from any app. Returns false when the lock was already off.
     */
    static boolean unlock(Context c) {
        Config cfg = Config.get(c);
        if (!"on".equals(cfg.get(Config.LOCK))) return false;
        cfg.set(Config.LOCK.key, "off");
        Toast.makeText(c.getApplicationContext(), R.string.lock_off, Toast.LENGTH_LONG).show();
        // A home screen in front shows Options and Settings again: onNewIntent applies the change.
        if (inFront && !(c instanceof Home)) {
            try {
                c.startActivity(new Intent(c, Home.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) {
                // The next return home applies it.
            }
        }
        return true;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MENU && locked()) {
            // Repeats keep arriving while the button is held; the first one past the hold opens it.
            if (e.getRepeatCount() == 0) {
                unlockOpened = false;
                // Five presses within the hold time open it too.
                long now = e.getEventTime();
                if (now - menuFirst > UNLOCK_MS) {
                    menuFirst = now;
                    menuPresses = 0;
                }
                if (++menuPresses >= 5) {
                    menuPresses = 0;
                    menuFirst = 0;
                    startActivity(new Intent(this, Options.class));
                }
            } else if (!unlockOpened && e.getEventTime() - e.getDownTime() >= UNLOCK_MS) {
                unlockOpened = true;
                startActivity(new Intent(this, Options.class));
            }
            return true;
        }
        // The Recent apps button, when Guard isn't on to catch it in every app: answered when it
        // is let go (onKeyUp), since holding it turns the child lock off.
        if (!Guard.on() && code == RecentKey.code(cfg) && code != 0) return true;
        if (code == KeyEvent.KEYCODE_MENU) {
            View f = getCurrentFocus();
            if (f instanceof Tile) menu((Tile) f);
            else startActivity(new Intent(this, Options.class));
            return true;
        }
        return super.onKeyDown(code, e);
    }

    /**
     * The scroll position for a focused rect {@code r}: the earliest of the top or a section
     * title that still shows the row holding {@code r} whole.
     */
    private int rowTarget(ScrollView page, Rect r) {
        View content = page.getChildAt(0);
        List<int[]> rows = rowBlocks(content);
        int[] at = null;
        for (int[] b : rows) {
            if (r.centerY() >= b[0]) at = b;
        }
        if (at == null) return 0;
        int range = Math.max(0, content.getHeight() - page.getHeight());
        return Math.max(0, Math.min(range, stopFor(at, rows, page.getHeight())));
    }

    /**
     * Title top and strip bottom of each visible row, in {@code content}'s coordinates. In grid
     * mode every line of tiles is its own block (the first one starting at the row title), so
     * a grid taller than the screen still scrolls a whole line at a time.
     */
    private List<int[]> rowBlocks(View content) {
        List<int[]> rows = new ArrayList<>();
        for (Row row : rows()) {
            if (row.scroll.getVisibility() == View.VISIBLE) {
                rows.add(new int[] {topIn(row.title, content), topIn(row.scroll, content) + row.scroll.getHeight()});
            } else if (row.grid.getVisibility() == View.VISIBLE) {
                int gridTop = topIn(row.grid, content), lastTop = Integer.MIN_VALUE;
                for (int i = 0; i < row.grid.getChildCount(); i++) {
                    View t = row.grid.getChildAt(i);
                    if (t.getTop() == lastTop) continue;
                    int start = lastTop == Integer.MIN_VALUE ? topIn(row.title, content) : gridTop + t.getTop() - dp(12);
                    lastTop = t.getTop();
                    rows.add(new int[] {start, gridTop + t.getBottom() + dp(8)});
                }
            }
        }
        return rows;
    }

    /** The earliest of the top or a row title that shows the whole of {@code at}. */
    private static int stopFor(int[] at, List<int[]> rows, int height) {
        if (height >= at[1]) return 0;
        for (int[] b : rows) {
            if (b[0] <= at[0] && b[0] + height >= at[1]) return b[0];
        }
        return at[0];
    }

    /**
     * When the page is taller than the screen, pads its bottom just enough that every row's stop
     * is reachable. Otherwise the last stop is clamped and the clock above it shows half cut.
     */
    private void fitBottom(ScrollView page) {
        View content = page.getChildAt(0);
        if (content == null || page.getHeight() == 0) return;
        int base = dp(32), height = page.getHeight();
        int natural = content.getHeight() - content.getPaddingBottom() + base;
        int want = base;
        if (natural > height) {
            int last = 0;
            List<int[]> rows = rowBlocks(content);
            for (int[] b : rows) last = Math.max(last, stopFor(b, rows, height));
            want = base + Math.max(0, last + height - natural);
        }
        if (content.getPaddingBottom() != want) {
            content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), want);
        }
    }

    /** {@code v}'s top edge in {@code content}'s coordinates. */
    private static int topIn(View v, View content) {
        int y = 0;
        while (v != null && v != content) {
            y += v.getTop();
            v = (View) v.getParent();
        }
        return y;
    }

    private View build() {
        root = new FrameLayout(this);
        wall = new ImageView(this);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(wall, new FrameLayout.LayoutParams(MATCH, MATCH));
        motion = new Motion(wall, this::glassMoved, dp(28));
        back = new ImageView(this);
        back.setScaleType(ImageView.ScaleType.CENTER_CROP);
        back.setAlpha(0f);
        root.addView(back, new FrameLayout.LayoutParams(MATCH, MATCH));
        shade = new View(this);
        root.addView(shade, new FrameLayout.LayoutParams(MATCH, MATCH));
        tint = new View(this);
        root.addView(tint, new FrameLayout.LayoutParams(MATCH, MATCH));
        spot = new Spot(this);
        root.addView(spot, new FrameLayout.LayoutParams(MATCH, MATCH));

        ScrollView scroll = new ScrollView(this) {
            /** Scrolls in whole rows: the focused row shows complete, and a row starts at the top edge. */
            @Override
            protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) {
                return rowTarget(this, r) - getScrollY();
            }

            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                fitBottom(this);
            }

            /**
             * Up and down only move the focus; scrolling follows it. Left to ScrollView, a press
             * with nothing focusable that way scrolls half a screen and leaves rows cut.
             */
            @Override
            public boolean executeKeyEvent(KeyEvent e) {
                switch (e.getKeyCode()) {
                    case KeyEvent.KEYCODE_DPAD_UP:
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                    case KeyEvent.KEYCODE_PAGE_UP:
                    case KeyEvent.KEYCODE_PAGE_DOWN:
                    case KeyEvent.KEYCODE_SPACE:
                        return false;
                    default:
                        return super.executeKeyEvent(e);
                }
            }
        };
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipChildren(false);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> glassMoved());
        root.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
        callout = Dock.callout(this);
        root.addView(callout, new FrameLayout.LayoutParams(WRAP, WRAP));

        LinearLayout column = new LinearLayout(this) {
            @Override
            public View focusSearch(View focused, int direction) {
                // The library banner sits between the chips and the rows; Down from it
                // goes where Down from the chips goes without it.
                if (focused == hero && direction == View.FOCUS_UP) {
                    for (TextView c : chips) if (c.getVisibility() == View.VISIBLE) return c;
                }
                if (focused == hero && direction != View.FOCUS_DOWN) return focused;
                if (direction == View.FOCUS_DOWN && chips.contains(focused) && heroShown()) {
                    return hero;
                }
                if (direction == View.FOCUS_DOWN && (chips.contains(focused) || focused == hero)) {
                    View remembered = rememberedTile(lastFocusedKind);
                    if (remembered != null) return remembered;
                    for (Row row : rows()) {
                        View below = nearest(row.tiles(), focused);
                        if (below != null) return below;
                    }
                }
                if (dock() && focused.getParent() == apps.strip
                        && (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT)) {
                    int idx = apps.strip.indexOfChild(focused);
                    int last = apps.strip.getChildCount() - 1;
                    if (direction == View.FOCUS_LEFT && idx == 0) return focused;
                    if (direction == View.FOCUS_RIGHT && idx == last) return focused;
                    return apps.strip.getChildAt(direction == View.FOCUS_LEFT ? idx - 1 : idx + 1);
                }
                if (focused instanceof Tile
                        && focused.getParent() instanceof ViewGroup) {
                    Tile tile = (Tile) focused;
                    ViewGroup parent = (ViewGroup) tile.getParent();
                    int idx = parent.indexOfChild(tile);
                    int count = parent.getChildCount();
                    boolean grid = parent instanceof Grid;
                    int cols = grid ? ((Grid) parent).columns() : 1;

                    // Left and right stop at the edge of a row instead of jumping away
                    // from it: no tile of another row takes the focus.
                    if (direction == View.FOCUS_LEFT) {
                        boolean edge = grid ? idx % cols == 0 : idx == 0;
                        if (edge) return focused;
                    }
                    if (direction == View.FOCUS_RIGHT) {
                        boolean edge = grid
                                ? (idx + 1) % cols == 0 || idx == count - 1
                                : idx == count - 1;
                        if (edge) return focused;
                    }

                    // Up from the first line of the apps row goes to the library banner.
                    if (direction == View.FOCUS_UP && Catalog.APPS.equals(tile.kind)
                            && heroShown() && !(grid && aboveInGrid(parent, tile))) {
                        return hero;
                    }

                    // Stay in a grid until its last/first line. Crossing a section restores
                    // that section's own last tile, even if the same app is also pinned above.
                    if (direction == View.FOCUS_DOWN) {
                        int target = grid ? belowInGrid(parent, tile) : -1;
                        if (target >= 0) return parent.getChildAt(target);
                        View below = adjacentTile(tile.kind, 1, focused);
                        return below != null ? below : focused;
                    }
                    if (direction == View.FOCUS_UP && !(grid && aboveInGrid(parent, tile))) {
                        View above = adjacentTile(tile.kind, -1, focused);
                        if (above != null) return above;
                        if (locked()) return focused;
                    }
                }
                View next = super.focusSearch(focused, direction);
                if (next == null && direction == View.FOCUS_UP && !chips.isEmpty()) {
                    int[] at = new int[2];
                    focused.getLocationOnScreen(at);
                    int x = at[0] + focused.getWidth() / 2;
                    TextView best = null;
                    int bestGap = Integer.MAX_VALUE;
                    for (TextView c : chips) {
                        c.getLocationOnScreen(at);
                        int gap = Math.abs(at[0] + c.getWidth() / 2 - x);
                        if (gap < bestGap) {
                            bestGap = gap;
                            best = c;
                        }
                    }
                    return best != null ? best : chips.get(0);
                }
                return next;
            }
        };
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        column.setPadding(0, dp(40), 0, dp(32));
        scroll.addView(column, new FrameLayout.LayoutParams(MATCH, WRAP));

        head = new LinearLayout(this);
        head.setClipChildren(false);
        head.setClipToPadding(false);
        head.setGravity(Gravity.TOP);
        head.setPadding(dp(56), 0, dp(56), dp(12));
        LinearLayout when = new LinearLayout(this);
        when.setOrientation(LinearLayout.VERTICAL);
        whenBox = when;
        // Balances the chips on the right, so the dock's big clock sits in the true center.
        balance = new View(this);
        balance.setVisibility(View.GONE);
        head.addView(balance, new LinearLayout.LayoutParams(0, 1));
        clock = Ui.text(this, 52, Ui.TEXT, Ui.LIGHT);
        date = Ui.text(this, 15, Ui.MUTED, Ui.MEDIUM);
        date.setPadding(dp(2), dp(8), 0, 0);
        greeting = Ui.text(this, 20, Ui.TEXT, Ui.MEDIUM);
        greeting.setVisibility(View.GONE);
        greeting.setPadding(0, 0, 0, dp(2));
        when.addView(greeting);
        when.addView(clock);
        when.addView(date);
        // The glass clock's light runs top to bottom of the digits, so it follows their height.
        clock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot) styleClock();
        });
        widget = new ClockWidget(this);
        widget.setVisibility(View.GONE);
        when.addView(widget, new LinearLayout.LayoutParams(WRAP, WRAP));
        weatherLine = new ClockWidget(this);
        weatherLine.setVisibility(View.GONE);
        when.addView(weatherLine, new LinearLayout.LayoutParams(WRAP, WRAP));
        meter = new Meter(this);
        meter.setWords(getString(R.string.meter_title), getString(R.string.meter_free),
                getString(R.string.meter_low));
        meter.setVisibility(View.GONE);
        LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(WRAP, WRAP);
        under.topMargin = dp(12);
        under.leftMargin = dp(2);
        when.addView(meter, under);
        head.addView(when, new LinearLayout.LayoutParams(0, WRAP, 1f));
        head.addView(chip(getString(R.string.control_panel), R.drawable.chip_panel, R.drawable.chip_panel_mark,
                v -> startActivity(new Intent(this, Panel.class))));
        head.addView(chip(getString(R.string.options), R.drawable.chip_options, R.drawable.chip_options_mark,
                v -> startActivity(new Intent(this, Options.class))));
        head.addView(chip(getString(R.string.settings), R.drawable.chip_settings, R.drawable.chip_settings_mark,
                v -> openSettings()));
        column.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));
        // Home position › Bottom: the page fills the screen (setFillViewport), and this stretch
        // takes what the banner and the rows leave of it, so they sit on the bottom edge. When
        // they do not fit on one screen it gets nothing, and the page scrolls as with Top.
        spacer = new View(this);
        spacer.setVisibility(View.GONE);
        column.addView(spacer, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        hero = new Hero(this, ui, io);
        hero.setOnClickListener(v -> hero.openCurrent());
        hero.setOnFocusChangeListener((v, has) -> {
            if (has) {
                focusBackground(null);
                focusBackdrop(null);
                dockFx.reset();
            }
        });
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(MATCH, dp(220));
        heroLp.leftMargin = dp(56);
        heroLp.rightMargin = dp(56);
        heroLp.topMargin = dp(2);
        column.addView(hero, heroLp);
        this.column = column;

        apps = new Row(Catalog.APPS, getString(R.string.row_apps), column);
        dockFx = new Dock(apps.scroll, apps.strip, callout, dp(10));
        watch = new Row(Catalog.WATCH, getString(R.string.row_watch), column);
        watch.setVisible(false);
        allApps = new Row(Catalog.ALL_APPS, getString(R.string.row_all_apps), column);
        allApps.setVisible(false);
        inputs = new Row(Catalog.INPUTS, getString(R.string.row_inputs), column);
        return root;
    }

    /**
     * The index of the tile below {@code tile}, or -1 when it is in the last line. Only the
     * last line of a grid can be shorter than the others: a tile with no tile directly under
     * it takes the last tile of the line below, the nearest one in that line.
     */
    private static int belowInGrid(ViewGroup parent, Tile tile) {
        int cols = ((Grid) parent).columns();
        int index = parent.indexOfChild(tile), count = parent.getChildCount();
        if (index / cols >= (count - 1) / cols) return -1;
        return Math.min(index + cols, count - 1);
    }

    /** True when the grid has another line above {@code tile}. */
    private static boolean aboveInGrid(ViewGroup parent, Tile tile) {
        int cols = ((Grid) parent).columns();
        return parent.indexOfChild(tile) - cols >= 0;
    }

    /**
     * The child of {@code strip} horizontally closest to {@code from}, restricted to its top
     * visual row so a wrapped grid does not match a tile several rows further down.
     */
    private static View nearest(ViewGroup strip, View from) {
        int n = strip.getChildCount();
        if (n == 0) return null;
        int[] at = new int[2];
        from.getLocationOnScreen(at);
        int x = at[0] + from.getWidth() / 2;
        int[] ys = new int[n];
        int topY = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            strip.getChildAt(i).getLocationOnScreen(at);
            ys[i] = at[1];
            topY = Math.min(topY, at[1]);
        }
        View best = null;
        int bestGap = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            if (ys[i] != topY) continue;
            View c = strip.getChildAt(i);
            c.getLocationOnScreen(at);
            int gap = Math.abs(at[0] + c.getWidth() / 2 - x);
            if (gap < bestGap) {
                bestGap = gap;
                best = c;
            }
        }
        return best;
    }

    private boolean locked() {
        return "on".equals(cfg.get(Config.LOCK));
    }

    private boolean atBottom() {
        return "bottom".equals(cfg.get(Config.POSITION)) || dock();
    }

    /** Options › Layout › Dock: a big clock, and the apps as icons in a glass dock at the bottom. */
    private boolean dock() {
        return "dock".equals(cfg.get(Config.LAYOUT));
    }

    /**
     * A chip in the corner. Options › Chip style picks its look: the text chip (the default), or
     * a round icon button whose name shows next to the icon only while it has the focus, so the
     * corner stays quiet and the remote still says where OK goes. {@code shape} and
     * {@code mark} are the two layers {@link Ui#chipIcon} tints; {@link #apply} draws them.
     */
    private TextView chip(String label, int shape, int mark, View.OnClickListener click) {
        TextView v = Ui.text(this, 14, Ui.TEXT, Ui.MEDIUM);
        v.setTag(new int[] {shape, mark});
        v.setContentDescription(label);
        v.setGravity(Gravity.CENTER);
        v.setFocusable(true);
        v.setClickable(true);
        v.setOnClickListener(click);
        v.setOnFocusChangeListener((view, has) -> {
            chipLook(v, has);
            view.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(110).start();
            if (has) {
                focusBackground(null);
                focusBackdrop(null);
                dockFx.reset();
            }
        });
        chipLook(v, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.leftMargin = dp(10);
        lp.topMargin = dp(6);
        v.setLayoutParams(lp);
        chips.add(v);
        return v;
    }

    private boolean iconChips() {
        return "icons".equals(cfg.get(Config.CHIPS));
    }

    /** Text and padding for the chip style: the name always for text, on focus only for icons. */
    private void chipLook(TextView c, boolean focused) {
        if (!iconChips()) {
            c.setText(c.getContentDescription());
            c.setCompoundDrawablePadding(0);
            c.setPadding(dp(18), dp(9), dp(18), dp(9));
            return;
        }
        c.setText(focused ? c.getContentDescription() : "");
        c.setCompoundDrawablePadding(focused ? dp(8) : 0);
        c.setPadding(dp(10), dp(10), dp(focused ? 16 : 10), dp(10));
    }

    private void apply() {
        applied = cfg.version();
        int accent = cfg.accent();
        boolean icons = iconChips();
        for (TextView c : chips) {
            Ui.focusStyle(c, accent, 0x14FFFFFF, dp(icons ? 21 : 18));
            int[] art = (int[]) c.getTag();
            c.setCompoundDrawablesRelative(icons ? Ui.chipIcon(getDrawable(art[0]), getDrawable(art[1]),
                    accent, dp(22)) : null, null, null, null);
            chipLook(c, c.isFocused());
            c.setVisibility(locked() ? View.GONE : View.VISIBLE);
        }
        meter.setVisibility("on".equals(cfg.get(Config.MEMORY)) ? View.VISIBLE : View.GONE);
        meter.setAccent(accent);
        hero.setAccent(accent);
        spacer.setVisibility(atBottom() ? View.VISIBLE : View.GONE);
        apps.title.setText(getString("on".equals(cfg.get(Config.ALL_APPS))
                ? R.string.row_pinned_apps : R.string.row_apps).toUpperCase(Locale.ROOT));
        String state = artState();
        if (!state.equals(artState)) {
            artState = state;
            for (Item it : apps.all) it.artRequested = false;
        }
        layoutForDock();
        render(apps);
        render(watch);
        render(allApps);
        render(inputs);
        background();
        applyInk();
        tick();
    }

    /** Rebuilds the app list, keeping loaded art for every package except {@code changed}. */
    private void loadApps(String changed) {
        int generation = ++appsGeneration;
        io.execute(() -> {
            List<Item> list = Catalog.apps(this);
            ui.post(() -> {
                if (generation != appsGeneration || isDestroyed()) return;
                for (Item fresh : list) {
                    for (Item old : apps.all) {
                        if (old.id.equals(fresh.id) && !old.id.equals(changed) && old.artRequested) {
                            fresh.banner = old.banner;
                            fresh.icon = old.icon;
                            fresh.artRequested = true;
                            fresh.backgroundColor = old.backgroundColor;
                        }
                    }
                }
                apps.all = list;
                render(apps);
                render(allApps);
            });
        });
    }

    private boolean heroShown() {
        return hero.getVisibility() == View.VISIBLE && hero.hasEntries();
    }

    /** Reads the library folder off the UI thread; the banner hides while it has no titles. */
    private void loadLibrary() {
        int generation = ++libraryGeneration;
        boolean on = "on".equals(cfg.get(Config.LIBRARY));
        io.execute(() -> {
            List<Library.Entry> list = on ? Library.load(this, cfg) : new ArrayList<>();
            ui.post(() -> {
                if (generation != libraryGeneration || isDestroyed()) return;
                boolean was = heroShown();
                hero.setEntries(list);
                if (was && !heroShown()) focusFirst();
                // A shorter top keeps the clock, banner and apps row on one screen.
                column.setPadding(0, heroShown() ? dp(26) : dp(40), 0, column.getPaddingBottom());
                adjustAppRowPosition();
            });
        });
    }

    private void loadInputs() {
        inputs.all = Catalog.inputs(this, tv);
        render(inputs);
    }

    /** The last-used times to sort {@code kind} by, or null when it keeps the user's order. */
    private Map<String, Long> recentFor(String kind) {
        return Catalog.APPS.equals(kind) && "recent".equals(cfg.get(Config.ORDER)) ? recent : null;
    }

    /** With App order › Recently used, re-sorts the apps row on the way back home. */
    private void refreshRecent() {
        if (recentFor(Catalog.APPS) == null) return;
        io.execute(() -> {
            Map<String, Long> times = Recent.times(this);
            ui.post(() -> {
                if (isDestroyed() || recentFor(Catalog.APPS) == null) return;
                List<Item> before = Catalog.visible(cfg, Catalog.APPS, apps.all, recent);
                recent = times;
                if (!before.equals(Catalog.visible(cfg, Catalog.APPS, apps.all, recent))) render(apps);
            });
        });
    }

    private void render(Row row) {
        if (moving != null && moving.kind.equals(row.kind)) stopMoving();
        View focused = getCurrentFocus();
        String keep = focused instanceof Tile && ((Tile) focused).kind.equals(row.kind)
                ? ((Tile) focused).item.id : null;
        boolean gridMode = "grid".equals(cfg.get(Config.LAYOUT));
        ViewGroup target = gridMode ? row.grid : row.strip;
        row.strip.removeAllViews();
        row.grid.removeAllViews();

        boolean enabled = (!Catalog.INPUTS.equals(row.kind) || "on".equals(cfg.get(Config.INPUTS)))
                && (row != watch || "on".equals(cfg.get(Config.WATCH)))
                // The dock screen is the clock and the dock: inputs are its last icon.
                && !(dock() && (row == inputs || row == watch || row == allApps));
        List<Item> shown = enabled ? Catalog.visible(cfg, row.kind,
                row == allApps ? apps.all : row.all, recentFor(row.kind))
                : new ArrayList<>();
        // Dock › Apps in the dock: the first ones stay, the rest go behind the ••• icon.
        List<Item> more = new ArrayList<>();
        int inDock = row == apps && dock() ? dockKeep() : Integer.MAX_VALUE;
        // (inDock + 1 would wrap round for "all"; a folder of one app is no folder)
        if (inDock != Integer.MAX_VALUE && shown.size() > inDock + 1) {
            more = new ArrayList<>(shown.subList(inDock, shown.size()));
            shown = new ArrayList<>(shown.subList(0, inDock));
        }
        dockMore = row == apps ? more : dockMore;
        int[] size = cardSize();
        int w = size[0], h = Catalog.isApp(row.kind) ? size[1] : Math.round(size[1] * 0.56f);
        if (row == watch) {
            w = Math.round(size[0] * 1.3f);
            h = w * 9 / 16;
        } else if (row == apps && dock()) {
            int count = shown.size() + (more.isEmpty() ? 0 : 1) + ("on".equals(cfg.get(Config.INPUTS)) ? 1 : 0);
            w = h = dockSize(count);
        }
        String labels = cfg.get(Config.LABELS);
        int accent = cfg.accent();
        int index = 0, restore = -1;
        for (Item it : shown) {
            Tile t = new Tile(this, it, row.kind, Catalog.label(cfg, it), w, h, labels, accent);
            t.setOnClickListener(v -> open((Tile) v));
            t.setOnFocusChangeListener((v, has) -> {
                if (has) {
                    Tile tile = (Tile) v;
                    lastFocusedKind = tile.kind;
                    lastIds.put(tile.kind, tile.item.id);
                    focusBackground(tile.item);
                    focusBackdrop(Catalog.isApp(tile.kind) ? tile : null);
                    if (dock() && row == apps) dockFx.focus(tile, Catalog.label(cfg, tile.item));
                    else dockFx.reset();
                }
            });
            t.setOnLongClickListener(v -> {
                if (!locked()) menu((Tile) v);
                return true;
            });
            if (gridMode) {
                target.addView(t, new ViewGroup.LayoutParams(WRAP, WRAP));
            } else {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
                if (dock() && row == apps) {
                    lp.leftMargin = dockGap(w) / 2;
                    lp.rightMargin = dockGap(w) - dockGap(w) / 2;
                } else {
                    lp.rightMargin = dp(18);
                }
                target.addView(t, lp);
            }
            if (it.id.equals(keep)) restore = index;
            index++;
            if (Catalog.isApp(row.kind) && (!it.artRequested
                    || wantsIcon() && it.icon == null)) loadArt(it);
        }
        if (row == apps && dock() && !more.isEmpty()) {
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(w, w);
            mlp.leftMargin = dockGap(w) / 2;
            mlp.rightMargin = dockGap(w) - dockGap(w) / 2;
            target.addView(dockButton(w, Glyph.MORE, getString(R.string.more_apps), this::showMore), mlp);
        }
        if (row == apps && dock() && "on".equals(cfg.get(Config.INPUTS))) {
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(w, w);
            ilp.leftMargin = dockGap(w) / 2;
            ilp.rightMargin = dockGap(w) - dockGap(w) / 2;
            target.addView(inputsButton(w), ilp);
        }
        if (row == apps && dock()) {
            // Options › Dock style and Glass blur: five icons at a time on an arc or a line.
            int blur;
            try {
                blur = Integer.parseInt(cfg.get(Config.DOCK_BLUR));
            } catch (NumberFormatException e) {
                blur = 5;
            }
            dockFx.configure(!"straight".equals(cfg.get(Config.DOCK_STYLE)), w, dockGap(w), blur,
                    apps.strip.getChildCount());
        }
        row.setVisible(!shown.isEmpty());
        if (row == apps && dock()) apps.title.setVisibility(View.GONE);
        adjustAppRowPosition();
        if (shown.isEmpty()) {
            // Nothing is left to come back to: forget the tile that used to be here.
            lastIds.remove(row.kind);
        }
        if (restore >= 0) {
            target.getChildAt(restore).requestFocus();
        } else if (keep != null && target.getChildCount() > 0) {
            target.getChildAt(0).requestFocus();
        } else if (getCurrentFocus() == null || !landed) {
            if (landed || !landOnLast(row)) focusFirst();
        }
    }

    private boolean isInputsHidden() {
        if (inputs == null || !"on".equals(cfg.get(Config.INPUTS))) return true;
        return inputs.title.getVisibility() != View.VISIBLE;
    }

    private int appRowShift() {
        int titleH = apps.title.getHeight();
        if (titleH <= 0) {
            apps.title.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            titleH = apps.title.getMeasuredHeight();
        }
        if (titleH <= 0) titleH = dp(38);
        int scrollH = cardSize()[1] + dp(46);
        int desired = Math.round((titleH + scrollH) * 0.70f);

        int screenH = getResources().getDisplayMetrics().heightPixels;
        int headH = head != null && head.getHeight() > 0 ? head.getHeight() : 0;
        if (headH <= 0 && head != null) {
            head.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            headH = head.getMeasuredHeight();
        }
        if (headH <= 0) headH = dp(96);
        int maxShift = Math.max(0, screenH - dp(40) - headH - titleH - scrollH - dp(32));
        return Math.min(desired, maxShift);
    }

    private void adjustAppRowPosition() {
        if (apps == null || apps.title == null) return;
        ViewGroup.LayoutParams params = apps.title.getLayoutParams();
        if (!(params instanceof LinearLayout.LayoutParams)) return;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) params;
        // The library banner takes that space when it shows, and so does All apps. With Home
        // position › Bottom the spacer already puts the apps on the bottom edge: the shift is
        // measured from the display, not the page, and could push them below it.
        int targetMargin = (!atBottom() && !"grid".equals(cfg.get(Config.LAYOUT)) && isInputsHidden()
                && !heroShown() && allApps.title.getVisibility() != View.VISIBLE) ? appRowShift() : 0;
        if (lp.topMargin != targetMargin) {
            lp.topMargin = targetMargin;
            apps.title.setLayoutParams(lp);
        }
    }

    private void loadArt(Item it) {
        it.artRequested = true;
        Runnable job = artJob(it, wantsIcon());
        io.execute(() -> {
            job.run();
            ui.post(() -> {
                for (Row row : new Row[] {apps, allApps}) {
                    ViewGroup tiles = row.tiles();
                    for (int i = 0; i < tiles.getChildCount(); i++) tiles.getChildAt(i).invalidate();
                }
                if (focusedItem() == it) focusBackground(it);
            });
        });
    }

    private Item focusedItem() {
        View focused = getCurrentFocus();
        return focused instanceof Tile ? ((Tile) focused).item : null;
    }

    private void focusBackground(Item it) {
        String mode = cfg.get(Config.BACKGROUND);
        if (!resumed || !"adaptive".equals(mode) && !"adaptive-tint".equals(mode)) return;
        if ("adaptive-tint".equals(mode) && !tintWallpaper) return;
        if (it != null && it.info != null && it.backgroundColor == 0 && !it.colorRequested
                && (it.banner != null || it.icon != null)) {
            it.colorRequested = true;
            colorIo.execute(() -> {
                int color = FocusColor.from(it.banner != null ? it.banner : it.icon);
                ui.post(() -> {
                    it.backgroundColor = color;
                    if (focusedItem() == it) focusBackground(it);
                });
            });
        }
        int color = it == null || it.backgroundColor == 0 ? FocusColor.FALLBACK : it.backgroundColor;
        if ("adaptive-tint".equals(mode)) color = FocusColor.tint(color);
        if (color == targetColor) return;
        targetColor = color;
        stopColorAnimation();
        if (Settings.Global.getFloat(getContentResolver(), "animator_duration_scale", 1f) == 0f) {
            setAdaptiveColor(color);
            return;
        }
        colorAnimation = ValueAnimator.ofArgb(displayedColor, color);
        colorAnimation.setDuration(250);
        colorAnimation.addUpdateListener(a -> setAdaptiveColor((Integer) a.getAnimatedValue()));
        colorAnimation.start();
    }

    private void setAdaptiveColor(int color) {
        displayedColor = color;
        if ("adaptive-tint".equals(backgroundMode)) tint.setBackgroundColor(color);
        else root.setBackgroundColor(color);
    }

    private void stopColorAnimation() {
        if (colorAnimation != null) {
            colorAnimation.cancel();
            colorAnimation = null;
        }
    }

    /** N TV Design: the space between two dock icons, in proportion to their size. */
    private int dockGap(int icon) {
        return Math.round(icon * 0.28f);
    }

    /** The dock's icon tiles: square, Options › Dock size (48 to 96 dp, 64 by default). */
    private int dockSize(int count) {
        int step;
        try {
            step = Integer.parseInt(cfg.get(Config.DOCK_SIZE));
        } catch (NumberFormatException e) {
            step = 3;
        }
        int wanted = dp(40 + 8 * Math.max(1, Math.min(7, step)));
        // N TV Design: the bar is as long as its icons; they only shrink if they would not fit.
        int room = getResources().getDisplayMetrics().widthPixels - dp(88);
        int fit = Math.round(room / (Math.max(1, count) * 1.28f + 0.9f));
        return Math.max(dp(40), Math.min(wanted, fit));
    }

    /**
     * Lays the home screen out for the dock or for rows: the clock's size and place, the apps
     * row's title, frame and centering. Called from apply(), before the rows are drawn.
     */
    private void layoutForDock() {
        boolean on = dock();
        clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, on ? 112 : 52);
        date.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, on ? 19 : 15);
        whenBox.setGravity(on ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        // The clock and date fill the box's width, so their own text is centred too.
        clock.setGravity(on ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        date.setGravity(on ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        // In the dock the date sits above the clock, as on tvOS and iOS.
        whenBox.removeView(date);
        whenBox.addView(date, on ? 1 : 2); // greeting, date, clock in the dock; clock, date in rows
        greeting.setGravity(on ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        greeting.setVisibility(on && "on".equals(cfg.get(Config.GREETING)) ? View.VISIBLE : View.GONE);
        date.setPadding(dp(2), on ? 0 : dp(8), 0, on ? dp(2) : 0);
        balance.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!balancing) {
            balancing = true;
            head.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> balanceChips());
        }
        head.post(this::balanceChips);
        apps.title.setVisibility(on ? View.GONE : apps.title.getVisibility());
        apps.stripLp.gravity = on ? Gravity.CENTER_HORIZONTAL : Gravity.START;
        apps.strip.setLayoutParams(apps.stripLp);
        apps.strip.setPadding(on ? dp(16) : dp(14), on ? dp(12) : dp(12), on ? dp(4) : dp(14),
                on ? dp(12) : dp(8));
        apps.strip.setBackground(null);
        apps.strip.setElevation(0);
        apps.scroll.setBackground(on ? new DockBar(apps.scroll, dockFx) : null);
        if (!on) {
            dockFx.disable();
            apps.scroll.setPadding(dp(56) - dp(14), 0, dp(56) - dp(14), 0);
        }
        layoutClock();
    }

    /**
     * N TV Design: Options › Clock & weather. The chosen look in the clock box: Classic keeps the big
     * clock (with a weather line under it), the others show the glass pill, glass card or minimal
     * widget; then the position (top left, top center, or lower in the middle), size and colour.
     */
    private void layoutClock() {
        String look = cfg.get(Config.CLOCK_WIDGET);
        boolean classic = "classic".equals(look);
        boolean weatherOn = "on".equals(cfg.get(Config.WEATHER));
        String pos = cfg.get(Config.CLOCK_POS);
        boolean left = "left".equals(pos);
        String sz = cfg.get(Config.CLOCK_SIZE);
        float size = "s".equals(sz) ? 0.85f : "l".equals(sz) ? 1.2f : 1f;
        int color = ClockWidget.colorOf(cfg.get(Config.CLOCK_COLOR), cfg.accent());
        clock.setVisibility(classic ? View.VISIBLE : View.GONE);
        date.setVisibility(classic ? View.VISIBLE : View.GONE);
        if (!classic) greeting.setVisibility(View.GONE);
        widget.setVisibility(classic ? View.GONE : View.VISIBLE);
        if (!classic) widget.setup(look, color, size, weatherOn);
        weatherLine.setVisibility(classic && weatherOn ? View.VISIBLE : View.GONE);
        if (classic && weatherOn) weatherLine.setup(ClockWidget.LINE, color, size, true);
        int g = left ? Gravity.START : Gravity.CENTER_HORIZONTAL;
        whenBox.setGravity(g);
        if (classic) {
            clock.setGravity(g);
            date.setGravity(g);
            greeting.setGravity(g);
        }
        balance.setVisibility(left ? View.GONE : View.VISIBLE);
        whenBox.setPadding(0, "middle".equals(pos) ? dp(44) : 0, 0, 0);
        styleClock();
        showWeather();
        tick();
        head.post(this::balanceChips);
    }

    /** Shows the last weather reading in the widget and the weather line. */
    private void showWeather() {
        if (weatherNow == null) weatherNow = Weather.cached(this);
        Weather.Now n = weatherNow != null && Weather.key(cfg).equals(weatherNow.key) ? weatherNow : null;
        String city = Weather.city(cfg.get(Config.WEATHER_CITY))[1];
        widget.setWeather(n, city, cfg);
        weatherLine.setWeather(n, city, cfg);
    }

    /** Reads the weather again when the last reading is half an hour old or for another city. */
    private void refreshWeather() {
        if (!"on".equals(cfg.get(Config.WEATHER)) || weatherBusy || isDestroyed()) return;
        if (weatherNow == null) weatherNow = Weather.cached(this);
        if (!Weather.stale(weatherNow, Weather.key(cfg))) return;
        weatherBusy = true;
        Context app = getApplicationContext();
        // Its own thread: a slow network must not hold up the icons on the io thread.
        new Thread(() -> {
            Weather.Now n = Weather.fetch(app, cfg);
            ui.post(() -> {
                weatherBusy = false;
                if (isDestroyed()) return;
                if (n != null) weatherNow = n;
                showWeather();
            });
        }, "weather").start();
    }

    private boolean balancing;
    /** Each end of the dock bar leaves this many icon widths for magnified icons to grow into. */
    private static final float DOCK_ENDS = 0.55f;

    /** Sets the left spacer to the chips' width, so the dock's clock is centred on the screen. */
    private void balanceChips() {
        if (balance.getVisibility() != View.VISIBLE) return;
        int w = 0;
        for (TextView c : chips) {
            if (c.getVisibility() != View.VISIBLE) continue;
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) c.getLayoutParams();
            w += c.getWidth() + m.leftMargin + m.rightMargin;
        }
        ViewGroup.LayoutParams lp = balance.getLayoutParams();
        if (w > 0 && lp.width != w) {
            lp.width = w;
            balance.setLayoutParams(lp);
        }
    }

    private int[] cardSize() {
        switch (cfg.get(Config.TILES)) {
            case "small":
                return new int[] {dp(144), dp(81)};
            case "large":
                return new int[] {dp(224), dp(126)};
            default:
                return new int[] {dp(180), dp(101)};
        }
    }

    /**
     * The tile of {@code kind} that was focused last, or null when there is none left.
     */
    private View rememberedTile(String kind) {
        if (kind == null) return null;
        String id = lastIds.get(kind);
        if (id == null) return null;
        View v = findTile(kind, id);
        if (v == null) {
            // The tile is gone: the row was rebuilt without it.
            lastIds.remove(kind);
        }
        return v;
    }

    /** The tile with this id in the row of {@code kind}, or null when there is none. */
    private View findTile(String kind, String id) {
        if (kind == null || id == null) return null;
        Row row = row(kind);
        if (row == null || row.title.getVisibility() != View.VISIBLE) return null;
        ViewGroup tiles = row.tiles();
        for (int i = 0; i < tiles.getChildCount(); i++) {
            View v = tiles.getChildAt(i);
            if (v instanceof Tile
                    && ((Tile) v).kind.equals(kind)
                    && ((Tile) v).item.id.equals(id)) {
                return v;
            }
        }
        return null;
    }

    private Row[] rows() {
        return new Row[] {apps, watch, allApps, inputs};
    }

    private Row row(String kind) {
        for (Row row : rows()) if (row.kind.equals(kind)) return row;
        return null;
    }

    /** The next nonempty section in this direction, skipping hidden sections. */
    private View adjacentTile(String kind, int step, View from) {
        Row[] sections = rows();
        for (int i = 0; i < sections.length; i++) {
            if (!sections[i].kind.equals(kind)) continue;
            for (int j = i + step; j >= 0 && j < sections.length; j += step) {
                Row next = sections[j];
                if (next.title.getVisibility() != View.VISIBLE) continue;
                View remembered = rememberedTile(next.kind);
                if (remembered != null) return remembered;
                View nearest = nearest(next.tiles(), from);
                if (nearest != null) return nearest;
            }
            break;
        }
        return null;
    }

    /**
     * On a fresh start (after a reboot, or when Android closed this launcher for memory while an
     * app played) the cursor goes to the app opened last, not the first one. Returns false when
     * that app is not in {@code row}.
     */
    private boolean landOnLast(Row row) {
        if (row != apps) return false;
        String id = getSharedPreferences(LAST, MODE_PRIVATE).getString(LAST, null);
        View v = null;
        // Not findTile: the dock hides the row's title, and findTile skips such rows.
        ViewGroup tiles = apps.tiles();
        for (int i = 0; id != null && v == null && i < tiles.getChildCount(); i++) {
            View t = tiles.getChildAt(i);
            if (t instanceof Tile && id.equals(((Tile) t).item.id)) v = t;
        }
        if (v == null) return false;
        landed = true;
        v.requestFocus();
        return true;
    }

    private void focusFirst() {
        View first = null;
        for (Row row : rows()) {
            row.scroll.scrollTo(0, 0);
            if (first == null) first = row.tiles().getChildAt(0);
        }
        landed = apps.tiles().getChildCount() > 0 || allApps.tiles().getChildCount() > 0;
        if (first == null) first = chips.get(0);
        first.requestFocus();
    }

    private void tick() {
        String mode = cfg.get(Config.CLOCK);
        boolean h24 = "24h".equals(mode) || "auto".equals(mode) && DateFormat.is24HourFormat(this);
        Date now = new Date();
        if (h24) {
            clock.setText(DateFormat.format("HH:mm", now));
        } else {
            SpannableString half = new SpannableString(" " + DateFormat.format("a", now));
            half.setSpan(new RelativeSizeSpan(0.36f), 0, half.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            clock.setText(DateFormat.format("h:mm", now));
            clock.append(half);
        }
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        greeting.setText(hour >= 5 && hour < 12 ? R.string.greet_morning : hour >= 12 && hour < 17
                ? R.string.greet_afternoon : hour >= 17 && hour < 22 ? R.string.greet_evening : R.string.greet_night);
        // Control Panel › Profile: any profile but the first is named, so a guest sees whose dock it is.
        String profile = Profiles.current(cfg);
        if (!Profiles.NAMES[0].equals(profile)) greeting.append(" · " + profile);
        Locale locale = Locale.getDefault();
        date.setText(DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), now));
        if (widget != null) {
            widget.tick(now, h24);
            refreshWeather();
        }
        if (meter.getVisibility() == View.VISIBLE) {
            meter.update((android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE));
        }
        // hourly and time-of-day rotations change while the screen stays open; a no-op otherwise
        background();
    }

    private void background() {
        String mode = cfg.get(Config.BACKGROUND);
        boolean image = "image".equals(mode) || "adaptive-tint".equals(mode);
        File file = image ? cfg.wallpaper() : null;
        tintWallpaper = "adaptive-tint".equals(mode) && file != null;
        if ("adaptive".equals(mode)) {
            if (!mode.equals(backgroundMode)) {
                stopColorAnimation();
                targetColor = 0;
                root.setBackgroundColor(FocusColor.FALLBACK);
                displayedColor = FocusColor.FALLBACK;
                tint.setBackgroundColor(Color.TRANSPARENT);
            }
            backgroundMode = mode;
            focusBackground(focusedItem());
        } else if ("adaptive-tint".equals(mode)) {
            root.setBackgroundColor(file == null ? cfg.background() : Color.BLACK);
            if (!mode.equals(backgroundMode) || file == null) {
                stopColorAnimation();
                targetColor = 0;
                tint.setBackgroundColor(Color.TRANSPARENT);
                displayedColor = Color.TRANSPARENT;
            }
            backgroundMode = mode;
            if (tintWallpaper) focusBackground(focusedItem());
        } else {
            stopColorAnimation();
            targetColor = 0;
            backgroundMode = mode;
            tint.setBackgroundColor(Color.TRANSPARENT);
            root.setBackgroundColor(cfg.background());
        }
        String key = file == null ? null : file.getPath() + ":" + file.lastModified();
        boolean same = (key == null ? wallKey == null : key.equals(wallKey))
                && !(key != null && wallReleased);
        wallKey = key;
        wallReleased = false;
        shade();
        if (same) return;
        int generation = ++wallGeneration;
        if (file == null) {
            wall.setImageDrawable(null);
            Glass.set(null);
            frostKey = null;
            wallLuminance = 0f;
            focusBackdrop(null);
            motion.reset();
            setTone(0f);
            return;
        }
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        boolean sameFrost = key.equals(frostKey) && Glass.frost() != null;
        if (sameFrost && wall.getDrawable() == null) wall.setImageBitmap(Glass.frost());
        io.execute(() -> {
            Bitmap b = decode(file, sw, sh);
            Glass.Frost frost = sameFrost ? null : Glass.prepare(b, sw, sh);
            ui.post(() -> {
                if (generation != wallGeneration || isDestroyed()) return;
                showWallpaper(b);
                if (!sameFrost) {
                    Glass.set(frost);
                    apps.scroll.invalidate(); // the dock's glass shows the new picture
                    frostKey = key;
                    wallLuminance = frost == null ? 0f : frost.luminance;
                }
                setTone(mixedLuminance());
                if (resumed && "on".equals(cfg.get(Config.MOTION))) motion.start();
                else if (!"on".equals(cfg.get(Config.MOTION))) motion.reset();
            });
        });
    }

    /** A new picture fades in over the old one instead of cutting to it. */
    private void showWallpaper(Bitmap b) {
        Drawable old = wall.getDrawable();
        if (b == null || old == null || !resumed) {
            wall.setImageBitmap(b);
            return;
        }
        TransitionDrawable fade = new TransitionDrawable(new Drawable[] {old, new BitmapDrawable(getResources(), b)});
        fade.setCrossFadeEnabled(true);
        wall.setImageDrawable(fade);
        // From the frost placeholder: a quick focus pull. From another picture: a slow fade.
        boolean placeholder = old instanceof BitmapDrawable && ((BitmapDrawable) old).getBitmap() == Glass.frost();
        int ms = placeholder ? 350 : 900;
        fade.startTransition(ms);
        // Keep only the new picture once the fade is done, so the old one can be freed.
        ui.postDelayed(() -> {
            if (wall.getDrawable() == fade) wall.setImageBitmap(b);
        }, ms + 50);
    }

    /**
     * The dim over a picture. With frosted glass it is a wash that deepens towards the bottom,
     * dark or light to match the ink, so the tiles stand out as in a printed poster; otherwise
     * dumbtv's even dim.
     */
    private void shade() {
        int dim = Integer.parseInt(cfg.get(Config.DIM));
        if (wallKey == null) {
            shade.setBackgroundColor(Color.TRANSPARENT);
            return;
        }
        if (!Glass.on(cfg)) {
            shade.setBackgroundColor(Color.argb(dim * 255 / 100, 0, 0, 0));
            return;
        }
        int a = dim * 255 / 100;
        int rgb = Glass.light() ? 0xFFFFFF : 0x000000;
        // At least as strong as the text needs over this picture (white text on snow, say).
        int need = Math.round(Tone.scrim(wallLuminance, Glass.light()) * 255);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {
            Math.max(a / 3, need) << 24 | rgb, Math.max(a * 2 / 3, need) << 24 | rgb,
            Math.min(255, Math.max(a + 70, need)) << 24 | rgb,
        });
        shade.setBackground(g);
    }

    /** Picks light or dark ink from the picture's brightness, or from Options › Text and glass. */
    private void setTone(float luminance) {
        String theme = cfg.get(Config.THEME);
        boolean was = Glass.light();
        // Light glass only over a picture: every solid background (black, graphite, midnight and
        // the adaptive colours) is dark, and dark text on it would vanish.
        boolean light = wallKey != null && ("light".equals(theme)
                || "auto".equals(theme) && Tone.light(luminance, was));
        if (light == was && Glass.on(cfg) == lastGlass) {
            shade(); // the picture may have changed under the same ink
            glassMoved();
            return;
        }
        Glass.setLight(light);
        lastGlass = Glass.on(cfg);
        shade();
        applyInk();
    }

    private boolean lastGlass;

    /** Clock, date, row titles and chips in the ink of {@link Glass#light}. */
    private void applyInk() {
        boolean light = Glass.on(cfg) && Glass.light();
        int text = light ? 0xFF16171A : Ui.TEXT;
        fadeText(clock, text);
        fadeText(date, light ? 0xB3000000 : Ui.MUTED);
        fadeText(greeting, light ? 0xE6000000 : 0xF2FFFFFF);
        greeting.setShadowLayer(dp(8), 0, dp(1), light ? 0x73FFFFFF : 0x8C000000);
        float r = dp(10);
        int halo = light ? 0x73FFFFFF : 0x8C000000;
        Dock.ink(callout, light);
        styleClock();
        clock.setShadowLayer(r, 0, dp(1), halo);
        date.setShadowLayer(r, 0, dp(1), halo);
        for (Row row : rows()) {
            fadeText(row.title, light ? 0x99000000 : Ui.FAINT);
            row.title.setShadowLayer(dp(6), 0, dp(1), halo);
        }
        int accent = cfg.accent();
        boolean icons = iconChips();
        int rest = light ? 0xD9000000 : 0xD9FFFFFF;
        int idle = light ? 0x59FFFFFF : 0x14FFFFFF;
        for (TextView c : chips) {
            Ui.focusStyle(c, accent, idle, dp(icons ? 21 : 18), rest);
            int[] art = (int[]) c.getTag();
            c.setCompoundDrawablesRelative(icons ? Ui.chipIcon(getDrawable(art[0]), getDrawable(art[1]),
                    accent, dp(22), rest) : null, null, null, null);
        }
        glassMoved();
    }

    /**
     * Options › Clock style › Glass: the digits are lit from above, bright at the top and fading
     * towards the bottom like frosted glass, with a soft glow under them. Plain is one colour.
     */
    private void styleClock() {
        if (clock == null) return;
        boolean glass = "glass".equals(cfg.get(Config.CLOCK_STYLE));
        boolean light = Glass.on(cfg) && Glass.light();
        int h = clock.getHeight();
        int chosen = ClockWidget.colorOf(cfg.get(Config.CLOCK_COLOR), cfg.accent());
        if (chosen != 0xFFFFFFFF && h > 0) {
            // N TV Design: Options › Clock colour, glowing a little darker toward the bottom.
            int bottom = glass ? (chosen & 0x00FFFFFF) | 0x99000000 : chosen;
            clock.getPaint().setShader(new android.graphics.LinearGradient(0, h * 0.15f, 0, h * 0.9f,
                    chosen, bottom, android.graphics.Shader.TileMode.CLAMP));
        } else if (!glass || h == 0) {
            clock.getPaint().setShader(null);
        } else {
            int top = light ? 0xF2202227 : 0xFFFFFFFF, bottom = light ? 0x99202227 : 0x8CFFFFFF;
            clock.getPaint().setShader(new android.graphics.LinearGradient(0, h * 0.15f, 0, h * 0.9f,
                    top, bottom, android.graphics.Shader.TileMode.CLAMP));
        }
        float glow = glass ? dp(16) : dp(10);
        clock.setShadowLayer(glow, 0, glass ? dp(3) : dp(1), light ? 0x80FFFFFF : glass ? 0x66000000 : 0x8C000000);
        clock.invalidate();
    }

    /** Changes a text colour over a third of a second instead of snapping (a backdrop fades too). */
    private void fadeText(TextView v, int to) {
        int from = v.getCurrentTextColor();
        if (from == to) return;
        Object running = v.getTag(R.id.ink_fade);
        if (running instanceof ValueAnimator) ((ValueAnimator) running).cancel();
        if (!resumed) {
            v.setTextColor(to);
            return;
        }
        ValueAnimator a = ValueAnimator.ofArgb(from, to);
        a.setDuration(320);
        a.addUpdateListener(x -> v.setTextColor((Integer) x.getAnimatedValue()));
        v.setTag(R.id.ink_fade, a);
        a.start();
    }

    /** The glass tiles show what is behind them: redraw after a scroll or a wallpaper move. */
    private void glassMoved() {
        if (dockFx != null && dockFx.active()) apps.scroll.invalidate(); // the dock's glass bar
        if (widget != null) widget.invalidate(); // the clock's glass
        if (!Glass.on(cfg)) return;
        View f = getCurrentFocus();
        int[] c = f instanceof Tile ? centerOf(f) : null;
        if (c != null) spot.follow(c[0], c[1]);
        for (Row row : rows()) {
            ViewGroup tiles = row.tiles();
            for (int i = 0; i < tiles.getChildCount(); i++) tiles.getChildAt(i).invalidate();
        }
    }

    /**
     * Options › Focus effect, with frosted glass: after a short pause on an app the background
     * takes it up (a wash of its colour, its art blurred, a glow or a spotlight on its tile) and
     * leaving the apps lets it go. The pause keeps a quick run along the row from flickering
     * through every colour.
     */
    private void focusBackdrop(Tile tile) {
        if (backJob != null) ui.removeCallbacks(backJob);
        String mode = effect();
        Tile target = "off".equals(mode) ? null : tile;
        Item item = target == null ? null : target.item;
        if (item == backItem && backJob == null && item == null) return;
        Runnable job = () -> {
            backJob = null;
            showBackdrop(target);
        };
        backJob = job;
        ui.postDelayed(job, target == null ? 120 : 260);
    }

    /** The Focus effect in force: "off" without glass or a picture to put it on. */
    private String effect() {
        if (!Glass.on(cfg) || wallKey == null) return "off";
        return cfg.get(Config.BACKDROP);
    }

    private void showBackdrop(Tile tile) {
        Item it = tile == null ? null : tile.item;
        String mode = effect();
        boolean wash = "fade".equals(mode) || "halo".equals(mode) || "blur".equals(mode);
        if (it != null && !mode.equals(it.backdropKind)) {
            Drawable art = it.banner != null ? it.banner : it.icon;
            if (art == null || it.backdropRequested) return;
            it.backdropRequested = true;
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            colorIo.execute(() -> {
                int color = it.backgroundColor != 0 ? it.backgroundColor : FocusColor.from(art);
                Glass.Frost f = "blur".equals(mode) ? Glass.backdropOf(art, sw, sh)
                        : wash ? Glass.fadeOf(Glass.vivid(color), sw, sh) : null;
                ui.post(() -> {
                    it.glow = Glass.vivid(color);
                    it.backdrop = f == null ? null : f.bitmap;
                    it.backdropLuminance = f == null ? -1f : f.luminance;
                    it.backdropKind = mode;
                    it.backdropRequested = false;
                    View now = getCurrentFocus();
                    if (resumed && now instanceof Tile && ((Tile) now).item == it) showBackdrop((Tile) now);
                });
            });
            return;
        }
        boolean moved = it != backItem;
        backItem = it;

        // Halo and spotlight: the light layer follows the tile.
        int[] c = centerOf(tile);
        if ("halo".equals(mode) || "spotlight".equals(mode)) {
            spot.aim("halo".equals(mode) ? Spot.HALO : Spot.SPOTLIGHT, it != null && c != null,
                    c == null ? 0 : c[0], c == null ? 0 : c[1], tile == null ? 0 : tile.getWidth(),
                    it == null ? 0 : it.glow);
        } else {
            spot.aim(Spot.HALO, false, 0, 0, 0, 0);
        }
        if (!moved) return;

        if (backAnim != null) backAnim.cancel();
        Bitmap shown = it == null || !wash ? null : it.backdrop;
        if (shown != null) {
            BitmapDrawable fresh = new BitmapDrawable(getResources(), shown);
            fresh.setFilterBitmap(true);
            Drawable old = back.getDrawable();
            if (old != null && back.getAlpha() > 0.05f) {
                TransitionDrawable t = new TransitionDrawable(new Drawable[] {old, fresh});
                t.setCrossFadeEnabled(true);
                back.setImageDrawable(t);
                t.startTransition(350);
            } else {
                back.setImageDrawable(fresh);
            }
        }
        float from = back.getAlpha(), to = shown == null ? 0f : backAlpha(mode) / 255f;
        backAnim = ValueAnimator.ofFloat(from, to);
        backAnim.setDuration(420);
        Bitmap glassArt = shown;
        backAnim.addUpdateListener(a -> {
            float v = (Float) a.getAnimatedValue();
            back.setAlpha(v);
            Glass.setBackdrop(glassArt != null ? glassArt : Glass.backdropShown(), Math.round(v * 255));
            glassMoved();
        });
        backAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (back.getAlpha() < 0.01f) {
                    back.setImageDrawable(null);
                    Glass.setBackdrop(null, 0);
                }
            }
        });
        backAnim.start();
        setTone(mixedLuminance());
    }

    /** How strongly the backdrop shows: the fade is already clear at the top, so it can be bold. */
    private static int backAlpha(String mode) {
        return "blur".equals(mode) ? 150 : 215;
    }

    /** The tile's center on screen, without its focus lift and zoom; null if it is not laid out. */
    private int[] centerOf(View v) {
        if (v == null || v.getWidth() == 0) return null;
        int[] at = new int[2];
        v.getLocationInWindow(at);
        // getLocationInWindow includes the zoom around the center and the lift; undo the lift.
        return new int[] {
            Math.round(at[0] + v.getWidth() * v.getScaleX() / 2f),
            Math.round(at[1] + v.getHeight() * v.getScaleY() / 2f - v.getTranslationY()),
        };
    }

    /** How bright the screen behind the text is, with the Focus effect showing. */
    private float mixedLuminance() {
        String mode = effect();
        Item it = backItem;
        if ("spotlight".equals(mode) && it != null) return wallLuminance * (1f - spot.dimming());
        if (it == null || it.backdrop == null || it.backdropLuminance < 0) return wallLuminance;
        float a = backAlpha(mode) / 255f;
        return wallLuminance * (1 - a) + it.backdropLuminance * a;
    }

    /**
     * Whether app tiles need the launcher icon as well as the banner. Only Afterglow draws both;
     * glass shows the banner, and falls back to the icon by itself when an app has none, so its
     * square icons (often 512 px, about 1 MB each) are not loaded for nothing.
     */
    /** The dock's last icon: the TV's inputs, in a frosted menu above it. */
    private View inputsButton(int size) {
        return dockButton(size, Glyph.INPUT, getString(R.string.row_inputs), this::showInputs);
    }

    private List<Item> dockMore = new ArrayList<>();

    /** How many apps the dock keeps before the ••• icon (Options › Apps in the dock). */
    private int dockKeep() {
        String v = cfg.get(Config.DOCK_APPS);
        return "all".equals(v) ? Integer.MAX_VALUE : Integer.parseInt(v);
    }

    private void showMore(View anchor) {
        if (dockMore.isEmpty()) return;
        Folder.show(this, getString(R.string.more_apps), dockMore, cfg, it -> launch(appIntent(it), it.id));
    }

    /** A glass icon at the end of the dock, for ••• (more apps) and Inputs. */
    private View dockButton(int size, int glyph, String name, View.OnClickListener click) {
        boolean light = Glass.on(cfg) && Glass.light();
        Glyph g = new Glyph(glyph, light ? 0xFF16171A : Ui.TEXT);
        ImageView b = new ImageView(this);
        b.setImageDrawable(g);
        int pad = size / 4;
        b.setPadding(pad, pad, pad, pad);
        android.graphics.drawable.GradientDrawable bg = Ui.round(light ? 0x8CFFFFFF : 0x3DFFFFFF, size * 0.22f);
        bg.setStroke(Math.max(1, dp(1)), light ? 0x26000000 : 0x40FFFFFF);
        b.setBackground(bg);
        b.setFocusable(true);
        b.setClickable(true);
        b.setContentDescription(name);
        b.setOnFocusChangeListener((v, has) -> {
            if (has) {
                focusBackdrop(null);
                dockFx.focus(v, name);
            }
        });
        b.setOnClickListener(click);
        return b;
    }

    private void showInputs(View anchor) {
        List<Item> shown = Catalog.visible(cfg, Catalog.INPUTS, inputs.all, null);
        if (shown.isEmpty()) return;
        String[] names = new String[shown.size()];
        for (int i = 0; i < names.length; i++) names[i] = Catalog.label(cfg, shown.get(i)).toString();
        Popup.show(this, anchor, getString(R.string.row_inputs), names, which -> openInput(shown.get(which)));
    }

    /** The launcher's own input screen stays in this task; Fire TV's live player gets its own. */
    private void startInput(Intent own) {
        if (own.getComponent() == null && !getPackageName().equals(own.getPackage())) launch(own, null);
        else startActivity(own);
    }

    private void openInput(Item it) {
        Intent own = Input.intent(this, cfg, it, Catalog.label(cfg, it));
        if (own != null) startInput(own);
        else launch(new Intent(it.intent), null);
    }

    private boolean wantsIcon() {
        return "afterglow".equals(cfg.get(Config.TILE_STYLE)) || dock();
    }

    /** Continue Watching, read on io; the row is rebuilt only when what it shows changed. */
    private void loadWatch() {
        if (!"on".equals(cfg.get(Config.WATCH))) {
            if (!watch.all.isEmpty()) {
                watch.all = new ArrayList<>();
                watchShown = "";
                render(watch);
            }
            return;
        }
        int posterWidth = Math.round(cardSize()[0] * 1.3f);
        io.execute(() -> {
            List<Item> list = WatchNext.load(this, posterWidth);
            StringBuilder sig = new StringBuilder();
            for (Item it : list) sig.append(it.id).append(':').append(Math.round(it.progress * 100)).append(';');
            ui.post(() -> {
                if (isDestroyed() || sig.toString().equals(watchShown)) return;
                watchShown = sig.toString();
                watch.all = list;
                render(watch);
            });
        });
    }

    private static Bitmap decode(File f, int w, int h) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (o.outWidth / (o.inSampleSize * 2) >= w && o.outHeight / (o.inSampleSize * 2) >= h) {
            o.inSampleSize *= 2;
        }
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /**
     * Fire OS answers the generic settings action with a stub that reopens Amazon's home, which
     * Guard then replaces with ours. The TV settings entry point opens the real settings screen,
     * except on Fire OS 6, where that page draws off the top of the screen: see FireSettings.
     */
    private void openSettings() {
        Intent tvSettings = new Intent(Intent.ACTION_MAIN)
                .addCategory("android.intent.category.LEANBACK_SETTINGS");
        if (FireSettings.applies(getPackageManager(), tvSettings)) {
            settingsList();
            return;
        }
        boolean found = tvSettings.resolveActivity(getPackageManager()) != null;
        launch(found ? tvSettings : new Intent(Settings.ACTION_SETTINGS), null);
    }

    private void settingsList() {
        List<Item> sections = FireSettings.sections(this);
        CharSequence[] labels = new CharSequence[sections.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = sections.get(i).label;
        new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle(R.string.settings)
                .setItems(labels, (d, which) -> {
                    Item s = sections.get(which);
                    if (Guard.AMAZON.equals(s.id)) Guard.pause();
                    launch(new Intent(s.intent), null);
                })
                .show();
    }

    /**
     * On Fire OS 8, and on a Fire TV Cube on Fire OS 7, the Appstore's launcher entry opens
     * Amazon's home with its apps grid, which Guard then replaces with ours, so the tile seemed
     * to do nothing (#133). Its store screen is opened instead; where the entry works, it shows
     * that same screen.
     */
    private Intent appIntent(Item it) {
        if (APPSTORE.equals(it.id)) {
            Intent store = new Intent(Intent.ACTION_MAIN)
                    .setClassName(APPSTORE, APPSTORE + ".ade.ADEHomeActivity");
            if (store.resolveActivity(getPackageManager()) != null) return store;
        }
        return new Intent(it.intent);
    }

    private void open(Tile t) {
        if (Catalog.WATCH.equals(t.kind)) {
            launch(new Intent(t.item.intent), t.item.app);
            return;
        }
        if (Catalog.isApp(t.kind)) {
            launch(appIntent(t.item), t.item.id);
            return;
        }
        Intent own = Input.intent(this, cfg, t.item, Catalog.label(cfg, t.item));
        if (own != null && !getPackageName().equals(own.getPackage())
                && own.getComponent() == null) {
            launch(own, null); // Fire TV's live player: its own task, as an app opens
            return;
        }
        // The built-in screen goes on top of this one in the same task, so BACK returns here and
        // the HOME takeover's singleTask relaunch clears it. NEW_TASK | RESET_TASK_IF_NEEDED on an
        // activity of the task that is already in front only brings that task forward and starts
        // nothing (ActivityStarter.complyActivityFlags), so it is started plainly.
        if (own != null) startActivity(own);
        else launch(new Intent(t.item.intent), null);
    }

    private void launch(Intent i, String pkg) {
        if (Guard.AMAZON.equals(pkg)) Guard.pause();
        try {
            // No transition: on a warm start of an app with a trampoline activity, such as
            // Prime Video, the animation showed home again between the two (#169).
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                    ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
            if (pkg != null) {
                Recent.opened(this, pkg);
                // Survives Android closing this launcher while the app plays: see landOnLast.
                getSharedPreferences(LAST, MODE_PRIVATE).edit().putString(LAST, pkg).apply();
            }
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.could_not_open, Toast.LENGTH_SHORT).show();
        }
    }

    private void menu(Tile t) {
        if (locked() || Catalog.WATCH.equals(t.kind)) return;
        if (Catalog.ALL_APPS.equals(t.kind)) {
            boolean pinned = Catalog.shown(cfg, Catalog.APPS, t.item);
            Popup.show(this, t, Catalog.label(cfg, t.item),
                    new String[] {getString(pinned ? R.string.tile_unpin : R.string.tile_pin),
                            getString(R.string.tile_rename), getString(R.string.tile_app_info)}, which -> {
                        if (which == 0) {
                            Catalog.setShown(cfg, Catalog.APPS, t.item, !pinned);
                            render(apps);
                            render(allApps);
                        } else if (which == 1) {
                            rename(t);
                        } else {
                            appInfo(t);
                        }
                    });
            return;
        }
        boolean app = Catalog.APPS.equals(t.kind);
        boolean pinning = app && "on".equals(cfg.get(Config.ALL_APPS));
        // Icon picks from the chosen pack, so it is only offered while that pack is installed.
        boolean icon = app && iconPacks.containsKey(cfg.get(IconPack.KEY, IconPack.OFF));
        List<Integer> menu = new ArrayList<>();
        menu.add(R.string.tile_move);
        menu.add(R.string.tile_rename);
        if (icon) menu.add(R.string.tile_icon);
        menu.add(pinning ? R.string.tile_unpin : R.string.tile_hide);
        if (app) menu.add(R.string.tile_app_info);
        if (app && removable(t.item.id)) menu.add(R.string.tile_uninstall);
        String[] actions = new String[menu.size()];
        for (int i = 0; i < actions.length; i++) actions[i] = getString(menu.get(i));
        Popup.show(this, t, Catalog.label(cfg, t.item), actions, which -> {
                    switch (menu.get(which)) {
                        case R.string.tile_move:
                            if (t.getParent() == null) break;
                            if (app && recentFor(t.kind) != null) {
                                Toast.makeText(this, R.string.move_needs_order, Toast.LENGTH_LONG).show();
                                break;
                            }
                            moving = t;
                            t.setMoving(true);
                            break;
                        case R.string.tile_rename:
                            rename(t);
                            break;
                        case R.string.tile_icon:
                            startActivity(new Intent(this, IconPicker.class)
                                    .putExtra(IconPicker.APP, t.item.id)
                                    .putExtra(IconPicker.LABEL, Catalog.label(cfg, t.item).toString()));
                            break;
                        case R.string.tile_hide:
                        case R.string.tile_unpin:
                            Catalog.setShown(cfg, t.kind, t.item, false);
                            render(app ? apps : inputs);
                            Toast.makeText(this, pinning ? R.string.unpinned_toast : R.string.hidden_toast,
                                    Toast.LENGTH_SHORT).show();
                            break;
                        case R.string.tile_uninstall:
                            // Android's own confirmation screen asks before anything is removed.
                            launch(new Intent(Intent.ACTION_DELETE, Uri.fromParts("package", t.item.id, null)), null);
                            break;
                        default:
                            appInfo(t);
                    }
                });
    }

    /** Apps you installed can be uninstalled from the menu; the TV's own apps cannot. */
    private boolean removable(String pkg) {
        try {
            return (getPackageManager().getApplicationInfo(pkg, 0).flags
                    & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 && !pkg.equals(getPackageName());
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void appInfo(Tile t) {
        launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", t.item.id, null)), null);
    }

    private void rename(Tile t) {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setText(Catalog.label(cfg, t.item));
        field.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(field);
        String key = "name." + t.item.id;
        AlertDialog d = new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle(R.string.rename_title)
                .setView(box)
                .setPositiveButton(R.string.save, (dialog, w) -> {
                    String name = field.getText().toString().trim();
                    cfg.set(key, name.equals(t.item.label.toString()) ? null : name);
                    apply();
                })
                .setNeutralButton(R.string.original, (dialog, w) -> {
                    cfg.set(key, null);
                    apply();
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    private void shift(int by) {
        ViewGroup strip = (ViewGroup) moving.getParent();
        int from = strip.indexOfChild(moving), to = from + by;
        // Only among the tiles: the dock's Inputs icon stays last, and is not a tile.
        if (to < 0 || to >= tileCount(strip)) return;
        ViewGroup.LayoutParams lp = moving.getLayoutParams();
        strip.removeViewAt(from);
        strip.addView(moving, to, lp);
        moving.requestFocus();
    }

    private void stopMoving() {
        Tile t = moving;
        moving = null;
        t.setMoving(false);
        ViewGroup strip = (ViewGroup) t.getParent();
        if (strip == null) return;
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < strip.getChildCount(); i++) {
            View v = strip.getChildAt(i);
            if (v instanceof Tile) ids.add(((Tile) v).item.id);
        }
        Catalog.saveOrder(cfg, t.kind, ids);
        applied = cfg.version();
    }

    /** How many of the row's children are tiles (the dock adds its Inputs icon after them). */
    private static int tileCount(ViewGroup strip) {
        int n = 0;
        for (int i = 0; i < strip.getChildCount(); i++) if (strip.getChildAt(i) instanceof Tile) n++;
        return n;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
