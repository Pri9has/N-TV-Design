package tv.dumbtv.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * N TV Design: the weather on the home screen. The current temperature and conditions for the city
 * picked in Options › Clock &amp; weather, from Open-Meteo (open-meteo.com: free, no account, no key;
 * only the city's coordinates are sent). Read at most every 30 minutes on Home's io thread and kept
 * in a small preferences file, so the last reading shows straight away after a restart or offline.
 */
final class Weather {
    static final long EVERY_MS = 30 * 60_000L;
    private static final String PREFS = "weather";

    /** A reading: temperature in the unit asked for, the WMO weather code, day or night, and when. */
    static final class Now {
        final float temp;
        final int code;
        final boolean day;
        final long at;
        final String key;

        Now(float temp, int code, boolean day, long at, String key) {
            this.temp = temp;
            this.code = code;
            this.day = day;
            this.at = at;
            this.key = key;
        }
    }

    /** The cities in Options › City: key, name, latitude, longitude. */
    static final String[][] CITIES = {
            {"dhaka", "Dhaka", "23.8103", "90.4125"},
            {"chattogram", "Chattogram", "22.3569", "91.7832"},
            {"sylhet", "Sylhet", "24.8949", "91.8687"},
            {"khulna", "Khulna", "22.8456", "89.5403"},
            {"rajshahi", "Rajshahi", "24.3745", "88.6042"},
            {"barishal", "Barishal", "22.7010", "90.3535"},
            {"rangpur", "Rangpur", "25.7439", "89.2752"},
            {"mymensingh", "Mymensingh", "24.7471", "90.4203"},
            {"cumilla", "Cumilla", "23.4607", "91.1809"},
            {"gazipur", "Gazipur", "23.9999", "90.4203"},
            {"narayanganj", "Narayanganj", "23.6238", "90.5000"},
            {"coxsbazar", "Cox's Bazar", "21.4272", "92.0058"},
            {"bogura", "Bogura", "24.8465", "89.3773"},
            {"jashore", "Jashore", "23.1664", "89.2081"},
            {"dinajpur", "Dinajpur", "25.6217", "88.6354"},
            {"noakhali", "Noakhali", "22.8696", "91.0995"},
            {"kolkata", "Kolkata", "22.5726", "88.3639"},
            {"delhi", "Delhi", "28.6139", "77.2090"},
            {"dubai", "Dubai", "25.2048", "55.2708"},
            {"riyadh", "Riyadh", "24.7136", "46.6753"},
            {"kualalumpur", "Kuala Lumpur", "3.1390", "101.6869"},
            {"singapore", "Singapore", "1.3521", "103.8198"},
            {"london", "London", "51.5072", "-0.1276"},
            {"newyork", "New York", "40.7128", "-74.0060"},
            {"toronto", "Toronto", "43.6532", "-79.3832"},
            {"sydney", "Sydney", "-33.8688", "151.2093"},
    };

    private Weather() {}

    static String[] keys() {
        String[] out = new String[CITIES.length];
        for (int i = 0; i < out.length; i++) out[i] = CITIES[i][0];
        return out;
    }

    static String[] names() {
        String[] out = new String[CITIES.length];
        for (int i = 0; i < out.length; i++) out[i] = CITIES[i][1];
        return out;
    }

    static String[] city(String key) {
        for (String[] c : CITIES) if (c[0].equals(key)) return c;
        return CITIES[0];
    }

    /** What a reading must match: the city and the unit. */
    static String key(Config cfg) {
        return cfg.get(Config.WEATHER_CITY) + "|" + cfg.get(Config.WEATHER_UNIT);
    }

    /** The last reading, or null. */
    static Now cached(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.contains("at")) return null;
        return new Now(p.getFloat("temp", 0f), p.getInt("code", 0), p.getBoolean("day", true),
                p.getLong("at", 0), p.getString("key", ""));
    }

    /** True when the reading is missing, older than half an hour, or for another city or unit. */
    static boolean stale(Now n, String key) {
        return n == null || !key.equals(n.key) || System.currentTimeMillis() - n.at > EVERY_MS;
    }

    /** io thread: reads the weather now. Null when offline or the service did not answer. */
    static Now fetch(Context c, Config cfg) {
        String key = key(cfg);
        String[] city = city(cfg.get(Config.WEATHER_CITY));
        boolean f = "f".equals(cfg.get(Config.WEATHER_UNIT));
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + city[2] + "&longitude=" + city[3]
                + "&current=temperature_2m,weather_code,is_day&timezone=auto"
                + (f ? "&temperature_unit=fahrenheit" : "");
        HttpURLConnection http = null;
        try {
            http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(8000);
            http.setReadTimeout(8000);
            http.setRequestProperty("User-Agent", "NTVHome/1.0 (Android TV)");
            if (http.getResponseCode() != 200) return null;
            String body;
            try (InputStream in = http.getInputStream()) {
                body = read(in);
            }
            JSONObject now = new JSONObject(body).getJSONObject("current");
            Now n = new Now((float) now.getDouble("temperature_2m"), now.getInt("weather_code"),
                    now.optInt("is_day", 1) == 1, System.currentTimeMillis(), key);
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putFloat("temp", n.temp).putInt("code", n.code).putBoolean("day", n.day)
                    .putLong("at", n.at).putString("key", n.key).apply();
            return n;
        } catch (IOException | JSONException | ClassCastException e) {
            Log.w("dumbtv", "weather: " + e);
            return null;
        } finally {
            if (http != null) http.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int r; (r = in.read(buf)) > 0; ) {
            out.write(buf, 0, r);
            if (out.size() > 256 * 1024) break; // a forecast is a few hundred bytes
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** "24°C" or "75°F". */
    static String temperature(Now n, Config cfg) {
        return String.format(Locale.getDefault(), "%d°%s", Math.round(n.temp),
                "f".equals(cfg.get(Config.WEATHER_UNIT)) ? "F" : "C");
    }

    /** The WMO code in words. */
    static String condition(int code) {
        if (code == 0) return "Clear";
        if (code == 1) return "Mostly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code == 65 || code == 82) return "Heavy rain";
        if (code >= 61 && code <= 67 || code == 80 || code == 81) return "Rain";
        if (code >= 71 && code <= 77 || code == 85 || code == 86) return "Snow";
        if (code >= 95) return "Thunderstorm";
        return "Weather";
    }
}
