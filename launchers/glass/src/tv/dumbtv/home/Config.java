package tv.dumbtv.home;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * All settings live in one plain {@code key=value} file in the app's external files dir,
 * so {@code adb pull}/{@code adb push} is the whole export/import story and a hand edit is
 * picked up on the next return to the home screen. Where adb cannot reach that folder
 * (Fire OS 8), the same file can be pushed into the app's media folder instead.
 */
final class Config {
    static final String FILE = "home.conf";
    /** Options › Export settings writes this copy into the media folder, for adb pull. */
    static final String EXPORT = "home-export.conf";

    static final class Choice {
        final String key, title;
        final String[] values, names;
        final String fallback;

        Choice(String key, String title, String fallback, String[] values, String[] names) {
            this.key = key;
            this.title = title;
            this.fallback = fallback;
            this.values = values;
            this.names = names;
        }

        String name(String value) {
            int i = Arrays.asList(values).indexOf(value);
            return i < 0 ? value : names[i];
        }
    }

    static final Choice ACCENT = new Choice("accent", "Accent color", "blue",
            new String[] {"white", "blue", "cyan", "green", "amber", "red", "pink", "violet"},
            new String[] {"White", "Blue", "Cyan", "Green", "Amber", "Red", "Pink", "Violet"});
    static final Choice TILES = new Choice("tiles", "Tile size", "medium",
            new String[] {"small", "medium", "large"},
            new String[] {"Small", "Medium", "Large"});
    static final Choice LAYOUT = new Choice("layout", "Layout", "dock",
            new String[] {"rows", "grid", "dock"},
            new String[] {"Rows", "Grid", "Dock"});
    /**
     * Where the rows sit. Bottom leaves the clock, Options and Settings at the top and moves the
     * rows down to the bottom edge, so the middle of the screen shows the wallpaper.
     */
    static final Choice POSITION = new Choice("position", "Home position", "top",
            new String[] {"top", "bottom"},
            new String[] {"Top", "Bottom"});
    static final Choice ORDER = new Choice("order", "App order", "custom",
            new String[] {"custom", "recent"},
            new String[] {"Your order", "Recently used"});
    static final Choice ALL_APPS = new Choice("all_apps", "All apps section", "off",
            new String[] {"off", "on"},
            new String[] {"Hidden", "Shown"});
    static final Choice LABELS = new Choice("labels", "App names", "focus",
            new String[] {"focus", "always", "never"},
            new String[] {"On focus", "Always", "Never"});
    static final Choice CLOCK = new Choice("clock", "Clock", "auto",
            new String[] {"auto", "24h", "12h"},
            new String[] {"System", "24-hour", "12-hour"});
    /** Free memory under the date, for TVs that are short of it. Shows only; frees nothing. */
    static final Choice MEMORY = new Choice("memory", "Memory meter", "on",
            new String[] {"off", "on"},
            new String[] {"Hidden", "Shown"});
    static final Choice INPUTS = new Choice("inputs", "Inputs row", "on",
            new String[] {"on", "off"},
            new String[] {"Shown", "Hidden"});
    static final Choice SWITCH = new Choice("switch", "Open inputs with", "auto",
            new String[] {"auto", "tv", "home"},
            new String[] {"Automatic", "The TV's app", "dumbtv home"});
    static final Choice BACKGROUND = new Choice("background", "Background", "image",
            new String[] {"black", "graphite", "midnight", "image", "adaptive", "adaptive-tint"},
            new String[] {"Black", "Graphite", "Midnight", "Image file", "Adaptive solid", "Adaptive wallpaper tint"});
    static final Choice DIM = new Choice("dim", "Image dim", "40",
            new String[] {"0", "20", "40", "60", "80"},
            new String[] {"0%", "20%", "40%", "60%", "80%"});

    static final Choice ROTATE = new Choice("rotate", "Wallpaper rotation", "off",
            new String[] {"off", "visit", "30m", "hourly", "2h", "3h", "6h", "12h", "daily", "daytime"},
            new String[] {"Off", "Every return home", "Every 30 minutes", "Every hour", "Every 2 hours",
                    "Every 3 hours", "Every 6 hours", "Every 12 hours", "Every day", "By time of day"});

