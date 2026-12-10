package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Date;
import java.util.Locale;

/**
 * N TV Design: the clock and weather on the home screen, in the look picked in Options › Clock &amp;
 * weather. Glass pill: a frosted capsule, the weather on the left (picture, temperature, city), a
 * thin divider, then the time with AM/PM and the date. Glass card: the same in a rounded glass card,
 * time on top, weather below. Minimal: no glass, a big time, the date and a weather line. Line: just
 * the weather line, under the Classic big clock. The time takes the chosen colour.
 */
final class ClockWidget extends LinearLayout {
    static final String PILL = "pill", CARD = "card", MINIMAL = "minimal", LINE = "line";

    /** Options › Clock colour: keys, names and colours. "accent" follows Options › Accent. */
    static final String[] COLOR_KEYS = {"white", "ice", "sky", "blue", "indigo", "violet", "lavender", "pink",
            "rose", "coral", "orange", "gold", "lime", "mint", "teal", "cyan", "accent"};
    static final String[] COLOR_NAMES = {"White", "Ice", "Sky blue", "Blue", "Indigo", "Violet", "Lavender",
            "Pink", "Rose", "Coral", "Orange", "Gold", "Lime", "Mint", "Teal", "Cyan", "Accent"};
    static final int[] COLORS = {0xFFFFFFFF, 0xFFDDEBFF, 0xFF7CC4FF, 0xFF4F8BFF, 0xFF7B73FF, 0xFFA66BFF,
            0xFFC9B6FF, 0xFFFF7AC6, 0xFFFF5C8A, 0xFFFF7F6B, 0xFFFFA24C, 0xFFFFD25E, 0xFFB8F25C, 0xFF5CF2B2,
            0xFF2DD4BF, 0xFF3EE0FF, 0};

    private static final int SOFT = 0xE6FFFFFF, FAINT = 0xB3FFFFFF;
    private static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private final Back back;
    private String style = PILL;
    private int color = 0xFFFFFFFF;
    private float scale = 1f;
    private boolean weatherOn = true;

    private TextView time, half, date, temp, place;
    private WeatherIcon icon;
    private View weatherPart;

    ClockWidget(Context c) {
        super(c);
        back = new Back(this);
        setClipChildren(false);
        setClipToPadding(false);
    }

    static int colorIndex(String key) {
        for (int i = 0; i < COLOR_KEYS.length; i++) if (COLOR_KEYS[i].equals(key)) return i;
        return 0;
    }

    static int colorOf(String key, int accent) {
        for (int i = 0; i < COLOR_KEYS.length; i++) {
            if (COLOR_KEYS[i].equals(key)) return COLORS[i] == 0 ? accent : COLORS[i];
        }
        return 0xFFFFFFFF;
    }

    /** Builds the look: {@code style} one of the constants, the time in {@code timeColor}. */
    void setup(String look, int timeColor, float size, boolean weather) {
        style = look;
        color = timeColor;
        scale = size;
        weatherOn = weather;
        removeAllViews();
        time = text(44, color, LIGHT);
        half = text(18, color, MEDIUM);
        date = text(16, SOFT, MEDIUM);
        temp = text(30, 0xFFFFFFFF, LIGHT);
        place = text(15, SOFT, MEDIUM);
        icon = new WeatherIcon();
        back.setColor(color);
        switch (look) {
            case CARD:
                card();
                break;
            case MINIMAL:
                minimal();
                break;
            case LINE:
                line();
                break;
            default:
                pill();
        }
        setBackground(PILL.equals(look) || CARD.equals(look) ? back : null);
        if (weatherPart != null) weatherPart.setVisibility(weatherOn ? VISIBLE : GONE);
    }

    private void pill() {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int glow = dp(8);
        setPadding(dp(26) + glow, dp(14) + glow, dp(32) + glow, dp(14) + glow);
        LinearLayout weather = new LinearLayout(getContext());
        weather.setGravity(Gravity.CENTER_VERTICAL);
        ImageView pic = new ImageView(getContext());
        pic.setImageDrawable(icon);
        weather.addView(pic, new LayoutParams(dp(56), dp(56)));
        LinearLayout words = column();
        words.setPadding(dp(12), 0, 0, 0);
        words.addView(temp);
        words.addView(place);
        weather.addView(words);
        View rule = new View(getContext());
        rule.setBackgroundColor(0x66FFFFFF);
        LayoutParams rl = new LayoutParams(Math.max(1, dp(1.5f)), dp(58));
        rl.leftMargin = dp(26);
        rl.rightMargin = dp(26);
        LinearLayout both = new LinearLayout(getContext());
        both.setGravity(Gravity.CENTER_VERTICAL);
        both.addView(weather);
        both.addView(rule, rl);
        weatherPart = both;
        addView(both);
        addView(clockColumn(Gravity.CENTER_HORIZONTAL));
    }

