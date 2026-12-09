package tv.dumbtv.home;

import android.view.KeyEvent;

/**
 * N TV Design: which remote button opens Recent apps. Options › Advanced › Remote picks one of the
 * buttons many TV remotes have, or a button learned with {@link KeyLearn}. {@link Guard} watches for
 * it from any app (accessibility key filtering); the home screen also answers it when Guard is off.
 */
final class RecentKey {
    private RecentKey() {}

    /** The key code to answer, or 0 for none. */
    static int code(Config cfg) {
        switch (cfg.get(Config.RECENT_KEY)) {
            case "recents": return KeyEvent.KEYCODE_APP_SWITCH;
            case "info": return KeyEvent.KEYCODE_INFO;
            case "guide": return KeyEvent.KEYCODE_GUIDE;
            case "red": return KeyEvent.KEYCODE_PROG_RED;
            case "green": return KeyEvent.KEYCODE_PROG_GREEN;
            case "yellow": return KeyEvent.KEYCODE_PROG_YELLOW;
            case "blue": return KeyEvent.KEYCODE_PROG_BLUE;
            case "bookmark": return KeyEvent.KEYCODE_BOOKMARK;
            case "learned": return learned(cfg);
            default: return 0;
        }
    }

    /** The button saved by {@link KeyLearn}, or 0. */
    static int learned(Config cfg) {
        try {
            int code = Integer.parseInt(cfg.get(Config.RECENT_KEYCODE, "0"));
            return learnable(code) ? code : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Buttons that can never be taken over: moving and choosing, Back, Home, volume and power. Taking
     * one of them would leave the TV impossible to use, so they are refused when learning too.
     */
    static boolean learnable(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_UNKNOWN:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_MUTE:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_TV_POWER:
            case KeyEvent.KEYCODE_SLEEP:
            case KeyEvent.KEYCODE_WAKEUP:
                return false;
            default:
                return code > 0;
        }
    }

    /** A readable name for a key code: "INFO", "PROG_RED", "BUTTON_1"… */
    static String name(int code) {
        String s = KeyEvent.keyCodeToString(code);
        return s.startsWith("KEYCODE_") ? s.substring("KEYCODE_".length()) : s;
    }
}
