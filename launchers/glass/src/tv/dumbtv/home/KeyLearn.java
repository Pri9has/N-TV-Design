package tv.dumbtv.home;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/**
 * N TV Design: Options › Set Recent apps button. Waits for one press of the button the owner wants and
 * saves it. {@link Guard} catches the press first when it is on, which also sees the buttons Android
 * keeps from apps (a remote's app shortcut buttons, for example); without Guard this screen's own key
 * handling does it. Back cancels; buttons that would make the TV hard to use are refused.
 */
public final class KeyLearn extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static WeakReference<KeyLearn> open = new WeakReference<>(null);

    /** True while this screen waits for a button. */
    static boolean listening() {
        KeyLearn k = open.get();
        return k != null && !k.isFinishing();
    }

    /** Saves {@code code} as the Recent apps button and closes the screen. */
    static void learned(Context c, int code) {
        Config cfg = Config.get(c);
        cfg.set(Config.RECENT_KEYCODE, Integer.toString(code));
        cfg.set(Config.RECENT_KEY.key, "learned");
        Toast.makeText(c.getApplicationContext(), c.getString(R.string.recent_key_saved, RecentKey.name(code)),
                Toast.LENGTH_LONG).show();
        KeyLearn k = open.get();
        if (k != null) k.finish();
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
        dim.setBackgroundColor(0xB30B0C0F);
        root.addView(dim, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title = Ui.text(this, 30, Ui.TEXT, Ui.MEDIUM);
        title.setText(R.string.recent_key_press);
        title.setGravity(Gravity.CENTER);
        words.addView(title);
        TextView hint = Ui.text(this, 16, Ui.MUTED, Ui.MEDIUM);
        int now = RecentKey.code(Config.get(this));
        hint.setText(now == 0 ? getString(R.string.recent_key_hint_none)
                : getString(R.string.recent_key_hint, RecentKey.name(now)));
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        hlp.topMargin = Ui.dp(this, 14);
        words.addView(hint, hlp);
        root.addView(words, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        open = new WeakReference<>(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (open.get() == this) open = new WeakReference<>(null);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) {
            finish();
            return true;
        }
        if (RecentKey.learnable(code)) return true; // saved on the button's release
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.onKeyDown(code, e);
        }
        if (e.getRepeatCount() == 0) Toast.makeText(this, R.string.recent_key_refused, Toast.LENGTH_SHORT).show();
        return true;
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (RecentKey.learnable(code) && !e.isCanceled()) {
            learned(this, code);
            return true;
        }
        return super.onKeyUp(code, e);
    }
}
