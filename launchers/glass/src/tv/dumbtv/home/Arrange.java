package tv.dumbtv.home;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import java.util.List;

/**
 * N TV Design: Options › Rows › App order. The home screen's apps as a numbered list, 1, 2, 3…, in the
 * order they sit in the dock. OK picks an app up, ▲ ▼ moves it, OK (or Back) puts it down; the new
 * order is saved at once and the home screen shows it when you go back. Uses the same saved order as
 * the home screen's own Move, and switches App order to "Your order" if it was "Recently used".
 */
public final class Arrange extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int TEXT = 0xFFF4F6FF, MUTED = 0xFFAEB7DA;
    private static final int ROW = 0x1AFFFFFF, EDGE = 0x33FFFFFF;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Item> items = new ArrayList<>();
    private final List<Drawable> icons = new ArrayList<>();
    private LinearLayout list;
    private ScrollView scroll;
    private int picked = -1;
    private Config cfg;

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
        page.setPadding(dp(64), dp(36), dp(64), dp(20));
        TextView title = Ui.text(this, 30, TEXT, Ui.MEDIUM);
        title.setText(R.string.arrange_title);
        page.addView(title);
        TextView hint = Ui.text(this, 16, MUTED, Ui.MEDIUM);
        hint.setText(R.string.arrange_hint);
        hint.setPadding(0, dp(8), 0, dp(16));
        page.addView(hint);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, dp(6), 0, dp(40));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new FrameLayout.LayoutParams(MATCH, WRAP));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(620), 0, 1f);
        page.addView(scroll, slp);
        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));
        setContentView(root);

        final Context app = getApplicationContext();
        new Thread(() -> {
            List<Item> visible = Catalog.visible(cfg, Catalog.APPS, Catalog.apps(app));
            PackageManager pm = app.getPackageManager();
            List<Drawable> art = new ArrayList<>();
            for (Item it : visible) art.add(it.info == null ? null : it.info.loadIcon(pm));
            main.post(() -> {
                if (isFinishing()) return;
                items.addAll(visible);
                icons.addAll(art);
                build(0);
            });
        }, "arrange").start();
    }

    /** Draws the rows from {@link #items} and puts the focus on row {@code focus}. */
    private void build(int focus) {
        list.removeAllViews();
        if (items.isEmpty()) {
            TextView none = Ui.text(this, 18, MUTED, Ui.MEDIUM);
            none.setText(R.string.arrange_empty);
            list.addView(none);
            return;
        }
        for (int i = 0; i < items.size(); i++) list.addView(row(i));
        View f = list.getChildAt(Math.max(0, Math.min(focus, list.getChildCount() - 1)));
        f.requestFocus();
    }

    private View row(int i) {
        Item it = items.get(i);
        boolean lifted = i == picked;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setPadding(dp(14), dp(10), dp(18), dp(10));
        row.setBackground(states(lifted));

        TextView number = Ui.text(this, 18, TEXT, Ui.MEDIUM);
        number.setText(String.valueOf(i + 1));
        number.setGravity(Gravity.CENTER);
        GradientDrawable badge = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {Recents.BLUE, Recents.VIOLET});
        badge.setShape(GradientDrawable.OVAL);
        number.setBackground(badge);
        row.addView(number, new LinearLayout.LayoutParams(dp(40), dp(40)));

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(icons.get(i));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(40), dp(40));
        ilp.leftMargin = dp(16);
        row.addView(icon, ilp);

        TextView name = Ui.text(this, 19, TEXT, Ui.MEDIUM);
        name.setText(Catalog.label(cfg, it));
        name.setSingleLine(true);
        name.setDuplicateParentStateEnabled(true);
        name.setPadding(dp(16), 0, dp(10), 0);
        row.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView mark = Ui.text(this, 22, TEXT, Ui.MEDIUM);
        mark.setText(lifted ? "▲▼" : "");
        row.addView(mark);

        row.setOnClickListener(v -> {
            picked = picked == i ? -1 : i;
            build(i);
        });
        row.setOnKeyListener((v, code, e) -> {
            if (picked != i || e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_UP) return move(i, -1);
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) return move(i, 1);
            return code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        });
        row.setOnFocusChangeListener((v, has) -> {
            v.animate().scaleX(has ? 1.02f : 1f).scaleY(has ? 1.02f : 1f).setDuration(120).start();
            if (has) scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, v.getTop() - scroll.getHeight() / 3)));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    /** Moves the picked app one place up or down and saves the order. */
    private boolean move(int at, int by) {
        int to = at + by;
        if (to < 0 || to >= items.size()) return true;
        items.add(to, items.remove(at));
        icons.add(to, icons.remove(at));
        picked = to;
        save();
        build(to);
        return true;
    }

    private void save() {
        List<String> ids = new ArrayList<>();
        for (Item it : items) ids.add(it.id);
        Catalog.saveOrder(cfg, Catalog.APPS, ids);
        if (!"custom".equals(cfg.get(Config.ORDER))) {
            cfg.set(Config.ORDER.key, "custom");
            Toast.makeText(this, R.string.arrange_order_custom, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onBackPressed() {
        if (picked >= 0) {
            int at = picked;
            picked = -1;
            build(at);
            return;
        }
        super.onBackPressed();
    }

    /** Glass at rest, brighter with a white edge when focused, blue while picked up. */
    private android.graphics.drawable.StateListDrawable states(boolean lifted) {
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        GradientDrawable on = Ui.round(lifted ? 0x663D7BFF : 0x38FFFFFF, dp(18));
        on.setStroke(Math.max(2, dp(2)), lifted ? Recents.BLUE : 0xE6FFFFFF);
        s.addState(new int[] {android.R.attr.state_focused}, on);
        GradientDrawable idle = Ui.round(lifted ? 0x333D7BFF : ROW, dp(18));
        idle.setStroke(Math.max(1, dp(1)), lifted ? Recents.BLUE : EDGE);
        s.addState(new int[0], idle);
        return s;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
