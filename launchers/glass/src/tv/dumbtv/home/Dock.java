package tv.dumbtv.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Options › Layout › Dock. N TV Design's dock: exactly {@link #VISIBLE} icons at a time in a glass
 * bar ({@link DockBar}), either on a smooth arc, the middle highest and both ends gently lower,
 * each icon turned to follow the curve (Options › Dock style › Curved, the default), or in a
 * straight line (Straight). Moving past either end slides the dock one icon along, so the five
 * stay whole and in the order the owner set. The focused icon grows a little, rises, gets a soft
 * blue neon glow, and its name floats above it in a frosted bubble.
 *
 * Everything here is transforms on the icons and drawing on top: the strip's layout stays as
 * Home built it, so moving, renaming and hiding apps work as before.
 */
final class Dock {
    static final int VISIBLE = 5;
    private static final float FOCUS_SCALE = 1.12f;
    private static final long MS = 170;

    private final HorizontalScrollView scroll;
    private final ViewGroup strip;
    private final TextView callout;
    private final float gap;
    private final Glow glow;
    private final DecelerateInterpolator ease = new DecelerateInterpolator();

    private boolean active, curved = true;
    private int icon, slot, blur = 5;
    private float depth, pad, lift, margin, inset;

    private View focused, previous;
    private CharSequence name;
    private float level = 1f;
    private ValueAnimator anim;
    /** Retries while a new dock waits for its first layout (at most a second). */
    private int waits;