    private void card() {
        setOrientation(VERTICAL);
        setGravity(Gravity.START);
        int glow = dp(8);
        setPadding(dp(26) + glow, dp(20) + glow, dp(30) + glow, dp(20) + glow);
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 58 * scale);
        half.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22 * scale);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17 * scale);
        addView(clockColumn(Gravity.START));
        LinearLayout weather = new LinearLayout(getContext());
        weather.setOrientation(VERTICAL);
        View rule = new View(getContext());
        rule.setBackgroundColor(0x4DFFFFFF);
        LayoutParams rl = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        rl.topMargin = dp(14);
        rl.bottomMargin = dp(12);
        weather.addView(rule, rl);
        weather.addView(weatherRow(40, 24));
        weatherPart = weather;
        addView(weather, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private void minimal() {
        setOrientation(VERTICAL);
        setGravity(Gravity.START);
        setPadding(dp(4), dp(4), dp(4), dp(4));
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 66 * scale);
        half.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24 * scale);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18 * scale);
        addView(clockColumn(Gravity.START));
        View row = weatherRow(32, 20);
        ((LayoutParams) row.getLayoutParams()).topMargin = dp(10);
        weatherPart = row;
        addView(row);
    }

    private void line() {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER);
        setPadding(0, dp(10), 0, 0);
        View row = weatherRow(30, 18);
        weatherPart = row;
        addView(row);
    }

    /** The time with AM/PM after it, the date under it. */
    private LinearLayout clockColumn(int gravity) {
        LinearLayout col = column();
        col.setGravity(gravity);
        LinearLayout hm = new LinearLayout(getContext());
        hm.setGravity(Gravity.BOTTOM);
        hm.addView(time);
        half.setPadding(dp(6), 0, 0, Math.round(time.getTextSize() * 0.12f));
        hm.addView(half);
        col.addView(hm);
        date.setPadding(dp(2), dp(2), 0, 0);
        col.addView(date);
        return col;
    }

    /** The weather picture, temperature and city in a row. */
    private View weatherRow(int iconDp, int tempSp) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView pic = new ImageView(getContext());
        pic.setImageDrawable(icon);
        row.addView(pic, new LayoutParams(dp(iconDp), dp(iconDp)));
        temp.setTextSize(TypedValue.COMPLEX_UNIT_SP, tempSp * scale);
        temp.setPadding(dp(10), 0, dp(10), 0);
        row.addView(temp);
        row.addView(place);
        row.setLayoutParams(new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        return row;
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(VERTICAL);
        return col;
    }

    private TextView text(float sp, int c, Typeface face) {
        TextView t = new TextView(getContext());
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * scale);
        t.setTextColor(c);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setShadowLayer(dp(6), 0, dp(1), 0x59000000);
        return t;
    }

    /** The time, AM/PM and date for {@code now}, in the 12- or 24-hour clock. */
    void tick(Date now, boolean h24) {
        if (time == null) return;
        time.setText(DateFormat.format(h24 ? "HH:mm" : "h:mm", now));
        half.setText(h24 ? "" : DateFormat.format("a", now));
        half.setVisibility(h24 ? GONE : VISIBLE);
        Locale locale = Locale.getDefault();
        date.setText(DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), now));
    }

    /** Shows a reading; null shows only the city until the first reading comes. */
    void setWeather(Weather.Now n, String city, Config cfg) {
        if (temp == null) return;
        if (n == null) {
            temp.setText("--°");
            place.setText(city);
            icon.set(2, true);
            return;
        }
        temp.setText(Weather.temperature(n, cfg));
        place.setText(CARD.equals(style) || LINE.equals(style) ? city + " · " + Weather.condition(n.code) : city);
        icon.set(n.code, n.day);
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /**
     * The glass behind the pill and the card: the blurred wallpaper, a deep blue frost, a soft
     * reflection along the top, a rim from the time's colour to violet, and a faint glow around it.
     */
    private static final class Back extends Drawable {
        private final View owner;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF box = new RectF();
        private int tint = 0xFF6FB2FF;

        Back(View owner) {
            this.owner = owner;
            rim.setStyle(Paint.Style.STROKE);
        }

        void setColor(int c) {
            // White and pale colours keep the blue rim of the reference; any other colour lights it.
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            tint = Math.min(r, Math.min(g, b)) > 200 ? 0xFF6FB2FF : c;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            float unit = owner.getResources().getDisplayMetrics().density;
            float glow = 8 * unit;
            box.set(getBounds());
            box.inset(glow, glow);
            if (box.isEmpty()) return;
            boolean pill = owner instanceof ClockWidget && PILL.equals(((ClockWidget) owner).style);
            float radius = pill ? box.height() / 2f : 26 * unit;
            rim.setStrokeWidth(glow);
            rim.setShader(new LinearGradient(box.left, 0, box.right, 0,
                    (tint & 0x00FFFFFF) | 0x33000000, 0x338A5CFF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(box, radius, radius, rim);
            clip.reset();
            clip.addRoundRect(box, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            if (!Glass.draw(canvas, owner, box)) canvas.drawColor(0x99141A3A);
            paint.setShader(new LinearGradient(0, box.top, 0, box.bottom, 0x66101640, 0x8C0A0F2E, Shader.TileMode.CLAMP));
            canvas.drawRect(box, paint);
            paint.setShader(new LinearGradient(0, box.top, 0, box.top + box.height() * 0.5f,
                    0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRect(box, paint);
            canvas.restore();
            rim.setStrokeWidth(Math.max(1.5f, 1.4f * unit));
            rim.setShader(new LinearGradient(box.left, 0, box.right, 0,
                    new int[] {(tint & 0x00FFFFFF) | 0xCC000000, 0xCCE6F0FF, 0xCC8A5CFF}, null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(box, radius, radius, rim);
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
