package com.adarsh.f1hub;


import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * Read-only feed for the launcher's Home weather box: three preformatted lines for one city, from Open-Meteo
 * (no key). Served from TileCache (30 minutes, 90 at night); the launcher itself stays offline.
 */
public class WeatherProvider extends TileProvider {
    // Bengaluru. Change these three and rebuild for another city.
    static final String CITY = "Bengaluru";
    static final double LAT = 12.9716, LON = 77.5946;

    private static final String[] COLS = {"city", "temp", "cond", "symbol", "aqi", "aqi_label", "aqi_color",
            "d1_name", "d1_text", "d1_sym", "d2_name", "d2_text", "d2_sym"};

    private TileCache tile;

    @Override public boolean onCreate() {
        // 30 minutes by day; between 23:00 and 05:00 India time nobody is looking, so 90.
        tile = new TileCache(getContext(), "weather", () -> {
            String[] f = fetch();
            Object[] row = new Object[f.length];
            for (int i = 0; i < row.length; i++) row[i] = i == 6 ? (Object) Integer.parseInt(f[i]) : f[i];
            List<Object[]> out = new ArrayList<>();
            out.add(row);
            return out;
        }, () -> {
            int h = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Kolkata")).getHour();
            return (h >= 23 || h < 5 ? 90 : 30) * 60_000L;
        }, "com.adarsh.f1hub.weather");
        return true;
    }

    @Override String[] columns() { return COLS; }

    @Override List<Object[]> rows() {
        return tile.get();
    }

    private static String[] fetch() throws Exception {
        JSONObject w = new JSONObject(Http.get("https://api.open-meteo.com/v1/forecast?latitude=" + LAT + "&longitude=" + LON
                + "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,weather_code"
                + "&forecast_days=3&timezone=auto"));
        JSONObject cur = w.getJSONObject("current");
        int code = cur.getInt("weather_code");
        String temp = Math.round(cur.getDouble("temperature_2m")) + "\u00B0";

        String aqiNum = "", aqiLabel = "";
        int color = 0xFFB0B5BF;
        try {
            JSONObject aq = new JSONObject(Http.get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + LAT
                    + "&longitude=" + LON + "&current=us_aqi&timezone=auto")).getJSONObject("current");
            int aqi = (int) Math.round(aq.getDouble("us_aqi"));
            String[] r = aqiBand(aqi);
            aqiNum = String.valueOf(aqi);
            aqiLabel = r[0];
            color = Integer.parseInt(r[1], 16) | 0xFF000000;
        } catch (Exception ignored) { /* the weather still shows without AQI */ }

        JSONObject d = w.getJSONObject("daily");
        JSONArray days = d.getJSONArray("time");
        String[] out = new String[13];
        out[0] = CITY; out[1] = temp; out[2] = condition(code); out[3] = symbol(code);
        out[4] = aqiNum; out[5] = aqiLabel; out[6] = String.valueOf(color);
        for (int i = 1; i <= 2; i++) {
            int k = 7 + (i - 1) * 3;
            out[k] = LocalDate.parse(days.getString(i)).getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT);
            out[k + 1] = Math.round(d.getJSONArray("temperature_2m_max").getDouble(i)) + "\u00B0 / "
                    + Math.round(d.getJSONArray("temperature_2m_min").getDouble(i)) + "\u00B0";
            out[k + 2] = symbol(d.getJSONArray("weather_code").getInt(i));
        }
        return out;
    }

    private static String symbol(int c) {
        if (c == 0) return "\u2600";
        if (c <= 2) return "\u26C5";
        if (c == 3) return "\u2601";
        if (c == 45 || c == 48) return "\u2601";
        if (c >= 51 && c <= 67) return "\u2602";
        if (c >= 71 && c <= 77) return "\u2744";
        if (c >= 80 && c <= 82) return "\u2602";
        if (c >= 95) return "\u26A1";
        return "\u2601";
    }

    private static String[] aqiBand(int a) {
        if (a <= 50) return new String[]{"Good", "4CD964"};
        if (a <= 100) return new String[]{"Moderate", "FFD60A"};
        if (a <= 150) return new String[]{"Unhealthy for sensitive", "FF9F0A"};
        if (a <= 200) return new String[]{"Unhealthy", "FF453A"};
        if (a <= 300) return new String[]{"Very unhealthy", "BF5AF2"};
        return new String[]{"Hazardous", "A52A2A"};
    }

    private static String condition(int c) {
        if (c == 0) return "Clear";
        if (c <= 2) return "Partly cloudy";
        if (c == 3) return "Overcast";
        if (c == 45 || c == 48) return "Fog";
        if (c >= 51 && c <= 57) return "Drizzle";
        if (c >= 61 && c <= 67) return "Rain";
        if (c >= 71 && c <= 77) return "Snow";
        if (c >= 80 && c <= 82) return "Showers";
        if (c >= 95) return "Thunderstorm";
        return "Cloudy";
    }

    private static String short_(int c) {
        if (c == 0) return "Clear";
        if (c <= 3) return "Cloudy";
        if (c == 45 || c == 48) return "Fog";
        if (c >= 51 && c <= 67) return "Rain";
        if (c >= 80 && c <= 82) return "Showers";
        if (c >= 95) return "Storm";
        return "Cloudy";
    }


}