    // N TV Design: dumbtv's child lock is gone. A "lock" line left in an older settings file is
    // ignored, so Options, Control and Settings always show.

    static final Choice TILE_STYLE = new Choice("tile_style", "App tile style", "glass",
            new String[] {"glass", "original", "afterglow"},
            new String[] {"Frosted glass", "Original", "Afterglow"});
    /** Ink and glass colour: read from the wallpaper, or fixed. See {@link Tone}. */
    static final Choice THEME = new Choice("theme", "Text and glass", "auto",
            new String[] {"auto", "dark", "light"},
            new String[] {"From the wallpaper", "Dark glass, white text", "Light glass, dark text"});
    /** A slow pan and zoom over the wallpaper while the home screen is in front. */
    static final Choice MOTION = new Choice("motion", "Living wallpaper", "on",
            new String[] {"on", "off"}, new String[] {"On", "Off"});
    /** The Continue Watching row from Android TV's Watch Next list; hidden while it is empty. */
    static final Choice WATCH = new Choice("watch", "Continue Watching", "on",
            new String[] {"on", "off"}, new String[] {"Shown", "Hidden"});
    /** Layout › Dock: how many apps sit in the dock; the rest open from its ••• icon. */
    static final Choice DOCK_APPS = new Choice("dock_apps", "Apps in the dock", "5",
            new String[] {"5", "6", "8", "10", "all"}, new String[] {"5", "6", "8", "10", "All"});
    /** The big clock's look, and the greeting above it. */
    static final Choice CLOCK_STYLE = new Choice("clock_style", "Clock style", "glass",
            new String[] {"glass", "plain"}, new String[] {"Glass", "Plain"});
    static final Choice GREETING = new Choice("greeting", "Greeting", "on",
            new String[] {"on", "off"}, new String[] {"Shown", "Hidden"});
    /**
     * What happens behind the selected app, with frosted glass: a wash in the app's colour rising
     * from the bottom, the same plus a glow behind the tile, its art blurred across the screen,
     * a spotlight on it, or nothing.
     */
    static final Choice BACKDROP = new Choice("backdrop", "Focus effect", "fade",
            new String[] {"fade", "halo", "blur", "spotlight", "off"},
            new String[] {"Colour fade", "Colour fade + halo", "Blurred art", "Spotlight", "Off"});
    /** Options and Settings in the corner: text chips, or icon buttons whose name shows on focus. */
    static final Choice CHIPS = new Choice("chips", "Chip style", "icons",
            new String[] {"text", "icons"}, new String[] {"Text", "Icons"});
    /** The banner of hand-picked titles from {@link Library}; hidden anyway while it has none. */
    static final Choice LIBRARY = new Choice("library", "Library banner", "on",
            new String[] {"on", "off"}, new String[] {"Shown", "Hidden"});
    /** N TV Design: the dock's shape, an arc (the default) or a straight bar. Both show five icons. */
    static final Choice DOCK_STYLE = new Choice("dock_style", "Dock style", "curved",
            new String[] {"curved", "straight"}, new String[] {"Curved", "Straight"});
    /** N TV Design: how much the dock's glass blurs the wallpaper behind it, 0 (least) to 10. */
    static final Choice DOCK_BLUR = new Choice("dock_blur", "Glass blur", "5",
            new String[] {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"},
            new String[] {"0%", "10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "100%"});
    /** N TV Design: the dock's icon size, from 48 dp to 96 dp (see Home.dockSize). */
    static final Choice DOCK_SIZE = new Choice("dock_size", "Dock size", "3",
            new String[] {"1", "2", "3", "4", "5", "6", "7"},
            new String[] {"Smallest", "Smaller", "Small", "Medium", "Large", "Larger", "Largest"});
    /** N TV Design: the clock and weather's look (see ClockWidget); Classic is dumbtv's big clock. */
    static final Choice CLOCK_WIDGET = new Choice("clock_widget", "Clock & weather style", "pill",
            new String[] {"pill", "card", "minimal", "classic"},
            new String[] {"Glass pill", "Glass card", "Minimal", "Classic big clock"});
    static final Choice CLOCK_POS = new Choice("clock_pos", "Position", "left",
            new String[] {"left", "center", "middle"}, new String[] {"Top left", "Top center", "Middle"});
    static final Choice CLOCK_SIZE = new Choice("clock_size", "Size", "m",
            new String[] {"s", "m", "l"}, new String[] {"Small", "Medium", "Large"});
    static final Choice CLOCK_COLOR = new Choice("clock_color", "Clock colour", "white",
            ClockWidget.COLOR_KEYS, ClockWidget.COLOR_NAMES);
    static final Choice WEATHER = new Choice("weather", "Weather", "on",
            new String[] {"on", "off"}, new String[] {"Shown", "Hidden"});
    static final Choice WEATHER_CITY = new Choice("weather_city", "City", "dhaka", Weather.keys(), Weather.names());
    static final Choice WEATHER_UNIT = new Choice("weather_unit", "Temperature", "c",
            new String[] {"c", "f"}, new String[] {"°C", "°F"});
    /** N TV Design: the remote button that opens Recent apps from any app (see RecentKey). */
    static final Choice RECENT_KEY = new Choice("recent_key", "Recent apps button", "recents",
            new String[] {"off", "recents", "info", "guide", "red", "green", "yellow", "blue", "bookmark", "learned"},
            new String[] {"Off", "Recents", "Info", "Guide", "Red", "Green", "Yellow", "Blue", "Bookmark",
                    "The button you set"});
    /** The key code Options › Set Recent apps button saved, for RECENT_KEY "learned". */
    static final String RECENT_KEYCODE = "recent_keycode";
    static final Choice[] CHOICES = {ACCENT, TILES, LAYOUT, POSITION, ORDER, ALL_APPS, LABELS, CLOCK, MEMORY, INPUTS, SWITCH, BACKGROUND, DIM, ROTATE, TILE_STYLE, THEME, MOTION, BACKDROP, WATCH, DOCK_APPS, CLOCK_STYLE, GREETING, CHIPS, LIBRARY, RECENT_KEY, DOCK_STYLE, DOCK_BLUR, DOCK_SIZE,
            CLOCK_WIDGET, CLOCK_POS, CLOCK_SIZE, CLOCK_COLOR, WEATHER, WEATHER_CITY, WEATHER_UNIT};

    /** Folder of wallpapers, next to home.conf, that Background › Image file rotates through. */
    static final String WALLPAPERS = "wallpapers";
    /** Folder and list of {@link Library}, next to home.conf like the wallpapers. */
    static final String LIBRARY_DIR = "library", LIBRARY_FILE = "library.conf";
    private static final String OFFSET = "wallpaper.offset";
    /**
     * N TV Design: the wallpapers chosen to take turns, by file name, comma-separated. Empty means
     * all of them, so a wallpaper added later joins in. Set by Options › Choose wallpapers or the
     * phone app.
     */
    static final String PICK = "wallpaper.pick";

    private static final int[] ACCENTS = {
        0xFFFFFFFF, 0xFF3D8BFF, 0xFF2BC4E8, 0xFF34C759, 0xFFFFB340, 0xFFFF5147, 0xFFFF5C9D, 0xFFA07CFF,
    };
    private static final int[] BACKGROUNDS = {0xFF000000, 0xFF141518, 0xFF0B1220, 0xFF000000, 0xFF141518, 0xFF141518};

    private static Config instance;

    final File dir;
    private final File file;
    /** The app's media folder, /sdcard/Android/media/tv.dumbtv.home: adb can write there. */
    private final File shared;
    private final File sharedFile;
    /** What was last applied from the media folder, so the same push is not applied twice. */
    private final File appliedFile;
    private final Map<String, String> values = new LinkedHashMap<>();
    private long signature = Long.MIN_VALUE;
    private int version;
    private long visits;

    static Config get(Context c) {
        if (instance == null) instance = new Config(c.getApplicationContext());
        return instance;
    }

    private Config(Context c) {
        File external = c.getExternalFilesDir(null);
        dir = external != null ? external : c.getFilesDir();
        file = new File(dir, FILE);
        // Fire OS 8 (Android 11) hides /sdcard/Android/data/<pkg> from adb, so nothing can be
        // pushed into the app's own folder. The app's media folder is still writable by adb,
        // so it is used as a second source: wallpapers are read from it, and a settings file
        // pushed there is merged in once.
        File[] media = c.getExternalMediaDirs();
        shared = (media != null && media.length > 0 && media[0] != null) ? media[0] : null;
        sharedFile = shared == null ? null : new File(shared, FILE);
        appliedFile = new File(dir, FILE + ".applied");
        seedWallpapers(c, dir);
        refresh();
    }

    /**
     * N TV Design: on the first start, copies the wallpapers bundled in assets/wallpapers into the
     * wallpapers folder, so Background › Image file shows a picture straight away. Only once: a
     * marker file stops it coming back after the owner deletes or replaces them.
     */
    private static void seedWallpapers(Context c, File dir) {
        File marker = new File(dir, "wallpapers.seeded");
        if (marker.exists()) return;
        File folder = new File(dir, WALLPAPERS);
        try {
            String[] names = c.getAssets().list(WALLPAPERS);
            if (names == null || names.length == 0) return;
            if (!folder.isDirectory() && !folder.mkdirs()) return;
            byte[] buf = new byte[64 * 1024];
            for (String n : names) {
                if (!n.toLowerCase(Locale.ROOT).endsWith(".jpg")) continue;
                File out = new File(folder, n);
                if (out.exists()) continue;
                File part = new File(folder, n + ".part");
                try (InputStream in = c.getAssets().open(WALLPAPERS + "/" + n);
                     FileOutputStream o = new FileOutputStream(part)) {
                    int r;
                    while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
                }
                if (!part.renameTo(out)) part.delete();
            }
            if (!marker.createNewFile()) Log.w("dumbtv", "wallpaper marker not written");
        } catch (IOException e) {
            Log.w("dumbtv", "bundled wallpapers not copied: " + e);
        }
    }

    /** Changes every time a setting changes, from the UI or from the file on disk. */
    int version() {
        return version;
    }

    void refresh() {
        long sig = signature();
        if (sig == signature) return;
        signature = sig;
        values.clear();
        if (file.isFile()) read();
        mergeShared();
        version++;
        export();
    }

    /** Both files count: a settings file pushed into the media folder has to be noticed too. */
    private long signature() {
        long sig = file.lastModified() * 31 + file.length();
        if (sharedFile != null) sig = sig * 31 + hash(sharedFile);
        return sig;
    }

    /** Content hash, so a push is noticed even when it carries an old timestamp. */
    private static long hash(File f) {
        if (!f.isFile()) return 0;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return Arrays.hashCode(out.toByteArray());
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * Takes the settings from a file pushed into the media folder, the one folder adb can still
     * write on Fire OS 8. The push is applied once: what was applied is remembered, so the same
     * file is not applied again and a later change on the TV is not overwritten by it.
     */
    private void mergeShared() {
        if (sharedFile == null || !sharedFile.isFile()) return;
        Map<String, String> incoming = parse(sharedFile);
        if (incoming.isEmpty()) return;
        if (incoming.equals(parse(appliedFile))) return;
        Map<String, String> merged = new LinkedHashMap<>(values);
        merged.putAll(incoming);
        // The marker goes first and is taken back if the settings cannot be saved, so an import
        // is applied exactly once: a saved import without its marker would be applied again on
        // the next refresh, over whatever was changed in Options since.
        if (!writeSettings(appliedFile, incoming)) {
            signature = Long.MIN_VALUE;
            return;
        }
        if (!writeSettings(file, merged)) {
            if (!appliedFile.delete()) Log.w("dumbtv", "could not withdraw " + appliedFile);
            signature = Long.MIN_VALUE;
            return;
        }
        values.putAll(incoming);
        signature = signature();
    }

    private void read() {
        values.putAll(parse(file));
    }

    private static Map<String, String> parse(File f) {
        Map<String, String> out = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                int eq = line.indexOf('=');
                if (line.startsWith("#") || eq <= 0) continue;
                out.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        } catch (IOException e) {
            Log.w("dumbtv", "could not read " + f, e);
        }
        return out;
    }

    private void save() {
        signature = writeSettings(file, values) ? signature() : Long.MIN_VALUE;
        // Kept current on every change, so the phone app can read what the TV is set to, even
        // when it has no connection to the TV and cannot ask.
        export();
    }

    /**
     * Writes a copy of the settings into the media folder, the one folder adb can read on Fire OS
     * 8. It has its own name so it is never taken for a push: pushing it back as home.conf
     * restores it. Returns the copy, or null when it could not be written.
     */
    File export() {
        if (shared == null || (!shared.isDirectory() && !shared.mkdirs())) return null;
        File copy = new File(shared, EXPORT);
        return writeSettings(copy, values) ? copy : null;
    }

    private static boolean writeSettings(File target, Map<String, String> settings) {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write("# dumbtv home. Edit on the TV (Options) or here; unknown keys are kept.\n");
            for (Map.Entry<String, String> e : settings.entrySet()) {
                w.write(e.getKey() + "=" + e.getValue() + "\n");
            }
        } catch (IOException e) {
            Log.w("dumbtv", "could not write " + tmp, e);
            return false;
        }
        if (tmp.renameTo(target)) return true;
        Log.w("dumbtv", "could not replace " + target);
        return false;
    }

    String get(String key, String fallback) {
        String v = values.get(key);
        return v == null || v.isEmpty() ? fallback : v;
    }

    String get(Choice c) {
        String v = values.get(c.key);
        return v != null && Arrays.asList(c.values).contains(v) ? v : c.fallback;
    }

    void set(String key, String value) {
        if (value == null || value.isEmpty()) values.remove(key);
        else values.put(key, value);
        version++;
        save();
    }

    /** Several keys in one write; an empty value removes its key, as with {@link #set}. */
    void setAll(Map<String, String> changes) {
        for (Map.Entry<String, String> e : changes.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) values.remove(e.getKey());
            else values.put(e.getKey(), e.getValue());
        }
        version++;
        save();
    }

    List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (String s : get(key, "").split(",")) {
            if (!s.trim().isEmpty()) out.add(s.trim());
        }
        return out;
    }

