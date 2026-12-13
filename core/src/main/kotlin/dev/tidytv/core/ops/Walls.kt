package dev.tidytv.core.ops

import java.util.Locale

/**
 * N TV Design: the glass home screen's wallpapers on the TV. They live in the launcher's media
 * folder (the one folder adb can still write on every Android TV), which it reads alongside its
 * own. A wallpaper put here gets a name that sorts before the rest, newest first, and a small
 * settings file next to it tells the launcher to show the first picture with rotation off. The
 * launcher merges that file once (its own design), so a later change on the TV wins.
 */
object Walls {
    const val PKG = "tv.dumbtv.home"
    const val DIR = "/sdcard/Android/media/$PKG/wallpapers"
    const val CONF = "/sdcard/Android/media/$PKG/home.conf"

    /** Prints the launcher's path when the glass home screen is installed. */
    const val INSTALLED = "pm path $PKG 2>/dev/null; echo end"
    const val LIST = "mkdir -p $DIR && ls -1 $DIR 2>/dev/null; echo ok"
    /** Brings the home screen to the front, so it reads the new settings and picture now. */
    const val SHOW_HOME = "am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1; echo ok"

    /** The TV's screen size in pixels. "Override size" comes after "Physical size" when both are printed, so the last one wins. */
    const val SCREEN = "wm size 2>/dev/null; echo end"

    private val SIZE = Regex("(\\d{3,5})x(\\d{3,5})")

    /** The screen's width and height from [SCREEN]'s output, kept to a sane range; null when there is none. */
    fun parseSize(out: String): Pair<Int, Int>? {
        val m = SIZE.findAll(out).lastOrNull() ?: return null
        val w = m.groupValues[1].toInt()
        val h = m.groupValues[2].toInt()
        if (w !in 640..7680 || h !in 360..4320) return null
        return w to h
    }

    private val SAFE = Regex("[A-Za-z0-9._-]{1,120}")
    private val PICTURE = Regex(".*\\.(jpe?g|png|webp)", RegexOption.IGNORE_CASE)

    /** The wallpapers in [LIST]'s output, in the order the launcher shows them. */
    fun parse(out: String): List<String> = out.lines().map { it.trim() }
        .filter { it.isNotEmpty() && it != "ok" && SAFE.matches(it) && PICTURE.matches(it) }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })

    fun path(name: String): String {
        require(SAFE.matches(name) && PICTURE.matches(name)) { "bad name" }
        return "$DIR/$name"
    }

    fun delete(name: String) = "rm -f '${path(name)}'; echo ok"

    fun rename(from: String, to: String) = "mv '${path(from)}' '${path(to)}'; echo ok"

    /**
     * A name that sorts first: "00-", then a number that gets smaller as time goes on (so the newest
     * comes first), then the picture's own name cleaned to safe letters.
     */
    fun newName(nowMs: Long, base: String): String {
        val clean = base.substringBeforeLast('.').lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "wallpaper" }
        return String.format(Locale.ROOT, "00-%010d-%s.jpg", 9_999_999_999L - nowMs / 1000, clean)
    }

    /**
     * How often the wallpaper changes: the launcher's "rotate" values, with the phone's labels. The
     * launcher also has "visit" and "daytime", set on the TV; the phone leaves those as they are.
     */
    val ROTATIONS = listOf(
        "off" to "Don't change", "30m" to "30 min", "hourly" to "1 hour", "2h" to "2 hours",
        "3h" to "3 hours", "6h" to "6 hours", "12h" to "12 hours", "daily" to "1 day",
    )

    /**
     * The launcher's own copy of its settings, kept current on the TV every time they change (see
     * Config.export). It is what the TV is set to, including changes made on the TV itself.
     */
    const val EXPORT = "/sdcard/Android/media/$PKG/home-export.conf"

    /** Reads the TV's copy of its settings; falls back to the last pushed file when there is none yet. */
    const val READ_CONF = "cat $EXPORT 2>/dev/null || cat $CONF 2>/dev/null; echo"

    /** Which wallpapers show and how often they change. An empty [pick] means all of them. */
    data class Show(val rotate: String = "off", val pick: List<String> = emptyList())

    fun parseShow(out: String): Show {
        val values = out.lines().map { it.trim() }
            .filter { !it.startsWith("#") && it.indexOf('=') > 0 }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        val rotate = values["rotate"]?.takeIf { RATE.matches(it) } ?: "off"
        val pick = values["wallpaper.pick"].orEmpty().split(',').map { it.trim() }
            .filter { SAFE.matches(it) && PICTURE.matches(it) }
        return Show(rotate, pick)
    }

    private val RATE = Regex("[a-z0-9]{1,12}")

    /**
     * The settings file: show the [pick]ed wallpapers as a picture, changing at the [rotate] pace
     * from the first of them. With rotate "off" the first picked one stays; with none picked, the
     * first wallpaper.
     */
    fun conf(nowMs: Long, rotate: String = "off", pick: List<String> = emptyList()): String {
        require(RATE.matches(rotate)) { "bad rotation" }
        pick.forEach { path(it) }
        return "# N TV Design: wallpapers\nbackground=image\nwallpaper.offset=0\nrotate=$rotate\n" +
            "wallpaper.pick=${pick.joinToString(",")}\nntv.stamp=$nowMs\n"
    }
}
