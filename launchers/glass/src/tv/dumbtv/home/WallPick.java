package tv.dumbtv.home;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * N TV Design: Options › Wallpaper › Choose wallpapers. Every wallpaper as a picture; OK ticks or
 * unticks one. The ticked ones take turns at the Wallpaper rotation pace, and with none ticked (or
 * all of them) every wallpaper does, so one added later joins in. Saved at each tick.
 */
public final class WallPick extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int TEXT = 0xFFF4F6FF, MUTED = 0xFFAEB7DA;
    private static final int COLUMNS = 4;
    /** Pictures past this many are not listed: they would only slow the screen down. */
    private static final int MOST = 80;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<File> files = new ArrayList<>();
    private final List<ImageView> pictures = new ArrayList<>();
    private final List<TextView> ticks = new ArrayList<>();
    /** Ticked names; empty means all of them. */
    private final Set<String> ticked = new LinkedHashSet<>();
    private Config cfg;
    private ScrollView scroll;
    private TextView count;
    private volatile boolean closed;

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
        dim.setBackgroundColor(0xB30B0C0F);
        root.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(64), dp(32), dp(64), 0);
        TextView title = Ui.text(this, 30, TEXT, Ui.MEDIUM);
        title.setText(R.string.wallpick_title);
        page.addView(title);
        TextView hint = Ui.text(this, 16, MUTED, Ui.MEDIUM);
        hint.setText(R.string.wallpick_hint);
        hint.setPadding(0, dp(8), 0, dp(6));
        page.addView(hint, new LinearLayout.LayoutParams(dp(900), WRAP));
        count = Ui.text(this, 17, TEXT, Ui.MEDIUM);
        count.setPadding(0, dp(4), 0, dp(10));
        page.addView(count);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(6), dp(10), dp(6), dp(48));
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(grid, new FrameLayout.LayoutParams(MATCH, WRAP));
        page.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));
        setContentView(root);

        List<File> all = cfg.wallpapers();
        files.addAll(all.subList(0, Math.min(all.size(), MOST)));
        for (String name : cfg.picked()) {
            for (File f : files) {
                if (f.getName().equals(name)) {
                    ticked.add(name);
                    break;
                }
            }
        }
        build(grid);
        load();
    }

    private void build(LinearLayout grid) {
        if (files.isEmpty()) {
            TextView none = Ui.text(this, 18, MUTED, Ui.MEDIUM);
            none.setText(R.string.wallpick_empty);
            grid.addView(none);
            count.setText("");
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < files.size(); i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(WRAP, WRAP));
            }
            row.addView(tile(i));
        }
        show();
        View first = ((ViewGroup) grid.getChildAt(0)).getChildAt(0);
        first.requestFocus();
    }

    private View tile(int i) {
        String name = files.get(i).getName();
        FrameLayout tile = new FrameLayout(this);
        tile.setFocusable(true);
        tile.setClickable(true);
        int pad = dp(5);
        tile.setPadding(pad, pad, pad, pad);
        tile.setBackground(states());

        ImageView picture = new ImageView(this);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setBackgroundColor(0x331B2550);
        final float corner = dp(12);
        picture.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline out) {
                out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner);
            }
        });
        picture.setClipToOutline(true);
        tile.addView(picture, new FrameLayout.LayoutParams(MATCH, MATCH));
        pictures.add(picture);

        TextView tick = Ui.text(this, 20, TEXT, Ui.MEDIUM);
        tick.setText("✓");
        tick.setGravity(Gravity.CENTER);
        GradientDrawable badge = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {Recents.BLUE, Recents.VIOLET});
        badge.setShape(GradientDrawable.OVAL);
        badge.setStroke(Math.max(2, dp(2)), 0xE6FFFFFF);
        tick.setBackground(badge);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP | Gravity.END);
        blp.topMargin = dp(8);
        blp.rightMargin = dp(8);
        tile.addView(tick, blp);
        ticks.add(tick);

        tile.setOnClickListener(v -> toggle(name));
        tile.setOnFocusChangeListener((v, has) -> {
            v.animate().scaleX(has ? 1.05f : 1f).scaleY(has ? 1.05f : 1f).setDuration(120).start();
            if (has) scroll.post(() -> scroll.smoothScrollTo(0,
                    Math.max(0, ((View) v.getParent()).getTop() - scroll.getHeight() / 3)));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(232), dp(141));
        lp.rightMargin = dp(18);
        lp.bottomMargin = dp(18);
        tile.setLayoutParams(lp);
        return tile;
    }

    /** Ticks or unticks one and saves. Unticking from "all" leaves every other one ticked. */
    private void toggle(String name) {
        if (ticked.isEmpty()) {
            for (File f : files) ticked.add(f.getName());
        }
        if (!ticked.remove(name)) ticked.add(name);
        // All ticked is the same as none: saved as empty, so a wallpaper added later joins in.
        if (ticked.size() == files.size()) ticked.clear();
        List<String> names = new ArrayList<>();
        for (File f : files) {
            if (ticked.contains(f.getName())) names.add(f.getName());
        }
        cfg.setList(Config.PICK, names);
        // Start the new set from its first picture.
        cfg.set("wallpaper.offset", "0");
        show();
    }

    private void show() {
        boolean all = ticked.isEmpty();
        for (int i = 0; i < files.size(); i++) {
            boolean on = all || ticked.contains(files.get(i).getName());
            ticks.get(i).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            pictures.get(i).setAlpha(on ? 1f : 0.45f);
        }
        int n = files.size();
        String what = all ? getString(R.string.wallpick_all, n)
                : ticked.size() == 1 && "off".equals(cfg.get(Config.ROTATE)) ? getString(R.string.wallpick_one)
                : getString(R.string.wallpick_some, ticked.size(), n);
        count.setText(what + "  ·  " + getString(R.string.wallpick_rotation,
                Text.name(this, Config.ROTATE, cfg.get(Config.ROTATE))));
    }

    /** Small copies of the pictures, read off the main thread. */
    private void load() {
        final List<File> list = new ArrayList<>(files);
        final int want = dp(232);
        new Thread(() -> {
            for (int i = 0; i < list.size() && !closed; i++) {
                final Bitmap b = small(list.get(i), want);
                final int at = i;
                if (b != null) main.post(() -> {
                    if (!closed) pictures.get(at).setImageBitmap(b);
                });
            }
        }, "wallpick").start();
    }

    private static Bitmap small(File f, int width) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= width) sample *= 2;
            BitmapFactory.Options read = new BitmapFactory.Options();
            read.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getPath(), read);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    @Override
    protected void onDestroy() {
        closed = true;
        super.onDestroy();
    }

    /** Glass at rest, a white edge when focused. */
    private StateListDrawable states() {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable on = Ui.round(0x38FFFFFF, dp(16));
        on.setStroke(Math.max(3, dp(3)), 0xF2FFFFFF);
        s.addState(new int[] {android.R.attr.state_focused}, on);
        GradientDrawable idle = Ui.round(0x14FFFFFF, dp(16));
        idle.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        s.addState(new int[0], idle);
        return s;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
