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

    /** The settings file: show the first wallpaper, as a picture, without rotating. */
    fun conf(nowMs: Long) = "# N TV Design: show the newest wallpaper\nbackground=image\nwallpaper.offset=0\nrotate=off\nntv.stamp=$nowMs\n"

    /** Turns the home screen's child lock off, for a remote with no Menu button to hold. */
    fun unlockConf(nowMs: Long) = "# N TV Design: child lock off\nlock=off\nntv.stamp=$nowMs\n"

    /**
     * Leaves the home screen for a moment and brings it back, so it reads its settings again: a
     * home screen already in front only gets a new intent, and older builds read settings on resume.
     */
    const val REOPEN_HOME = "am start -W -a android.settings.SETTINGS >/dev/null 2>&1; sleep 1; " +
        "am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1; echo ok"
}
