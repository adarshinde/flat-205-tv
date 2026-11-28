package com.adarsh.f1hub;


import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Read-only feed for the launcher's Home Nifty box: the NIFTY 50 index, the latest session (live while the market
 * is open) and the three sessions before it, from Yahoo Finance's public chart endpoint. Cached for 5 minutes.
 * The launcher itself stays offline.
 */
public class NiftyProvider extends TileProvider {
    private static final int UP = 0xFF4CD964, DOWN = 0xFFFF453A, FLAT = 0xFFB0B5BF;
    private static final String[] COLS = {"price", "change", "color", "label",
            "d1_text", "d1_color", "d2_text", "d2_color", "d3_text", "d3_color"};
    private TileCache nifty, gold;

    @Override public boolean onCreate() {
        // Nifty only moves while NSE trades (Mon-Fri 09:15-15:30 IST): 5 minutes then, 3 hours otherwise.
        nifty = new TileCache(getContext(), "nifty", () -> {
            List<Object[]> l = new ArrayList<>();
            l.add(fetch());
            return l;
        }, NiftyProvider::niftyTtl, "com.adarsh.f1hub.nifty");
        // Goodreturns publishes about once a day: an hour is plenty.
        gold = new TileCache(getContext(), "gold", () -> {
            List<Object[]> l = new ArrayList<>();
            try {
                l.add(fetchGoldIndia());
            } catch (Exception india) {
                l.add(fetchGold());
            }
            return l;
        }, () -> 60 * 60_000L, "com.adarsh.f1hub.nifty");
        return true;
    }

    private static long niftyTtl() {
        java.time.ZonedDateTime t = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Kolkata"));
        int dow = t.getDayOfWeek().getValue();
        int minutes = t.getHour() * 60 + t.getMinute();
        boolean open = dow <= 5 && minutes >= 9 * 60 + 10 && minutes <= 15 * 60 + 40;
        return open ? 5 * 60_000L : 3 * 3600_000L;
    }

    @Override String[] columns() { return COLS; }

    @Override List<Object[]> rows() {
        List<Object[]> out = new ArrayList<>(nifty.get());
        out.addAll(gold.get());
        return out;
    }

    private static Object[] fetch() throws Exception {
        JSONObject res = new JSONObject(Http.get("https://query1.finance.yahoo.com/v8/finance/chart/%5ENSEI?range=1mo&interval=1d"))
                .getJSONObject("chart").getJSONArray("result").getJSONObject(0);
        JSONObject meta = res.getJSONObject("meta");
        JSONArray ts = res.getJSONArray("timestamp");
        JSONArray close = res.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close");
        List<Long> t = new ArrayList<>();
        List<Double> c = new ArrayList<>();
        for (int i = 0; i < ts.length(); i++) {
            if (close.isNull(i)) continue;
            t.add(ts.getLong(i));
            c.add(close.getDouble(i));
        }
        int n = c.size();
        if (n < 5) throw new Exception("not enough data");
        ZoneId ist = ZoneId.of("Asia/Kolkata");

        double last = c.get(n - 1), prev = c.get(n - 2);
        double chg = last - prev, pct = chg / prev * 100;
        long nowSec = System.currentTimeMillis() / 1000;
        JSONObject reg = meta.getJSONObject("currentTradingPeriod").getJSONObject("regular");
        boolean live = nowSec >= reg.getLong("start") && nowSec <= reg.getLong("end");
        String when = day(t.get(n - 1), ist);
        String label = "NIFTY 50 · " + (live ? "LIVE" : "CLOSE " + when);

        Object[] row = new Object[COLS.length];
        row[0] = String.format(Locale.US, "%,.2f", last);
        row[1] = arrow(chg) + " " + String.format(Locale.US, "%.2f%%", Math.abs(pct));
        row[2] = color(chg);
        row[3] = label;
        for (int k = 0; k < 3; k++) {
            int i = n - 2 - k;                      // the three sessions before the latest
            double d = c.get(i) - c.get(i - 1), p = d / c.get(i - 1) * 100;
            row[4 + k * 2] = day(t.get(i), ist) + "  " + arrow(d) + String.format(Locale.US, "%.1f%%", Math.abs(p));
            row[5 + k * 2] = color(d);
        }
        return row;
    }

