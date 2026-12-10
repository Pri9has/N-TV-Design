package tv.dumbtv.home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * Options › Layout › Dock: the glass bar behind the app icons, drawn as the dock's scroll view
 * background so it stays put while the icons slide. Options › Dock style picks its shape: a smooth
 * symmetrical arc whose middle sits highest (Curved) or a rounded straight bar (Straight). Either
 * way it is translucent glass: the wallpaper behind it, blurred as much as Options › Glass blur
 * says ({@link Glass#dockFrost}), a light frost, a soft reflection along the top, a blue and violet
 * rim with a faint outer glow, a blue light along the bottom middle, and an arrow at each end
 * when more icons wait beyond it. Its geometry comes from {@link Dock}, so bar and icons match.
 */
final class DockBar extends Drawable {
    private static final int BLUE = 0xFF3D7BFF, VIOLET = 0xFF8A5CFF, SKY = 0xFF6FB2FF;

    private final View owner;
    private final Dock dock;
    private final Path band = new Path();
    private final RectF box = new RectF();
    private final RectF cap = new RectF();
    private final Paint wash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path chevron = new Path();

    DockBar(View owner, Dock dock) {
        this.owner = owner;
        this.dock = dock;
        rim.setStyle(Paint.Style.STROKE);
        halo.setStyle(Paint.Style.STROKE);
        arrow.setStyle(Paint.Style.STROKE);
        arrow.setStrokeCap(Paint.Cap.ROUND);
        arrow.setStrokeJoin(Paint.Join.ROUND);
    }

    /**
     * The band: two parallel edges, each a quadratic curve through the dock's middle (raised by
     * the curve's depth) between round end caps. With no depth it is a plain stadium shape.
     */
    private void shape(float left, float right, float apex, float depth, float h) {
        float r = h / 2f;
        float endY = apex + depth; // the ends' middle line
        float mid = (left + right) / 2f;
        // A quadratic's middle point sits halfway to its control point: twice the depth up.
        float control = endY - 2 * depth;
        band.reset();
        band.moveTo(left + r, endY - r);
        band.quadTo(mid, control - r, right - r, endY - r);
        cap.set(right - 2 * r, endY - r, right, endY + r);
        band.arcTo(cap, -90, 180, false);
        band.quadTo(mid, control + r, left + r, endY + r);
        cap.set(left, endY - r, left + 2 * r, endY + r);
        band.arcTo(cap, 90, 180, false);
        band.close();
        box.set(left, apex - r, right, endY + r);
    }

    @Override
    public void draw(Canvas canvas) {
        if (!dock.active() || getBounds().isEmpty()) return;
        float unit = owner.getResources().getDisplayMetrics().density;
        float m = dock.margin(), h = dock.bandHeight(), depth = dock.depth();
        float left = getBounds().left + m, right = getBounds().right - m;
        shape(left, right, dock.apexY(), depth, h);
        boolean lightGlass = Glass.light();

        // An outer glow, blue to violet, before the glass so the glass edge stays crisp.
        halo.setStrokeWidth(10 * unit);
        halo.setShader(new LinearGradient(left, 0, right, 0, new int[] {0x333D7BFF, 0x408A5CFF, 0x333D7BFF},
                null, Shader.TileMode.CLAMP));
        canvas.drawPath(band, halo);

        canvas.save();
        canvas.clipPath(band);
        Bitmap frost = Glass.dockFrost(dock.blur());
        if (!Glass.draw(canvas, owner, box, frost)) canvas.drawColor(lightGlass ? 0x8CFFFFFF : 0x8C1C1D22);
        // The frost: a cool tint, light on light glass, a deep blue on dark glass.
        wash.setShader(new LinearGradient(0, box.top, 0, box.bottom,
                lightGlass ? 0x59FFFFFF : 0x4D1B2550, lightGlass ? 0x33FFFFFF : 0x660A0F2E, Shader.TileMode.CLAMP));
        canvas.drawRect(box, wash);
        // A soft reflection over the top part, like light on curved glass.
        shine.setShader(new LinearGradient(0, box.top, 0, box.top + h * 0.55f + depth,
                0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRect(box, shine);
        // A blue light along the bottom middle, under the icons.
        float mid = (left + right) / 2f, bottom = dock.apexY() + h / 2f;
        light.setShader(new RadialGradient(mid, bottom, (right - left) * 0.32f,
                new int[] {0x803D7BFF, 0x203D7BFF, 0x003D7BFF}, new float[] {0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(box, light);
        canvas.restore();

        // The rim: bright and bluish at the top edge, violet toward the ends, faint at the bottom.
        rim.setStrokeWidth(Math.max(1.5f, 1.6f * unit));
        rim.setShader(new LinearGradient(left, 0, right, 0, new int[] {VIOLET, SKY, 0xFFE6F0FF, SKY, VIOLET},
                null, Shader.TileMode.CLAMP));
        rim.setAlpha(lightGlass ? 230 : 200);
        canvas.drawPath(band, rim);
        // A thin bright highlight right along the bottom middle, as in the reference dock.
        rim.setShader(new LinearGradient(mid - (right - left) * 0.18f, 0, mid + (right - left) * 0.18f, 0,
                new int[] {0x003D7BFF, 0xFF8FC2FF, 0x003D7BFF}, null, Shader.TileMode.CLAMP));
        rim.setAlpha(255);
        rim.setStrokeWidth(2.4f * unit);
        float y = bottom - 1.2f * unit;
        canvas.drawLine(mid - (right - left) * 0.18f, y, mid + (right - left) * 0.18f, y, rim);

        // An arrow in each end cap while more icons wait that way.
        arrow.setStrokeWidth(2.4f * unit);
        float size = h * 0.14f;
        for (boolean toRight : new boolean[] {false, true}) {
            float ax = dock.arrowX(toRight);
            float t = Math.max(-1f, Math.min(1f, (ax - (getBounds().left + getBounds().right) / 2f) / dock.halfSpan()));
            float ay = dock.apexY() + depth * t * t;
            arrow.setColor(lightGlass ? 0xFF16171A : 0xFFFFFFFF);
            arrow.setAlpha(dock.more(toRight) ? 235 : 70);
            chevron.reset();
            float dir = toRight ? 1f : -1f;
            chevron.moveTo(ax - dir * size * 0.5f, ay - size);
            chevron.lineTo(ax + dir * size * 0.5f, ay);
            chevron.lineTo(ax - dir * size * 0.5f, ay + size);
            canvas.drawPath(chevron, arrow);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        wash.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        wash.setColorFilter(cf);
    }

    @Override
    @SuppressWarnings("deprecation") // required override on API 25
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
