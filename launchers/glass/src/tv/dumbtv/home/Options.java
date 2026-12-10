package tv.dumbtv.home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Home settings, in the style of tvOS: categories on the left, frosted cards on the right over
 * the blurred wallpaper. A choice with a few looks is a list of cards with a check mark; any
 * other is one card that left/right or OK steps through. Every change is saved at once.
 */
public final class Options extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int INK = 0xFF16171A, PAPER = 0xF2FFFFFF;

    private final List<Runnable> refreshers = new ArrayList<>();
    private final List<View> categories = new ArrayList<>();
    private Config cfg;
    private LinearLayout content;
    private ScrollView pane;
    private TextView heading;
    private int current = -1;
    private Config.Choice iconPacks;

    private interface Page {
        void build();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        cfg = Config.get(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0C0C0E);
        if (Glass.frost() != null) {
            ImageView blur = new ImageView(this);
            blur.setScaleType(ImageView.ScaleType.CENTER_CROP);
            blur.setImageBitmap(Glass.frost());
            root.addView(blur, new FrameLayout.LayoutParams(MATCH, MATCH));
        }
        View dim = new View(this);
        dim.setBackgroundColor(0xD90E1013);
        root.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout panes = new LinearLayout(this);
        panes.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(panes, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(dp(48), dp(44), dp(20), dp(24));
        TextView title = Ui.text(this, 28, Ui.TEXT, Ui.MEDIUM);
        title.setText(R.string.options_title);
        title.setPadding(dp(14), 0, 0, dp(22));
        left.addView(title);
        panes.addView(left, new LinearLayout.LayoutParams(dp(330), MATCH));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(20), dp(44), dp(56), dp(20));
        heading = Ui.text(this, 22, Ui.TEXT, Ui.MEDIUM);
        heading.setPadding(dp(4), 0, 0, dp(14));
        right.addView(heading);
        pane = new ScrollView(this);
        pane.setFocusable(false);
        pane.setVerticalScrollBarEnabled(false);
        pane.setClipToPadding(false);
        pane.setPadding(0, dp(4), 0, dp(16));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        pane.addView(content, new FrameLayout.LayoutParams(MATCH, WRAP));
        right.addView(pane, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        TextView hint = Ui.text(this, 13, Ui.MUTED, Ui.MEDIUM);
        hint.setText(R.string.options_hint);
        hint.setPadding(dp(14), dp(8), dp(14), dp(8));
        hint.setBackground(Ui.round(0x1AFFFFFF, dp(16)));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        hlp.topMargin = dp(10);
        right.addView(hint, hlp);
        panes.addView(right, new LinearLayout.LayoutParams(0, MATCH, 1f));

        category(left, Glyph.APPEARANCE, R.string.cat_appearance, this::appearance);
        category(left, Glyph.EFFECT, R.string.cat_effect, this::effect);
        category(left, Glyph.WALLPAPER, R.string.cat_wallpaper, this::wallpaper);
        category(left, Glyph.ROWS, R.string.cat_rows, this::rows);
        category(left, Glyph.CLOCK, R.string.cat_clock, this::clock);
        category(left, Glyph.ADVANCED, R.string.cat_advanced, this::advanced);
        category(left, Glyph.ABOUT, R.string.cat_about, this::about);

        setContentView(root);
        // Finding the packs opens every theme app's resources: keep it off the UI thread.
        new Thread(() -> {
            Config.Choice packs = IconPack.choice(IconPack.installed(getPackageManager()),
                    getString(R.string.icon_pack_off), getString(R.string.icon_pack_none));
            runOnUiThread(() -> {
                iconPacks = packs;
                if (current == 5 && !isDestroyed()) show(5, false);
            });
        }, "icon-packs").start();
        categories.get(0).requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        cfg.refresh();
        refresh();
    }

    /** Back from the cards returns to their category; from the categories it closes. */
    @Override
    public void onBackPressed() {
        View f = getCurrentFocus();
        if (f != null && !categories.contains(f) && current >= 0) {
            categories.get(current).requestFocus();
            return;
        }
        super.onBackPressed();
    }

    private void refresh() {
        for (Runnable r : refreshers) r.run();
    }

    // ---------------------------------------------------------------- categories

    private void category(LinearLayout parent, int glyph, int name, Page page) {
        int index = categories.size();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setPadding(dp(10), dp(9), dp(14), dp(9));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, Ui.round(PAPER, dp(14)));
        bg.addState(new int[] {android.R.attr.state_selected}, Ui.round(0x26FFFFFF, dp(14)));
        bg.addState(new int[0], Ui.round(0x00000000, dp(14)));
        row.setBackground(bg);
        Glyph g = new Glyph(glyph, Ui.TEXT);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(g);
        icon.setPadding(dp(5), dp(5), dp(5), dp(5));
        icon.setBackground(Ui.round(0x1FFFFFFF, dp(8)));
        row.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView label = Ui.text(this, 17, Ui.TEXT, Ui.MEDIUM);
        label.setText(name);
        label.setDuplicateParentStateEnabled(true);
        label.setTextColor(inked(Ui.TEXT));
        label.setPadding(dp(14), 0, 0, 0);
        row.addView(label);
        row.setOnFocusChangeListener((v, has) -> {
            g.setColor(has ? INK : Ui.TEXT);
            if (has) show(index, false);
        });
        row.setOnClickListener(v -> show(index, true));
        row.setOnKeyListener((v, code, e) -> {
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && e.getAction() == KeyEvent.ACTION_DOWN) {
                show(index, true);
                return true;
            }
            return false;
        });
        row.setTag(page);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(4);
        parent.addView(row, lp);
        categories.add(row);
    }

    /** Builds the cards of category {@code index}; {@code enter} also moves the focus into them. */
    private void show(int index, boolean enter) {
        if (index != current) {
            current = index;
            for (int i = 0; i < categories.size(); i++) categories.get(i).setSelected(i == index);
            refreshers.clear();
            content.removeAllViews();
            View row = categories.get(index);
            heading.setText(((TextView) ((ViewGroup) row).getChildAt(1)).getText());
            ((Page) row.getTag()).build();
            pinEnds();
            pane.scrollTo(0, 0);
            refresh();
        }
        if (enter && content.getChildCount() > 0) {
            for (int i = 0; i < content.getChildCount(); i++) {
                View v = content.getChildAt(i);
                if (v.isFocusable()) {
                    v.requestFocus();
                    break;
                }
            }
        }
    }

    /** Down on the last card and Up on the first stay put, instead of jumping to a category. */
    private void pinEnds() {
        View first = null, last = null;
        for (int i = 0; i < content.getChildCount(); i++) {
            View v = content.getChildAt(i);
            if (!v.isFocusable()) continue;
            if (first == null) first = v;
            last = v;
        }
        if (first == null) return;
        for (View v : new View[] {first, last}) {
            if (v.getId() == View.NO_ID) v.setId(View.generateViewId());
        }
        first.setNextFocusUpId(first.getId());
        last.setNextFocusDownId(last.getId());
    }

    // ---------------------------------------------------------------- pages

    private void appearance() {
        list(Config.LAYOUT, R.array.desc_layout);
        dockStyle();
        dockSize();
        glassBlur();
        step(Config.DOCK_APPS, R.string.desc_dock_apps);
        list(Config.TILE_STYLE, R.array.desc_tile_style);
        list(Config.THEME, R.array.desc_theme);
        step(Config.ACCENT, 0);
        step(Config.TILES, 0);
        step(Config.LABELS, 0);
        step(Config.CHIPS, 0);
        step(Config.POSITION, R.string.desc_position);
    }

    private void effect() {
        list(Config.BACKDROP, R.array.desc_backdrop);
        section(R.string.sec_motion);
        step(Config.MOTION, R.string.desc_motion);
    }

    private void wallpaper() {
        list(Config.BACKGROUND, 0);
        section(R.string.sec_picture);
        step(Config.DIM, 0);
        step(Config.ROTATE, 0);
        action(getString(R.string.next_wallpaper), 0, () -> {
            cfg.nextWallpaper();
            refresh();
        });
    }

    private void rows() {
        section(R.string.sec_rows);
        step(Config.WATCH, R.string.desc_watch);
        step(Config.INPUTS, 0);
        step(Config.SWITCH, 0);
        step(Config.ALL_APPS, 0);
        step(Config.ORDER, 0);
        step(Config.LIBRARY, 0);
        section(R.string.sec_choose);
        action(getString(R.string.arrange_apps), R.string.desc_arrange_apps,
                () -> startActivity(new Intent(this, Arrange.class)));
        action(getString(R.string.apps_on_home), 0, () -> pick(Catalog.APPS));
        action(getString(R.string.inputs_on_home), 0, () -> pick(Catalog.INPUTS));
    }

    /** N TV Design: Clock & weather. The look, colour, position and size, the weather, then the clock. */
    private void clock() {
        list(Config.CLOCK_WIDGET, R.array.desc_clock_widget);
        colours();
        step(Config.CLOCK_POS, R.string.desc_clock_pos);
        step(Config.CLOCK_SIZE, 0);
        section(R.string.sec_weather);
        step(Config.WEATHER, R.string.desc_weather);
        step(Config.WEATHER_CITY, 0);
        step(Config.WEATHER_UNIT, 0);
        section(R.string.sec_clock);
        step(Config.CLOCK, 0);
        step(Config.CLOCK_STYLE, R.string.desc_clock_style);
        step(Config.GREETING, R.string.desc_greeting);
        step(Config.MEMORY, 0);
    }

    /**
     * N TV Design: Options › Clock colour. Round swatches in rows; the focused one grows with a white
     * ring, the chosen one has a tick, and the line above names the colour. Saved on OK.
     */
    private void colours() {
        TextView name = Ui.text(this, 12, Ui.FAINT, Ui.MEDIUM);
        name.setLetterSpacing(0.12f);
        name.setPadding(dp(18), dp(18), 0, dp(8));
        content.addView(name);
        Runnable label = () -> name.setText((getString(R.string.clock_colour) + " · "
                + Text.name(this, Config.CLOCK_COLOR, cfg.get(Config.CLOCK_COLOR))).toUpperCase(java.util.Locale.ROOT));
        refreshers.add(label);
        int perRow = 9;
        LinearLayout row = null;
        for (int i = 0; i < ClockWidget.COLOR_KEYS.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setPadding(dp(14), dp(2), 0, dp(8));
                content.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            String key = ClockWidget.COLOR_KEYS[i];
            int c = ClockWidget.colorOf(key, cfg.accent());
            ImageView sw = new ImageView(this);
            sw.setFocusable(true);
            sw.setClickable(true);
            int pad = dp(11);
            sw.setPadding(pad, pad, pad, pad);
            StateListDrawable bg = new StateListDrawable();
            android.graphics.drawable.GradientDrawable on = new android.graphics.drawable.GradientDrawable();
            on.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            on.setColor(c);
            on.setStroke(dp(3), 0xFFFFFFFF);
            android.graphics.drawable.GradientDrawable off = new android.graphics.drawable.GradientDrawable();
            off.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            off.setColor(c);
            off.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
            bg.addState(new int[] {android.R.attr.state_focused}, on);
            bg.addState(new int[0], off);
            sw.setBackground(bg);
            int lum = (((c >> 16) & 0xFF) * 3 + ((c >> 8) & 0xFF) * 6 + (c & 0xFF)) / 10;
            sw.setImageDrawable(new Glyph(Glyph.CHECK, lum > 150 ? INK : 0xFFFFFFFF));
            sw.setContentDescription(ClockWidget.COLOR_NAMES[i]);
            sw.setOnClickListener(v -> {
                cfg.set(Config.CLOCK_COLOR.key, key);
                refresh();
            });
            sw.setOnFocusChangeListener((v, has) -> {
                v.animate().scaleX(has ? 1.18f : 1f).scaleY(has ? 1.18f : 1f).setDuration(120).start();
                if (has) name.setText((getString(R.string.clock_colour) + " · "
                        + ClockWidget.COLOR_NAMES[ClockWidget.colorIndex(key)]).toUpperCase(java.util.Locale.ROOT));
                else label.run();
            });
            refreshers.add(() -> sw.setImageAlpha(key.equals(cfg.get(Config.CLOCK_COLOR)) ? 255 : 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
            lp.rightMargin = dp(12);
            row.addView(sw, lp);
        }
    }

    /**
     * N TV Design: Options › Dock size. A slider from the smallest icons (48 dp) to the largest
     * (96 dp), with a picture of the dock at that size. Saved at once.
     */
    private void dockSize() {
        LinearLayout card = card();
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.NO_GRAVITY);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setDuplicateParentStateEnabled(true);
        top.addView(twoLines(Text.title(this, Config.DOCK_SIZE), getString(R.string.desc_dock_size)),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView value = Ui.text(this, 16, Ui.MUTED, Ui.MEDIUM);
        value.setDuplicateParentStateEnabled(true);
        value.setTextColor(inked(Ui.MUTED));
        top.addView(value);
        card.addView(top);
        Slider slider = new Slider(this);
        slider.setSteps(6);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(MATCH, dp(26));
        sl.topMargin = dp(10);
        card.addView(slider, sl);
        DockPreview preview = new DockPreview(!"straight".equals(cfg.get(Config.DOCK_STYLE)),
                getResources().getDisplayMetrics().density);
        ImageView picture = new ImageView(this);
        picture.setImageDrawable(preview);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(MATCH, dp(96));
        pl.topMargin = dp(8);
        card.addView(picture, pl);
        card.setOnClickListener(v -> stepSize(1, true));
        card.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) return stepSize(-1, false);
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return stepSize(1, false);
            return false;
        });
        card.setOnFocusChangeListener((v, has) -> slider.setFocusedLook(has));
        refreshers.add(() -> {
            int level = sizeLevel();
            value.setText(Text.name(this, Config.DOCK_SIZE, Integer.toString(level)) + " · " + (40 + 8 * level) + " dp");
            slider.setLevel(level - 1);
            preview.setCurved(!"straight".equals(cfg.get(Config.DOCK_STYLE)));
            preview.setIconScale(0.62f + 0.095f * level);
        });
        content.addView(card);
    }

    private int sizeLevel() {
        try {
            return Math.max(1, Math.min(7, Integer.parseInt(cfg.get(Config.DOCK_SIZE))));
        } catch (NumberFormatException e) {
            return 3;
        }
    }

    private boolean stepSize(int by, boolean wrap) {
        int next = sizeLevel() + by;
        if (wrap && next > 7) next = 1;
        next = Math.max(1, Math.min(7, next));
        cfg.set(Config.DOCK_SIZE.key, Integer.toString(next));
        refresh();
        return true;
    }

    private void advanced() {
        section(R.string.sec_remote);
        step(Config.RECENT_KEY, R.string.desc_recent_key);
        action(getString(R.string.recent_key_set), R.string.desc_recent_key_set,
                () -> startActivity(new Intent(this, KeyLearn.class)));
        section(R.string.sec_family);
        step(Config.LOCK, 0);
        section(R.string.sec_icons);
        if (iconPacks != null) step(iconPacks, 0);
        section(R.string.sec_maintenance);
        action(getString(R.string.reset_layout), 0, this::reset);
        action(getString(R.string.export_settings), 0, this::export);
        action(getString(R.string.open_amazon_home), 0, () -> {
            Guard.amazon(this);
            finish();
        });
    }

    private void about() {
        TextView about = Ui.text(this, 14, Ui.MUTED, Ui.MEDIUM);
        about.setLineSpacing(0, 1.45f);
        about.setPadding(dp(18), dp(16), dp(18), dp(16));
        about.setBackground(Ui.round(0x1AFFFFFF, dp(14)));
        about.setFocusable(true);
        about.setText(getString(R.string.about, cfg.dir + "/" + Config.FILE, Config.WALLPAPERS,
                "/sdcard/Android/media/" + getPackageName() + "/", Library.FILE, Library.DIR));
        content.addView(about, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    // ---------------------------------------------------------------- cards

    private void section(int name) {
        TextView v = Ui.text(this, 12, Ui.FAINT, Ui.MEDIUM);
        v.setText(getString(name).toUpperCase(java.util.Locale.ROOT));
        v.setLetterSpacing(0.12f);
        v.setPadding(dp(18), content.getChildCount() == 0 ? 0 : dp(18), 0, dp(8));
        content.addView(v);
    }

    /**
     * N TV Design: Options › Dock style. Two cards side by side, each with a picture of its dock
     * (an arc, or a straight bar, both with five icons) and a tick on the chosen one. Saved at
     * once; the home screen shows it as soon as you go back, with no restart.
     */
    private void dockStyle() {
        section(R.string.sec_dock_style);
        LinearLayout pair = new LinearLayout(this);
        pair.setOrientation(LinearLayout.HORIZONTAL);
        float unit = getResources().getDisplayMetrics().density;
        String[] styles = {"curved", "straight"};
        for (int i = 0; i < styles.length; i++) {
            String style = styles[i];
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(dp(10), dp(10), dp(10), dp(10));
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[] {android.R.attr.state_focused}, Ui.round(PAPER, dp(16)));
            bg.addState(new int[0], Ui.round(0x1FFFFFFF, dp(16)));
            card.setBackground(bg);
            ImageView picture = new ImageView(this);
            picture.setImageDrawable(new DockPreview("curved".equals(style), unit));
            card.addView(picture, new LinearLayout.LayoutParams(MATCH, dp(92)));
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setDuplicateParentStateEnabled(true);
            line.setPadding(dp(4), dp(10), dp(2), dp(2));
            TextView label = Ui.text(this, 16, Ui.TEXT, Ui.MEDIUM);
            label.setText(Text.name(this, Config.DOCK_STYLE, style));
            label.setDuplicateParentStateEnabled(true);
            label.setTextColor(inked(Ui.TEXT));
            line.addView(label, new LinearLayout.LayoutParams(0, WRAP, 1f));
            Glyph tick = new Glyph(Glyph.CHECK, Ui.TEXT);
            ImageView mark = new ImageView(this);
            mark.setImageDrawable(tick);
            line.addView(mark, new LinearLayout.LayoutParams(dp(20), dp(20)));
            card.addView(line);
            card.setOnClickListener(v -> {
                cfg.set(Config.DOCK_STYLE.key, style);
                refresh();
            });
            card.setOnFocusChangeListener((v, has) -> tick.setColor(has ? INK : Ui.TEXT));
            refreshers.add(() -> mark.setVisibility(style.equals(cfg.get(Config.DOCK_STYLE)) ? View.VISIBLE : View.INVISIBLE));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            pair.addView(card, lp);
        }
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp.bottomMargin = dp(6);
        content.addView(pair, plp);
    }

    /**
     * N TV Design: Options › Glass blur. A slider (left and right, or OK to step up) for how much
     * the dock's glass blurs the wallpaper, with a live picture of the dock over the real
     * wallpaper at that blur. Only the dock's glass changes; saved at once.
     */
    private void glassBlur() {
        LinearLayout card = card();
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.NO_GRAVITY);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setDuplicateParentStateEnabled(true);
        top.addView(twoLines(Text.title(this, Config.DOCK_BLUR), getString(R.string.desc_glass_blur)),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView value = Ui.text(this, 16, Ui.MUTED, Ui.MEDIUM);
        value.setDuplicateParentStateEnabled(true);
        value.setTextColor(inked(Ui.MUTED));
        top.addView(value);
        card.addView(top);
        Slider slider = new Slider(this);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(MATCH, dp(26));
        sl.topMargin = dp(10);
        card.addView(slider, sl);
        DockPreview preview = new DockPreview(!"straight".equals(cfg.get(Config.DOCK_STYLE)),
                getResources().getDisplayMetrics().density);
        ImageView picture = new ImageView(this);
        picture.setImageDrawable(preview);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(MATCH, dp(96));
        pl.topMargin = dp(8);
        card.addView(picture, pl);
        card.setOnClickListener(v -> stepBlur(1, true));
        card.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) return stepBlur(-1, false);
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return stepBlur(1, false);
            return false;
        });
        card.setOnFocusChangeListener((v, has) -> slider.setFocusedLook(has));
        refreshers.add(() -> {
            int level = blurLevel();
            value.setText(Text.name(this, Config.DOCK_BLUR, Integer.toString(level)));
            slider.setLevel(level);
            preview.setCurved(!"straight".equals(cfg.get(Config.DOCK_STYLE)));
            preview.setBlur(level);
        });
        content.addView(card);
    }

    private int blurLevel() {
        try {
            return Math.max(0, Math.min(10, Integer.parseInt(cfg.get(Config.DOCK_BLUR))));
        } catch (NumberFormatException e) {
            return 5;
        }
    }

    /** One step of Glass blur; OK wraps from 100% back to 0%, left and right stop at the ends. */
    private boolean stepBlur(int by, boolean wrap) {
        int next = blurLevel() + by;
        if (wrap && next > 10) next = 0;
        next = Math.max(0, Math.min(10, next));
        cfg.set(Config.DOCK_BLUR.key, Integer.toString(next));
        refresh();
        return true;
    }

    /** The Glass blur slider: a rounded track, a blue to violet fill and a white knob. */
    private static final class Slider extends View {
        private final android.graphics.Paint track = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint knob = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private int level, steps = 10;
        private boolean lit;

        Slider(Context c) {
            super(c);
            knob.setColor(0xFFFFFFFF);
        }

        void setSteps(int n) {
            steps = Math.max(1, n);
            invalidate();
        }

        void setLevel(int l) {
            level = l;
            invalidate();
        }

        void setFocusedLook(boolean on) {
            lit = on;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float h = getHeight(), w = getWidth(), bar = h * 0.28f, k = h * 0.42f;
            float left = k, right = w - k, cy = h / 2f;
            track.setColor(lit ? 0x33000000 : 0x33FFFFFF);
            r.set(left, cy - bar / 2, right, cy + bar / 2);
            c.drawRoundRect(r, bar / 2, bar / 2, track);
            float x = left + (right - left) * level / (float) steps;
            fill.setShader(new android.graphics.LinearGradient(left, 0, Math.max(left + 1, x), 0,
                    0xFF3D7BFF, 0xFF8A5CFF, android.graphics.Shader.TileMode.CLAMP));
            r.set(left, cy - bar / 2, Math.max(left + bar, x), cy + bar / 2);
            c.drawRoundRect(r, bar / 2, bar / 2, fill);
            for (int i = 0; i <= steps; i++) {
                float tx = left + (right - left) * i / (float) steps;
                track.setColor(lit ? 0x40000000 : 0x40FFFFFF);
                c.drawCircle(tx, cy + bar * 1.6f, bar * 0.18f, track);
            }
            knob.setShadowLayer(0, 0, 0, 0);
            fill.setShader(null);
            fill.setColor(0x553D7BFF);
            c.drawCircle(x, cy, k, fill);
            c.drawCircle(x, cy, k * 0.72f, knob);
        }
    }

    /** One card per value, the chosen one ticked: for choices that pick a look. */
    private void list(Config.Choice c, int descriptions) {
        if (descriptions != 0 || content.getChildCount() == 0) {
            TextView name = Ui.text(this, 12, Ui.FAINT, Ui.MEDIUM);
            name.setText(Text.title(this, c).toUpperCase(java.util.Locale.ROOT));
            name.setLetterSpacing(0.12f);
            name.setPadding(dp(18), content.getChildCount() == 0 ? 0 : dp(14), 0, dp(8));
            content.addView(name);
        }
        String[] about = descriptions == 0 ? null : getResources().getStringArray(descriptions);
        for (int i = 0; i < c.values.length; i++) {
            String value = c.values[i];
            LinearLayout card = card();
            LinearLayout words = twoLines(Text.name(this, c, value),
                    about != null && i < about.length ? about[i] : null);
            card.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1f));
            Glyph tick = new Glyph(Glyph.CHECK, Ui.TEXT);
            ImageView mark = new ImageView(this);
            mark.setImageDrawable(tick);
            card.addView(mark, new LinearLayout.LayoutParams(dp(22), dp(22)));
            card.setOnClickListener(v -> {
                cfg.set(c.key, value);
                refresh();
            });
            card.setOnFocusChangeListener((v, has) -> tick.setColor(has ? INK : Ui.TEXT));
            refreshers.add(() -> mark.setVisibility(value.equals(cfg.get(c)) ? View.VISIBLE : View.INVISIBLE));
            content.addView(card);
        }
    }

    /** One card whose value left/right or OK steps through. */
    private void step(Config.Choice c, int description) {
        LinearLayout card = card();
        LinearLayout words = twoLines(Text.title(this, c), description == 0 ? null : getString(description));
        card.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView value = Ui.text(this, 16, Ui.MUTED, Ui.MEDIUM);
        value.setGravity(Gravity.END);
        value.setDuplicateParentStateEnabled(true);
        card.addView(value, new LinearLayout.LayoutParams(WRAP, WRAP));
        card.setOnClickListener(v -> cycle(c, 1));
        card.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) return cycle(c, -1);
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return cycle(c, 1);
            return false;
        });
        Runnable show = () -> {
            boolean focused = card.isFocused();
            String text = Text.name(this, c, cfg.get(c));
            if (c == Config.ACCENT) {
                SpannableString s = new SpannableString("●  " + text);
                s.setSpan(new ForegroundColorSpan(cfg.accent()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                value.setText(focused ? "‹  " : "");
                value.append(s);
                if (focused) value.append("  ›");
            } else {
                value.setText(focused ? "‹  " + text + "  ›" : text);
            }
            value.setTextColor(focused ? INK : Ui.MUTED);
            boolean off = (c == Config.DIM || c == Config.ROTATE)
                    && !"image".equals(cfg.get(Config.BACKGROUND))
                    && !"adaptive-tint".equals(cfg.get(Config.BACKGROUND))
                    || c == Config.SWITCH && "off".equals(cfg.get(Config.INPUTS))
                    || c == Config.ALL_APPS && "on".equals(cfg.get(Config.LOCK));
            card.setAlpha(off ? 0.45f : 1f);
        };
        card.setOnFocusChangeListener((v, has) -> show.run());
        refreshers.add(show);
        content.addView(card);
    }

    private boolean cycle(Config.Choice c, int by) {
        int n = c.values.length;
        // Nothing to switch to, as Icon pack with none installed: keep what is saved, so a pack
        // that comes back is still the chosen one.
        if (n < 2) return true;
        int i = Arrays.asList(c.values).indexOf(cfg.get(c));
        cfg.set(c.key, c.values[((i + by) % n + n) % n]);
        refresh();
        if (c == Config.LOCK && "on".equals(cfg.get(c))) {
            Toast.makeText(this, getString(R.string.lock_on, (int) (Home.UNLOCK_MS / 1000)),
                    Toast.LENGTH_LONG).show();
        }
        return true;
    }

    private void action(String text, int description, Runnable run) {
        LinearLayout card = card();
        card.addView(twoLines(text, description == 0 ? null : getString(description)),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView chevron = Ui.text(this, 18, Ui.MUTED, Ui.MEDIUM);
        chevron.setText("›");
        chevron.setDuplicateParentStateEnabled(true);
        chevron.setTextColor(inked(Ui.MUTED));
        card.addView(chevron);
        card.setOnClickListener(v -> run.run());
        content.addView(card);
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        card.setPadding(dp(18), dp(13), dp(18), dp(13));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, Ui.round(PAPER, dp(14)));
        bg.addState(new int[0], Ui.round(0x1FFFFFFF, dp(14)));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    private LinearLayout twoLines(String title, String subtitle) {
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setDuplicateParentStateEnabled(true);
        TextView a = Ui.text(this, 17, Ui.TEXT, Ui.MEDIUM);
        a.setText(title);
        a.setDuplicateParentStateEnabled(true);
        a.setTextColor(inked(Ui.TEXT));
        words.addView(a);
        if (!TextUtils.isEmpty(subtitle)) {
            TextView b = Ui.text(this, 13, Ui.MUTED, Ui.MEDIUM);
            b.setText(subtitle);
            b.setPadding(0, dp(4), 0, 0);
            b.setDuplicateParentStateEnabled(true);
            b.setTextColor(inked(Ui.MUTED));
            words.addView(b);
        }
        return words;
    }

    /** Dark ink while the card (white when focused) has the focus, {@code rest} otherwise. */
    private static ColorStateList inked(int rest) {
        return new ColorStateList(new int[][] {{android.R.attr.state_focused}, {}},
                new int[] {rest == Ui.TEXT ? INK : 0xB3000000, rest});
    }

    // ---------------------------------------------------------------- actions

    private void pick(String kind) {
        List<Item> items = Catalog.APPS.equals(kind)
                ? Catalog.apps(this)
                : Catalog.inputs(this, (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE));
        CharSequence[] names = new CharSequence[items.size()];
        boolean[] on = new boolean[items.size()];
        for (int i = 0; i < items.size(); i++) {
            names[i] = Catalog.label(cfg, items.get(i));
            on[i] = Catalog.shown(cfg, kind, items.get(i));
        }
        new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle(Catalog.APPS.equals(kind) ? R.string.apps_on_home : R.string.inputs_on_home)
                .setMultiChoiceItems(names, on, (d, which, checked) ->
                        Catalog.setShown(cfg, kind, items.get(which), checked))
                .setPositiveButton(R.string.done, null)
                .show();
    }

    private void export() {
        java.io.File copy = cfg.export();
        Toast.makeText(this, copy == null ? getString(R.string.export_failed)
                : getString(R.string.export_done, copy.getPath()), Toast.LENGTH_LONG).show();
    }

    private void reset() {
        new AlertDialog.Builder(this, Ui.DIALOG)
                .setTitle(R.string.reset_title)
                .setMessage(R.string.reset_message)
                .setPositiveButton(R.string.reset, (d, w) -> cfg.removePrefix("name.", "apps.", "inputs.", IconPack.CHOSEN))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