    // ----- Gold: COMEX futures in USD/oz, with an India-parity price (before import duty and GST) in the label.
    private static final double BIG_MOVE_PCT = 2.0;

    private static Object[] fetchGold() throws Exception {
        JSONObject res = new JSONObject(Http.get("https://query1.finance.yahoo.com/v8/finance/chart/GC%3DF?range=3mo&interval=1d"))
                .getJSONObject("chart").getJSONArray("result").getJSONObject(0);
        JSONArray ts = res.getJSONArray("timestamp");
        JSONArray close = res.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close");
        List<Long> t = new ArrayList<>();
        List<Double> c = new ArrayList<>();
        for (int i = 0; i < ts.length(); i++) {
            if (close.isNull(i)) continue;
            t.add(ts.getLong(i));
            c.add(close.getDouble(i));
        }
        int n = c.size();
        if (n < 25) throw new Exception("not enough data");
        ZoneId ny = ZoneId.of("America/New_York");
        long lastT = t.get(n - 1);
        double last = c.get(n - 1), prev = c.get(n - 2);
        double day = (last - prev) / prev * 100;

        double month = pctSince(t, c, lastT - 30L * 86400);
        double week = pctSince(t, c, lastT - 7L * 86400);

        // The biggest single-day move inside the last 7 days, when it is at least BIG_MOVE_PCT.
        int bigAt = -1;
        double big = 0;
        for (int i = n - 1; i > 0 && t.get(i) > lastT - 7L * 86400; i--) {
            double d = (c.get(i) - c.get(i - 1)) / c.get(i - 1) * 100;
            if (Math.abs(d) >= BIG_MOVE_PCT && Math.abs(d) > Math.abs(big)) { big = d; bigAt = i; }
        }

        String inr = "";
        try {
            double rate = new JSONObject(Http.get("https://query1.finance.yahoo.com/v8/finance/chart/INR%3DX?range=5d&interval=1d"))
                    .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta").getDouble("regularMarketPrice");
            inr = " \u00B7 \u20B9" + indian(Math.round(last * rate / 31.1035 * 10)) + "/10G";
        } catch (Exception ignored) { /* USD price only */ }

        Object[] row = new Object[COLS.length];
        row[0] = "$" + String.format(Locale.US, "%,.0f", last);
        row[1] = arrow(day) + " " + String.format(Locale.US, "%.2f%%", Math.abs(day));
        row[2] = color(day);
        row[3] = "GOLD" + inr;
        row[4] = "1M  " + arrow(month) + String.format(Locale.US, "%.1f%%", Math.abs(month));
        row[5] = color(month);
        row[6] = "1W  " + arrow(week) + String.format(Locale.US, "%.1f%%", Math.abs(week));
        row[7] = color(week);
        if (bigAt >= 0) {
            row[8] = "\u26A1 " + day(t.get(bigAt), ny) + "  " + arrow(big) + String.format(Locale.US, "%.1f%%", Math.abs(big));
            row[9] = color(big);
        } else {
            row[8] = "Calm week";
            row[9] = FLAT;
        }
        return row;
    }

    // ----- Gold for India: Bengaluru 24K per 10 g from Goodreturns (indicative retail, before GST and other levies),
    // its 10-day table for the week, and the NSE gold ETF (GOLDBEES) for the month. Falls back to fetchGold().
    private static final java.util.regex.Pattern ROW = java.util.regex.Pattern.compile(
            "([A-Z][a-z]{2} \\d{1,2}, \\d{4})\\s+\u20B9\\s*([\\d,]+)\\s+\\(([+-]?[\\d,]+)\\)");

