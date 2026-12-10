package tv.dumbtv.home;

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
 * N TV Design: the weather picture. A golden sun, a white cloud, both, a moon at night, rain, snow,
 * fog or a storm, drawn on a 48-unit grid from the WMO weather code. No image files.
 */
final class WeatherIcon extends Drawable {
    private static final int SUN = 0xFFFFC23D, SUN_EDGE = 0xFFFFA51F, MOON = 0xFFF5E9B8;
    private static final int RAIN = 0xFF5CB8FF, BOLT = 0xFFFFD43B;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private int code = 2;
    private boolean day = true;

    WeatherIcon() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    void set(int weatherCode, boolean isDay) {
        code = weatherCode;
        day = isDay;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 48f;
        c.save();
        c.translate(b.left + (b.width() - 48 * s) / 2f, b.top + (b.height() - 48 * s) / 2f);
        c.scale(s, s);
        boolean clear = code == 0, few = code == 1 || code == 2;
        boolean rain = code >= 51 && code <= 67 || code >= 80 && code <= 82;
        boolean snow = code >= 71 && code <= 77 || code == 85 || code == 86;
        boolean fog = code == 45 || code == 48, storm = code >= 95;
        if (clear) {
            if (day) sun(c, 24, 24, 10, true);
            else moon(c, 24, 24, 13);
        } else if (few) {
            if (day) sun(c, 18, 17, 8.5f, true);
            else moon(c, 18, 16, 10);
            cloud(c, 27, 31, 1f, 0xFFFFFFFF, 0xFFD6E0F0);
        } else {
            if (rain || snow || storm) cloud(c, 24, 21, 1.05f, 0xFFE8EEF8, 0xFFAFC0D8);
            else cloud(c, 24, 26, 1.1f, 0xFFF2F6FC, 0xFFC4D2E6);
            if (rain) drops(c);
            if (snow) flakes(c);
            if (storm) bolt(c);
            if (fog) mist(c);
        }
        c.restore();
    }

    private void sun(Canvas c, float x, float y, float rad, boolean rays) {
        if (rays) {
            line.setColor(SUN);
            line.setStrokeWidth(2.4f);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI / 4 * i;
                float x1 = x + (float) Math.cos(a) * (rad + 3.5f), y1 = y + (float) Math.sin(a) * (rad + 3.5f);
                float x2 = x + (float) Math.cos(a) * (rad + 7f), y2 = y + (float) Math.sin(a) * (rad + 7f);
                c.drawLine(x1, y1, x2, y2, line);
            }
        }
        fill.setShader(new LinearGradient(x, y - rad, x, y + rad, SUN, SUN_EDGE, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, rad, fill);
        fill.setShader(null);
    }

    private void moon(Canvas c, float x, float y, float rad) {
        path.reset();
        path.addCircle(x, y, rad, Path.Direction.CW);
        Path bite = new Path();
        bite.addCircle(x + rad * 0.55f, y - rad * 0.35f, rad * 0.85f, Path.Direction.CW);
        path.op(bite, Path.Op.DIFFERENCE);
        fill.setColor(MOON);
        c.drawPath(path, fill);
    }

    /** A cloud of three puffs on a flat base, lighter on top. */
    private void cloud(Canvas c, float x, float y, float k, int top, int bottom) {
        path.reset();
        path.addCircle(x - 8 * k, y + 1 * k, 7 * k, Path.Direction.CW);
        path.addCircle(x + 1 * k, y - 4 * k, 9.5f * k, Path.Direction.CW);
        path.addCircle(x + 10 * k, y + 1.5f * k, 6.5f * k, Path.Direction.CW);
        r.set(x - 15 * k, y + 1 * k, x + 16.5f * k, y + 8 * k);
        path.addRoundRect(r, 3.5f * k, 3.5f * k, Path.Direction.CW);
        fill.setShader(new LinearGradient(0, y - 14 * k, 0, y + 8 * k, top, bottom, Shader.TileMode.CLAMP));
        c.drawPath(path, fill);
        fill.setShader(null);
    }

    private void drops(Canvas c) {
        line.setColor(RAIN);
        line.setStrokeWidth(2.6f);
        for (int i = 0; i < 3; i++) {
            float x = 16 + i * 8;
            c.drawLine(x + 1.5f, 33, x - 1.5f, 40, line);
        }
    }

    private void flakes(Canvas c) {
        fill.setColor(0xFFFFFFFF);
        for (int i = 0; i < 3; i++) c.drawCircle(16 + i * 8, 36 + (i % 2) * 3, 2.2f, fill);
    }

    private void bolt(Canvas c) {
        path.reset();
        path.moveTo(25, 28);
        path.lineTo(19, 37);
        path.lineTo(24, 37);
        path.lineTo(21, 45);
        path.lineTo(30, 34);
        path.lineTo(25, 34);
        path.lineTo(28, 28);
        path.close();
        fill.setColor(BOLT);
        c.drawPath(path, fill);
    }

    private void mist(Canvas c) {
        line.setColor(0xCCE8EEF8);
        line.setStrokeWidth(2.4f);
        c.drawLine(10, 37, 38, 37, line);
        c.drawLine(14, 42, 34, 42, line);
    }

    @Override
    public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        line.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {}

    @Override
    @SuppressWarnings("deprecation") // required override on API 25
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