    Dock(HorizontalScrollView scroll, ViewGroup strip, TextView callout, float gap) {
        this.scroll = scroll;
        this.strip = strip;
        this.callout = callout;
        this.gap = gap;
        glow = new Glow(Ui.dp(strip.getContext(), 1));
        strip.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            glow.setBounds(0, 0, r - l, b - t);
            update();
        });
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> update());
    }

    // ---------------------------------------------------------------- geometry

    /**
     * Sets the dock up for icons of {@code iconSize} with {@code gapSize} between them: the window
     * of five, the room for the bar, its ends and the focus glow, and the curve. Called by Home
     * each time it builds the dock. The scroll view gets the size and padding; its strip holds the
     * icons with half a gap on each side, so one icon is exactly one {@link #slot} wide.
     */
    void configure(boolean curvedStyle, int iconSize, int gapSize, int blurLevel) {
        Context c = strip.getContext();
        active = true;
        curved = curvedStyle;
        icon = iconSize;
        slot = iconSize + gapSize;
        blur = blurLevel;
        pad = iconSize * 0.22f;
        depth = curved ? iconSize * 0.30f : 0f;
        lift = Ui.dp(c, 7);
        margin = Ui.dp(c, 12);
        // Each end of the bar: a round cap, then room for its arrow before the first icon.
        inset = margin + capRadius() + iconSize * 0.28f;
        int side = Math.round(inset);
        int top = Math.round(pad + iconSize * (FOCUS_SCALE - 1) / 2 + lift + Ui.dp(c, 16));
        int bottom = Math.round(depth + pad + Ui.dp(c, 18));
        scroll.setPadding(side, top, side, bottom);
        ViewGroup.LayoutParams lp = scroll.getLayoutParams();
        int width = VISIBLE * slot + 2 * side;
        if (lp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams ll = (LinearLayout.LayoutParams) lp;
            if (ll.width != width || ll.gravity != android.view.Gravity.CENTER_HORIZONTAL) {
                ll.width = width;
                ll.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                scroll.setLayoutParams(ll);
            }
        }
        strip.setPadding(0, 0, 0, 0);
        if (!glowAdded) {
            strip.getOverlay().add(glow);
            glowAdded = true;
        }
        scroll.invalidate();
        strip.post(this::update);
    }

    private boolean glowAdded;

    /** Back to the plain rows layout: no window, no curve, a full-width scroll view. */
    void disable() {
        active = false;
        focused = previous = null;
        if (glowAdded) {
            strip.getOverlay().remove(glow);
            glowAdded = false;
        }
        ViewGroup.LayoutParams lp = scroll.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams && lp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
            LinearLayout.LayoutParams ll = (LinearLayout.LayoutParams) lp;
            ll.width = ViewGroup.LayoutParams.MATCH_PARENT;
            ll.gravity = -1;
            scroll.setLayoutParams(ll);
        }
        callout.setAlpha(0f);
    }

    boolean active() {
        return active;
    }

    boolean curved() {
        return curved;
    }

    int blur() {
        return blur;
    }

    /** The bar's height: the icons and some glass above and below them. */
    float bandHeight() {
        return icon + 2 * pad;
    }

    float capRadius() {
        return bandHeight() / 2f;
    }

    /** Room left around the bar for its glow. */
    float margin() {
        return margin;
    }

    /** How much lower the bar's ends sit than its middle (0 when straight). */
    float depth() {
        return depth;
    }

    /** Where the middle of the icons is at the middle of the dock, in the scroll view. */
    float apexY() {
        return scroll.getPaddingTop() + icon / 2f;
    }

    /** From the middle of the dock to the middle of an end cap. */
    float halfSpan() {
        return Math.max(1f, scroll.getWidth() / 2f - margin - capRadius());
    }

    /** True when there are icons beyond the left or right end. */
    boolean more(boolean right) {
        if (strip.getChildCount() == 0) return false;
        int max = Math.max(0, strip.getWidth() - (scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight()));
        int x = scroll.getScrollX();
        return right ? x < max - 1 : x > 1;
    }

    /** The arrows sit in the end caps, a little inside the bar. */
    float arrowX(boolean right) {
        float x = margin + capRadius() * 0.95f;
        return right ? scroll.getWidth() - x : x;
    }

    // ---------------------------------------------------------------- sliding

    boolean owns(HorizontalScrollView v) {
        return active && v == scroll && slot > 0;
    }

    /**
     * For the scroll view's own focus scrolling: slide by whole icons so the focused one is in the
     * window of five, moving only when the focus would leave it.
     */
    int scrollDelta(Rect r) {
        int count = strip.getChildCount();
        if (count <= VISIBLE) return -scroll.getScrollX();
        int index = Math.round((r.left - strip.getLeft()) / (float) slot);
        int first = Math.round(scroll.getScrollX() / (float) slot);
        if (index < first) first = index;
        else if (index > first + VISIBLE - 1) first = index - VISIBLE + 1;
        first = Math.max(0, Math.min(count - VISIBLE, first));
        return first * slot - scroll.getScrollX();
    }

    // ---------------------------------------------------------------- the icons

    /**
     * Places every icon for the scroll position: on the curve (or the straight line), turned with
     * it, grown for the focus, and faded out once it slides past the window of five.
     */
    void update() {
        if (!active || slot == 0) return;
        int n = strip.getChildCount();
        float w = scroll.getWidth();
        if (n == 0 || w == 0) return;
        float middle = w / 2f, half = halfSpan();
        float left = strip.getLeft() - scroll.getScrollX();
        for (int i = 0; i < n; i++) {
            View v = strip.getChildAt(i);
            float cx = left + v.getLeft() + v.getWidth() / 2f;
            float t = Math.max(-1f, Math.min(1f, (cx - middle) / half));
            float f = v == focused ? level : v == previous ? 1f - level : 0f;
            float s = 1f + (FOCUS_SCALE - 1f) * f;
            v.setTranslationY(depth * t * t - lift * f);
            v.setRotation(curved ? (float) Math.toDegrees(Math.atan(2 * depth * t / half)) * 0.85f : 0f);
            v.setScaleX(s);
            v.setScaleY(s);
            float off = Math.abs(cx - middle) / slot; // icons from the middle
            float a = 1f - Math.max(0f, off - (VISIBLE / 2f - 0.45f)) / 0.6f;
            v.setAlpha(Math.max(0f, Math.min(1f, a)));
        }
        glow.target(focused, level);
        placeCallout();
        scroll.invalidate(); // the bar's arrows
    }

    /** Grows and lights {@code view}, a child of the strip, and names it above. */
    void focus(View view, CharSequence label) {
        if (!active) return;
        if (strip.indexOfChild(view) < 0) {
            reset();
            return;
        }
        if (view.getWidth() == 0 || !view.isLaidOut()) {
            // A freshly built dock (after a settings change) is not laid out yet: try again once
            // it is, or the name would sit at the left edge.
            if (waits++ < 20) {
                view.postDelayed(() -> {
                    if (view.isFocused()) focus(view, label);
                }, 50);
            }
            return;
        }
        waits = 0;
        name = label;
        if (view != focused) {
            previous = focused;
            focused = view;
            animate();
        } else {
            update();
        }
        if (label == null) {
            callout.animate().alpha(0f).setDuration(120).start();
        } else {
            callout.setText(label);
            callout.animate().alpha(1f).setDuration(140).start();
        }
    }

    /** No icon focused, for when the focus leaves the dock. */
    void reset() {
        if (focused != null) {
            previous = focused;
            focused = null;
            animate();
        }
        callout.animate().alpha(0f).setDuration(120).start();
    }

    private void animate() {
        if (anim != null) anim.cancel();
        level = 0f;
        anim = ValueAnimator.ofFloat(0f, 1f).setDuration(MS);
        anim.setInterpolator(ease);
        anim.addUpdateListener(a -> {
            level = (float) a.getAnimatedValue();
            update();
        });
        anim.start();
    }

    /** The name bubble, above the focused icon wherever the curve puts it. */
    private void placeCallout() {
        View v = focused;
        if (v == null || callout.getText().length() == 0) return;
        callout.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] s = new int[2], r = new int[2];
        strip.getLocationInWindow(s);
        ((View) callout.getParent()).getLocationInWindow(r);
        float cx = s[0] + v.getLeft() + v.getWidth() / 2f + v.getTranslationX() - r[0];
        float top = s[1] + v.getTop() + v.getHeight() / 2f + v.getTranslationY()
                - v.getHeight() * v.getScaleY() / 2f - r[1];
        callout.setX(cx - callout.getMeasuredWidth() / 2f);
        callout.setY(top - callout.getMeasuredHeight() - gap);
    }

    /** The frosted name bubble, styled for light or dark glass. */
    static TextView callout(Context c) {
        TextView t = Ui.text(c, 15, Ui.TEXT, Ui.MEDIUM);
        t.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));
        t.setAlpha(0f);
        t.setElevation(Ui.dp(c, 6));
        return t;
    }

    static void ink(TextView t, boolean light) {
        t.setTextColor(light ? 0xFF16171A : Ui.TEXT);
        android.graphics.drawable.GradientDrawable bg = Ui.round(light ? 0xEBFFFFFF : 0xE61E1F24,
                Ui.dp(t.getContext(), 16));
        bg.setStroke(Math.max(1, Ui.dp(t.getContext(), 1)), light ? 0x26000000 : 0x33FFFFFF);
        t.setBackground(bg);
    }

    /**
     * The focused icon's soft blue neon glow: a bright thin rim just outside the icon and a few
     * fainter, wider rings around it, turned with the icon. Drawn in the strip's overlay.
     */
    private static final class Glow extends android.graphics.drawable.Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float unit;
        private View view;
        private float level;

        Glow(float unit) {
            this.unit = unit;
            paint.setStyle(Paint.Style.STROKE);
        }

        void target(View v, float lvl) {
            view = v;
            level = v == null ? 0f : lvl;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas c) {
            View v = view;
            if (v == null || level <= 0f || v.getAlpha() <= 0f) return;
            float cx = v.getLeft() + v.getWidth() / 2f + v.getTranslationX();
            float cy = v.getTop() + v.getHeight() / 2f + v.getTranslationY();
            float hw = v.getWidth() * v.getScaleX() / 2f, hh = v.getHeight() * v.getScaleY() / 2f;
            float radius = Math.min(hw, hh) * 2 * 0.22f;
            c.save();
            c.rotate(v.getRotation(), cx, cy);
            for (int i = 3; i >= 0; i--) {
                float out = (2.5f + i * 2.6f) * unit;
                r.set(cx - hw - out, cy - hh - out, cx + hw + out, cy + hh + out);
                paint.setStrokeWidth((i == 0 ? 2.5f : 2f + i * 2.8f) * unit);
                int a = Math.round(level * (i == 0 ? 235 : 64 - i * 14));
                paint.setColor(a << 24 | (i == 0 ? 0x6FB2FF : 0x3D7BFF));
                c.drawRoundRect(r, radius + out, radius + out, paint);
            }
            c.restore();
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(ColorFilter cf) {}

        @Override
        @SuppressWarnings("deprecation") // required override on API 25
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
