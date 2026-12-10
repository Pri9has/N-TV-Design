package tv.dumbtv.home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * N TV Design: the small pictures in Options › Dock style and Glass blur. A dock of five icons on
 * a dark blue and violet backdrop, curved or straight, the middle icon lit as if focused. With
 * {@link #blur} set it is drawn over the real wallpaper, blurred at that level, the way the dock
 * will show it, so the slider's effect is seen at once.
 */
final class DockPreview extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path band = new Path();
    private final RectF r = new RectF();
    private final Rect src = new Rect();
    private final float unit;
    private boolean curved;
    private int blur = -1;
    private float iconScale = 1f;

    DockPreview(boolean curved, float unit) {
        this.curved = curved;
        this.unit = unit;
        stroke.setStyle(Paint.Style.STROKE);
    }

    void setCurved(boolean on) {
        curved = on;
        invalidateSelf();
    }

    /** Icons this much bigger or smaller than usual, for Options › Dock size. */
    void setIconScale(float s) {
        iconScale = s;
        invalidateSelf();
    }

    /** Draw over the wallpaper blurred at {@code level} (0 to 10), or -1 for the plain backdrop. */
    void setBlur(int level) {
        blur = level;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float w = b.width(), h = b.height();
        c.save();
        r.set(b);
        band.reset();
        band.addRoundRect(r, 12 * unit, 12 * unit, Path.Direction.CW);
        c.clipPath(band);
        Bitmap frost = blur >= 0 ? Glass.dockFrost(blur) : null;
        paint.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                new int[] {0xFF070B24, 0xFF14207A, 0xFF3A1580}, null, Shader.TileMode.CLAMP));
        c.drawRect(r, paint);
        paint.setShader(null);
        // The band: a stadium, its edges raised in the middle when curved.
        float icon = Math.min(h * 0.34f, w / 9f) * iconScale;
        float bandH = icon * 1.45f, rad = bandH / 2f;
        float left = b.left + w * 0.06f, right = b.right - w * 0.06f, mid = (left + right) / 2f;
        float depth = curved ? icon * 0.42f : 0f;
        float apex = b.top + h * 0.56f, endY = apex + depth, control = endY - 2 * depth;
        band.reset();
        band.moveTo(left + rad, endY - rad);
        band.quadTo(mid, control - rad, right - rad, endY - rad);
        r.set(right - 2 * rad, endY - rad, right, endY + rad);
        band.arcTo(r, -90, 180, false);
        band.quadTo(mid, control + rad, left + rad, endY + rad);
        r.set(left, endY - rad, left + 2 * rad, endY + rad);
        band.arcTo(r, 90, 180, false);
        band.close();
        c.save();
        c.clipPath(band);
        if (frost != null) {
            // The part of the wallpaper the dock covers: the bottom middle of the screen.
            int fw = frost.getWidth(), fh = frost.getHeight();
            src.set(Math.round(fw * 0.12f), Math.round(fh * 0.66f), Math.round(fw * 0.88f), Math.round(fh * 0.96f));
            r.set(left, apex - rad, right, endY + rad);
            c.drawBitmap(frost, src, r, paint);
            paint.setColor(0x401B2550);
        } else {
            paint.setColor(0x33FFFFFF);
        }
        r.set(left, apex - rad, right, endY + rad);
        c.drawRect(r, paint);
        paint.setShader(new LinearGradient(0, apex - rad, 0, apex + rad * 0.2f, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(r, paint);
        paint.setShader(null);
        c.restore();
        stroke.setStrokeWidth(Math.max(1f, 1.3f * unit));
        stroke.setShader(new LinearGradient(left, 0, right, 0, new int[] {0xFF8A5CFF, 0xFF6FB2FF, 0xFFE6F0FF, 0xFF6FB2FF, 0xFF8A5CFF},
                null, Shader.TileMode.CLAMP));
        c.drawPath(band, stroke);
        stroke.setShader(null);
        // Five icons on the curve, the middle one focused with a blue glow.
        float slot = (right - left - 2 * rad) / 5f, half = (right - left) / 2f - rad;
        for (int i = 0; i < 5; i++) {
            float cx = left + rad + slot * (i + 0.5f);
            float t = (cx - mid) / half;
            float cy = apex + depth * t * t;
            float s = i == 2 ? icon * 0.56f : icon * 0.5f;
            float angle = curved ? (float) Math.toDegrees(Math.atan(2 * depth * t / half)) * 0.85f : 0f;
            c.save();
            c.rotate(angle, cx, cy);
            r.set(cx - s, cy - s - (i == 2 ? 2 * unit : 0), cx + s, cy + s - (i == 2 ? 2 * unit : 0));
            paint.setColor(ICONS[i]);
            c.drawRoundRect(r, s * 0.45f, s * 0.45f, paint);
            if (i == 2) {
                stroke.setStrokeWidth(2f * unit);
                stroke.setColor(0xFF6FB2FF);
                r.inset(-2.5f * unit, -2.5f * unit);
                c.drawRoundRect(r, s * 0.55f, s * 0.55f, stroke);
                stroke.setStrokeWidth(5f * unit);
                stroke.setColor(0x403D7BFF);
                r.inset(-3f * unit, -3f * unit);
                c.drawRoundRect(r, s * 0.7f, s * 0.7f, stroke);
            }
            c.restore();
        }
        c.restore();
    }

    private static final int[] ICONS = {0xFFE53935, 0xFF1E88E5, 0xFFF4F6FF, 0xFF43A047, 0xFF8E24AA};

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