    void setList(String key, List<String> items) {
        // String.join is Android 8+; TextUtils.join keeps Fire OS 6 (Android 7.1) working.
        set(key, TextUtils.join(",", items));
    }

    /** Every key=value with this prefix in one string, to notice when any of them changes. */
    String joined(String prefix) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (e.getKey().startsWith(prefix)) out.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return out.toString();
    }

    void removePrefix(String... prefixes) {
        for (Iterator<String> it = values.keySet().iterator(); it.hasNext(); ) {
            String k = it.next();
            for (String p : prefixes) {
                if (k.startsWith(p)) {
                    it.remove();
                    break;
                }
            }
        }
        version++;
        save();
    }

    int accent() {
        String v = values.get(ACCENT.key);
        if (v != null && v.startsWith("#")) {
            try {
                return Color.parseColor(v) | 0xFF000000;
            } catch (IllegalArgumentException ignored) {
                // falls through to the named palette
            }
        }
        return ACCENTS[Arrays.asList(ACCENT.values).indexOf(get(ACCENT))];
    }

    int background() {
        return BACKGROUNDS[Arrays.asList(BACKGROUND.values).indexOf(get(BACKGROUND))];
    }

    /** Counts returns to the home screen, for the "visit" rotation. */
    void visited() {
        visits++;
    }

    /** Steps the rotation forward by one, so the next wallpaper shows now. */
    void nextWallpaper() {
        set(OFFSET, String.valueOf(offset() + 1));
    }

    private int offset() {
        try {
            return Integer.parseInt(get(OFFSET, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 0 morning (6-13 h), 1 afternoon (13-20 h), 2 night. */
    static int period() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 6 && h < 13 ? 0 : h >= 13 && h < 20 ? 1 : 2;
    }

    private static final String[][] PERIOD_WORDS = {
        {"morning", "day"},
        {"afternoon", "evening"},
        {"night", "midnight"},
    };

    /**
     * Files whose name carries a word for {@code period}; empty when others are tagged but not
     * this one, null when no file is tagged at all (then the period just indexes the pool).
     */
    private static List<File> forPeriod(List<File> pool, int period) {
        List<File> fit = new ArrayList<>();
        boolean tagged = false;
        for (File f : pool) {
            // Whole words only, so "sunday.jpg" or "holiday.jpg" is not a morning picture.
            List<String> words = Arrays.asList(f.getName().toLowerCase(Locale.ROOT).split("[^a-z]+"));
            for (int p = 0; p < PERIOD_WORDS.length; p++) {
                for (String w : PERIOD_WORDS[p]) {
                    if (words.contains(w)) {
                        tagged = true;
                        if (p == period && !fit.contains(f)) fit.add(f);
                    }
                }
            }
        }
        return tagged ? fit : null;
    }

    List<File> wallpapers() {
        List<File> out = new ArrayList<>();
        addPictures(new File(dir, WALLPAPERS), out);
        if (shared != null) addPictures(new File(shared, WALLPAPERS), out);
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int byName = a.getName().compareToIgnoreCase(b.getName());
                return byName != 0 ? byName : a.getPath().compareTo(b.getPath());
            }
        });
        return out;
    }

    /** The library folder that holds a library.conf: the app's own first, then the media one. */
    File libraryDir() {
        File own = new File(dir, LIBRARY_DIR);
        if (new File(own, LIBRARY_FILE).isFile()) return own;
        if (shared != null) {
            File media = new File(shared, LIBRARY_DIR);
            if (new File(media, LIBRARY_FILE).isFile()) return media;
        }
        return null;
    }

    private static void addPictures(File folder, List<File> out) {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")
                    || n.endsWith(".webp"))) {
                out.add(f);
            }
        }
    }

    /** {@code now} on the local clock, so a change every few hours lands on the hour here. */
    private static long local(long now) {
        return now + TimeZone.getDefault().getOffset(now);
    }

    /** The chosen wallpapers' names; empty for all of them. */
    List<String> picked() {
        return list(PICK);
    }

    /** {@code pool} narrowed to the chosen wallpapers, or all of it when none of them is there. */
    private List<File> chosen(List<File> pool) {
        List<String> names = picked();
        if (names.isEmpty()) return pool;
        List<File> out = new ArrayList<>();
        for (File f : pool) {
            if (names.contains(f.getName())) out.add(f);
        }
        return out.isEmpty() ? pool : out;
    }

    File wallpaper() {
        List<File> pool = chosen(wallpapers());
        if (!pool.isEmpty()) {
            long now = System.currentTimeMillis();
            long step;
            String mode = get(ROTATE);
            if ("daytime".equals(mode)) {
                int period = period();
                List<File> fit = forPeriod(pool, period);
                if (fit == null) {
                    // Keep Options › Next wallpaper working here too.
                    int n = pool.size();
                    return pool.get(((period + offset()) % n + n) % n);
                }
                if (!fit.isEmpty()) pool = fit;
                mode = "visit";
            }
            switch (mode) {
                case "visit": step = visits; break;
                case "30m": step = now / 1_800_000L; break;
                case "hourly": step = now / 3_600_000L; break;
                case "2h": step = local(now) / 7_200_000L; break;
                case "3h": step = local(now) / 10_800_000L; break;
                case "6h": step = local(now) / 21_600_000L; break;
                case "12h": step = local(now) / 43_200_000L; break;
                case "daily": step = local(now) / 86_400_000L; break;
                default: step = 0;
            }
            int n = pool.size();
            return pool.get((int) (((step + offset()) % n + n) % n));
        }
        for (String name : new String[] {"wallpaper.jpg", "wallpaper.jpeg", "wallpaper.png", "wallpaper.webp"}) {
            File f = new File(dir, name);
            if (f.isFile()) return f;
            if (shared != null) {
                File s = new File(shared, name);
                if (s.isFile()) return s;
            }
        }
        return null;
    }
}