    private static Object[] fetchGoldIndia() throws Exception {
        String html = Http.get("https://www.goodreturns.in/gold-rates/bangalore.html", 1_500_000);
        String text = html.replaceAll("<[^>]+>", " ").replace("&#x20b9;", "\u20B9").replace("&nbsp;", " ").replace("&#8377;", "\u20B9");
        java.util.regex.Matcher m = ROW.matcher(text);
        List<LocalDate> dates = new ArrayList<>();
        List<Double> price = new ArrayList<>(), delta = new ArrayList<>();
        java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);
        while (m.find()) {
            dates.add(LocalDate.parse(m.group(1), fmt));
            price.add(Double.parseDouble(m.group(2).replace(",", "")));
            delta.add(Double.parseDouble(m.group(3).replace(",", "").replace("+", "")));
        }
        if (dates.size() < 6) throw new Exception("table not found");
        double today = price.get(0);                         // rupees per gram, 24K
        double dayPct = delta.get(0) / (today - delta.get(0)) * 100;
        LocalDate d0 = dates.get(0);
        int baseIdx = dates.size() - 1;
        for (int i = 0; i < dates.size(); i++) if (!dates.get(i).isAfter(d0.minusDays(7))) { baseIdx = i; break; }
        double week = (today - price.get(baseIdx)) / price.get(baseIdx) * 100;

        int bigAt = -1;
        double big = 0;
        for (int i = 0; i < dates.size(); i++) {
            if (!dates.get(i).isAfter(d0.minusDays(7))) break;
            double p = delta.get(i) / (price.get(i) - delta.get(i)) * 100;
            if (Math.abs(p) >= BIG_MOVE_PCT && Math.abs(p) > Math.abs(big)) { big = p; bigAt = i; }
        }

        double month = Double.NaN;
        try {
            JSONObject r = new JSONObject(Http.get("https://query1.finance.yahoo.com/v8/finance/chart/GOLDBEES.NS?range=3mo&interval=1d"))
                    .getJSONObject("chart").getJSONArray("result").getJSONObject(0);
            JSONArray ts = r.getJSONArray("timestamp");
            JSONArray cl = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close");
            List<Long> t = new ArrayList<>();
            List<Double> c = new ArrayList<>();
            for (int i = 0; i < ts.length(); i++) if (!cl.isNull(i)) { t.add(ts.getLong(i)); c.add(cl.getDouble(i)); }
            month = pctSince(t, c, t.get(t.size() - 1) - 30L * 86400);
        } catch (Exception ignored) { /* no month figure */ }

        Object[] row = new Object[COLS.length];
        row[0] = "\u20B9" + indian(Math.round(today * 10));
        row[1] = arrow(dayPct) + " " + String.format(Locale.US, "%.2f%%", Math.abs(dayPct));
        row[2] = color(dayPct);
        row[3] = "GOLD 24K \u00B7 10G \u00B7 BLR";
        if (Double.isNaN(month)) { row[4] = "1M  n/a"; row[5] = FLAT; }
        else { row[4] = "1M  " + arrow(month) + String.format(Locale.US, "%.1f%%", Math.abs(month)); row[5] = color(month); }
        row[6] = "1W  " + arrow(week) + String.format(Locale.US, "%.1f%%", Math.abs(week));
        row[7] = color(week);
        if (bigAt >= 0) {
            LocalDate d = dates.get(bigAt);
            row[8] = "\u26A1 " + d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT)
                    + " " + d.getDayOfMonth() + "  " + arrow(big) + String.format(Locale.US, "%.1f%%", Math.abs(big));
            row[9] = color(big);
        } else { row[8] = "Calm week"; row[9] = FLAT; }
        return row;
    }


    /** Percent change from the last close at or before the given time to the latest close. */
    private static double pctSince(List<Long> t, List<Double> c, long at) {
        int base = 0;
        for (int i = 0; i < t.size(); i++) if (t.get(i) <= at) base = i;
        double b = c.get(base);
        return (c.get(c.size() - 1) - b) / b * 100;
    }

    /** 108816 -> "1,08,816" (lakh/crore grouping). */
    private static String indian(long v) {
        String s = String.valueOf(v);
        if (s.length() <= 3) return s;
        String head = s.substring(0, s.length() - 3), tail = s.substring(s.length() - 3);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < head.length(); i++) {
            if (i > 0 && (head.length() - i) % 2 == 0) out.append(',');
            out.append(head.charAt(i));
        }
        return out + "," + tail;
    }

    private static String day(long epoch, ZoneId z) {
        java.time.ZonedDateTime d = Instant.ofEpochSecond(epoch).atZone(z);
        return d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT) + " " + d.getDayOfMonth();
    }

    private static String arrow(double v) { return v > 0 ? "▲" : (v < 0 ? "▼" : "▬"); }
    private static int color(double v) { return v > 0 ? UP : (v < 0 ? DOWN : FLAT); }


}
