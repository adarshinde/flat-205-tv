package com.adarsh.f1hub;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * F1 Hub: a live timing tower (OpenF1), the next race with a countdown, driver and constructor standings,
 * and the last race result (Jolpica). One screen, Left/Right changes the page, OK refreshes.
 * Network is only used while this screen is open.
 */
public class F1Activity extends Activity {

    private static final String OPENF1 = "https://api.openf1.org/v1/";
    private static final String JOLPICA = "https://api.jolpi.ca/ergast/f1/current/";
    private static final String[] TABS = {"LIVE", "NEXT", "DRIVERS", "TEAMS", "LAST RACE"};

    static class Row {
        String pos = "", code = "", name = "", team = "", right1 = "", right2 = "";
        int color = Color.GRAY;
    }

    static class Sess {
        String name;
        Instant at;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Board board;
    private int tab = 0;

    // Data, written on loader threads, read on the UI thread.
    private volatile List<Row> live = new ArrayList<>();
    private volatile String liveHeader = "Loading...";
    private volatile boolean liveOn = false;
    private volatile String liveError = null;
    private volatile List<Row> drivers = new ArrayList<>();
    private volatile List<Row> teams = new ArrayList<>();
    private volatile List<Row> last = new ArrayList<>();
    private volatile String lastHeader = "";
    private volatile String standingsHeader = "";
    private volatile String nextRace = null, nextCircuit = null, nextPlace = null, nextRound = null;
    private volatile List<Sess> nextSessions = new ArrayList<>();
    private volatile boolean seasonOver = false;
    private volatile String error = null;

    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            loadLive();
            ui.postDelayed(this, liveOn ? 5000 : 60000);
        }
    };
    private final Runnable slowTick = new Runnable() {
        @Override public void run() {
            loadErgast();
            ui.postDelayed(this, 10 * 60 * 1000);
        }
    };
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            board.invalidate();
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        board = new Board(this);
        board.setFocusable(true);
        setContentView(board);
        board.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        ui.post(liveTick);
        ui.post(slowTick);
        ui.post(clockTick);
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacksAndMessages(null);
    }

    @Override public boolean onKeyDown(int k, KeyEvent e) {
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                tab = (tab + 1) % TABS.length; board.invalidate(); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                tab = (tab + TABS.length - 1) % TABS.length; board.invalidate(); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                loadLive(); loadErgast(); return true;
            default:
                return super.onKeyDown(k, e);
        }
    }

    // ---------------------------------------------------------------- network


    private void loadLive() {
        new Thread(() -> {
            try {
                JSONArray ss = new JSONArray(Http.get(OPENF1 + "sessions?session_key=latest"));
                if (ss.length() == 0) throw new Exception("no session");
                JSONObject s = ss.getJSONObject(ss.length() - 1);
                int key = s.getInt("session_key");
                Instant start = Instant.parse(s.getString("date_start").replace("+00:00", "Z"));
                Instant end = Instant.parse(s.getString("date_end").replace("+00:00", "Z"));
                Instant now = Instant.now();
                boolean isLive = now.isAfter(start) && now.isBefore(end.plusSeconds(600));

                Map<Integer, String[]> drv = new HashMap<>();
                JSONArray da = new JSONArray(Http.get(OPENF1 + "drivers?session_key=" + key));
                for (int i = 0; i < da.length(); i++) {
                    JSONObject d = da.getJSONObject(i);
                    drv.put(d.getInt("driver_number"), new String[]{
                            d.optString("name_acronym", "?"), d.optString("full_name", ""),
                            d.optString("team_name", ""), d.optString("team_colour", "888888")});
                }

                List<Row> rows = new ArrayList<>();
                if (isLive) {
                    Map<Integer, Integer> pos = new HashMap<>();
                    JSONArray pa = new JSONArray(Http.get(OPENF1 + "position?session_key=" + key));
                    for (int i = 0; i < pa.length(); i++) {
                        JSONObject p = pa.getJSONObject(i);
                        pos.put(p.getInt("driver_number"), p.getInt("position"));
                    }
                    Map<Integer, String> gap = new HashMap<>();
                    try {
                        String since = now.minusSeconds(90).toString();
                        JSONArray ia = new JSONArray(Http.get(OPENF1 + "intervals?session_key=" + key
                                + "&date%3E%3D" + since));
                        for (int i = 0; i < ia.length(); i++) {
                            JSONObject o = ia.getJSONObject(i);
                            gap.put(o.getInt("driver_number"), gapText(o.opt("gap_to_leader"), true));
                        }
                    } catch (Exception ignored) { /* intervals exist in races only */ }
                    for (Map.Entry<Integer, Integer> e : pos.entrySet()) {
                        rows.add(makeRow(e.getValue(), drv.get(e.getKey()), gap.get(e.getKey())));
                    }
                } else {
                    JSONArray ra = new JSONArray(Http.get(OPENF1 + "session_result?session_key=" + key));
                    for (int i = 0; i < ra.length(); i++) {
                        JSONObject o = ra.getJSONObject(i);
                        int n = o.getInt("driver_number");
                        String t;
                        if (o.optBoolean("dnf")) t = "DNF";
                        else if (o.optBoolean("dns")) t = "DNS";
                        else if (o.optBoolean("dsq")) t = "DSQ";
                        else {
                            Object g = o.opt("gap_to_leader");
                            double gv = g instanceof Number ? ((Number) g).doubleValue() : 0;
                            t = (g instanceof Number && gv == 0) ? lapTime(o.opt("duration")) : gapText(g, false);
                        }
                        rows.add(makeRow(o.optInt("position", 99), drv.get(n), t));
                    }
                }
                rows.sort((a, b) -> Integer.parseInt(a.pos) - Integer.parseInt(b.pos));
                String nm = s.optString("country_name", "") + " · " + s.optString("session_name", "");
                String head = (isLive ? "LIVE  " : "FINAL  ") + nm;
                live = rows; liveHeader = head; liveOn = isLive; liveError = null;
            } catch (Exception e) {
                liveError = "Live timing unavailable (" + e.getMessage() + ")";
            }
            ui.post(() -> board.invalidate());
        }).start();
    }

    private static Row makeRow(int pos, String[] d, String right) {
        Row r = new Row();
        r.pos = String.valueOf(pos);
        if (d == null) d = new String[]{"#", "", "", "888888"};
        r.code = d[0];
        r.name = d[1];
        r.team = d[2];
        r.color = safeColor("#" + d[3]);
        r.right1 = right == null ? "" : right;
        return r;
    }

    private static String gapText(Object g, boolean live) {
        if (g == null || g == JSONObject.NULL) return "";
        if (g instanceof Number) {
            double v = ((Number) g).doubleValue();
            return v == 0 ? (live ? "LEADER" : "") : String.format(Locale.US, "+%.3f", v);
        }
        return String.valueOf(g);
    }

    private static String lapTime(Object d) {
        try {
            if (d instanceof JSONArray) {
                JSONArray a = (JSONArray) d;
                for (int i = a.length() - 1; i >= 0; i--) if (!a.isNull(i)) { d = a.get(i); break; }
            }
            if (!(d instanceof Number)) return "";
            double v = ((Number) d).doubleValue();
            int m = (int) (v / 60);
            double s = v - m * 60;
            if (m >= 60) return String.format(Locale.US, "%d:%02d:%06.3f", m / 60, m % 60, s);
            return m > 0 ? String.format(Locale.US, "%d:%06.3f", m, s) : String.format(Locale.US, "%.3f", s);
        } catch (Exception e) { return ""; }
    }

    private void loadErgast() {
        new Thread(() -> {
            try {
                // Driver standings
                JSONObject ds = new JSONObject(Http.get(JOLPICA + "driverstandings.json")).getJSONObject("MRData")
                        .getJSONObject("StandingsTable");
                JSONObject sl = ds.getJSONArray("StandingsLists").getJSONObject(0);
                List<Row> dr = new ArrayList<>();
                JSONArray da = sl.getJSONArray("DriverStandings");
                for (int i = 0; i < da.length(); i++) {
                    JSONObject o = da.getJSONObject(i);
                    JSONObject d = o.getJSONObject("Driver");
                    JSONObject c = o.getJSONArray("Constructors").getJSONObject(o.getJSONArray("Constructors").length() - 1);
                    Row r = new Row();
                    r.pos = o.getString("position");
                    r.code = d.optString("code", d.getString("familyName").substring(0, 3).toUpperCase());
                    r.name = d.getString("givenName") + " " + d.getString("familyName");
                    r.team = c.getString("name");
                    r.color = teamColor(c.getString("constructorId"));
                    r.right1 = o.getString("points") + (o.getString("points").equals("1") ? " pt" : " pts");
                    r.right2 = o.getString("wins") + " W";
                    dr.add(r);
                }
                String sh = "After round " + sl.getString("round");

                // Constructor standings
                JSONObject cs = new JSONObject(Http.get(JOLPICA + "constructorstandings.json")).getJSONObject("MRData")
                        .getJSONObject("StandingsTable").getJSONArray("StandingsLists").getJSONObject(0);
                List<Row> tr = new ArrayList<>();
                JSONArray ca = cs.getJSONArray("ConstructorStandings");
                for (int i = 0; i < ca.length(); i++) {
                    JSONObject o = ca.getJSONObject(i);
                    JSONObject c = o.getJSONObject("Constructor");
                    Row r = new Row();
                    r.pos = o.getString("position");
                    r.code = "";
                    r.name = c.getString("name");
                    r.team = c.optString("nationality", "");
                    r.color = teamColor(c.getString("constructorId"));
                    r.right1 = o.getString("points") + (o.getString("points").equals("1") ? " pt" : " pts");
                    r.right2 = o.getString("wins") + " W";
                    tr.add(r);
                }

                // Last race
                JSONObject lr = new JSONObject(Http.get(JOLPICA + "last/results.json")).getJSONObject("MRData")
                        .getJSONObject("RaceTable").getJSONArray("Races").getJSONObject(0);
                List<Row> lrows = new ArrayList<>();
                JSONArray res = lr.getJSONArray("Results");
                for (int i = 0; i < res.length(); i++) {
                    JSONObject o = res.getJSONObject(i);
                    JSONObject d = o.getJSONObject("Driver");
                    JSONObject c = o.getJSONObject("Constructor");
                    Row r = new Row();
                    r.pos = o.getString("position");
                    r.code = d.optString("code", "");
                    r.name = d.getString("givenName") + " " + d.getString("familyName");
                    r.team = c.getString("name");
                    r.color = teamColor(c.getString("constructorId"));
                    JSONObject t = o.optJSONObject("Time");
                    r.right1 = t != null ? t.optString("time", "") : o.optString("status", "");
                    r.right2 = "+" + o.optString("points", "0");
                    lrows.add(r);
                }
                String lh = "Round " + lr.getString("round") + " · " + lr.getString("raceName");

                // Next race
                String nr = null, nc = null, np = null, nround = null;
                List<Sess> sess = new ArrayList<>();
                boolean over = false;
                try {
                    JSONArray races = new JSONObject(Http.get(JOLPICA + "next.json")).getJSONObject("MRData")
                            .getJSONObject("RaceTable").getJSONArray("Races");
                    if (races.length() == 0) over = true;
                    else {
                        JSONObject r = races.getJSONObject(0);
                        nr = r.getString("raceName");
                        nc = r.getJSONObject("Circuit").getString("circuitName");
                        JSONObject loc = r.getJSONObject("Circuit").getJSONObject("Location");
                        np = loc.getString("locality") + ", " + loc.getString("country");
                        nround = r.getString("round");
                        String[][] keys = {{"FirstPractice", "Practice 1"}, {"SprintQualifying", "Sprint Qualifying"},
                                {"SecondPractice", "Practice 2"}, {"Sprint", "Sprint"}, {"ThirdPractice", "Practice 3"},
                                {"Qualifying", "Qualifying"}};
                        for (String[] k : keys) {
                            JSONObject o = r.optJSONObject(k[0]);
                            if (o != null) sess.add(sess(k[1], o.getString("date"), o.optString("time", "00:00:00Z")));
                        }
                        sess.add(sess("Race", r.getString("date"), r.optString("time", "00:00:00Z")));
                        sess.sort((a, b) -> a.at.compareTo(b.at));
                    }
                } catch (Exception e) { over = true; }

                drivers = dr; teams = tr; last = lrows; lastHeader = lh; standingsHeader = sh;
                nextRace = nr; nextCircuit = nc; nextPlace = np; nextRound = nround; nextSessions = sess;
                seasonOver = over; error = null;
            } catch (Exception e) {
                error = "Standings unavailable (" + e.getMessage() + ")";
            }
            ui.post(() -> board.invalidate());
        }).start();
    }

    private static Sess sess(String name, String date, String time) {
        Sess s = new Sess();
        s.name = name;
        s.at = Instant.parse(date + "T" + time);
        return s;
    }

    private static int safeColor(String c) {
        try { return Color.parseColor(c); } catch (Exception e) { return Color.GRAY; }
    }

    private static int teamColor(String id) {
        switch (id) {
            case "mercedes": return 0xFF27F4D2;
            case "ferrari": return 0xFFE8002D;
            case "mclaren": return 0xFFFF8000;
            case "red_bull": return 0xFF3671C6;
            case "rb": case "racing_bulls": case "alphatauri": return 0xFF6692FF;
            case "aston_martin": return 0xFF229971;
            case "alpine": return 0xFF0093CC;
            case "williams": return 0xFF64C4FF;
            case "haas": return 0xFFB6BABD;
            case "audi": case "sauber": case "kick_sauber": return 0xFF52E252;
            case "cadillac": return 0xFFC0C0C0;
            default:
                int h = id.hashCode();
                return Color.HSVToColor(new float[]{Math.abs(h % 360), 0.6f, 0.95f});
        }
    }

    // ---------------------------------------------------------------- drawing

    private class Board extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bg = new Paint();
        private float s = 1f;

        Board(Context c) { super(c); }

        private void text(Canvas cv, String t, float x, float y, float size, int color, boolean bold, Paint.Align a) {
            p.setShader(null);
            p.setColor(color);
            p.setTextSize(size * s);
            p.setTextAlign(a);
            p.setTypeface(bold ? Typeface.create("sans-serif-medium", Typeface.BOLD) : Typeface.create("sans-serif-light", Typeface.NORMAL));
            cv.drawText(t, x * s, y * s, p);
        }

        @Override protected void onDraw(Canvas cv) {
            s = getHeight() / 1080f;
            float w = getWidth() / s;
            bg.setShader(new LinearGradient(0, 0, 0, getHeight(), 0xFF0A0C12, 0xFF150608, Shader.TileMode.CLAMP));
            cv.drawRect(0, 0, getWidth(), getHeight(), bg);

            // Title and tabs
            text(cv, "F1", 90, 120, 72, 0xFFE10600, true, Paint.Align.LEFT);
            float x = 210;
            for (int i = 0; i < TABS.length; i++) {
                boolean on = i == tab;
                String label = TABS[i];
                if (i == 0 && liveOn) label = "● LIVE";
                p.setTextSize(34 * s);
                float tw = p.measureText(label) / s;
                if (on) {
                    p.setShader(null);
                    p.setColor(0xFFE10600);
                    cv.drawRoundRect(( x - 24) * s, 70 * s, (x + tw + 24) * s, 128 * s, 29 * s, 29 * s, p);
                }
                text(cv, label, x, 110, 34, on ? Color.WHITE : 0xFF8A8F99, on, Paint.Align.LEFT);
                x += tw + 80;
            }
            text(cv, "◀ ▶ page   OK refresh", w - 90, 110, 26, 0xFF666B75, false, Paint.Align.RIGHT);

            switch (tab) {
                case 0:
                    if (liveError != null && live.isEmpty()) message(cv, liveError);
                    else table(cv, liveHeader, live, true);
                    break;
                case 1: next(cv, w); break;
                case 2: table(cv, "Drivers' championship · " + standingsHeader, drivers, true); break;
                case 3: table(cv, "Constructors' championship · " + standingsHeader, teams, false); break;
                default: table(cv, lastHeader, last, true); break;
            }
            if (error != null && tab != 0) text(cv, error, 90, 1050, 26, 0xFFE0A030, false, Paint.Align.LEFT);
        }

        private void message(Canvas cv, String m) {
            text(cv, m, 90, 400, 40, 0xFFE0A030, false, Paint.Align.LEFT);
        }

        /** Rows in one or two columns: position, team colour bar, name, and right-aligned values. */
        private void table(Canvas cv, String header, List<Row> rows, boolean showCode) {
            float w = getWidth() / s;
            text(cv, header, 90, 200, 36, 0xFFFFFFFF, false, Paint.Align.LEFT);
            if (rows.isEmpty()) { text(cv, "Loading...", 90, 300, 36, 0xFF8A8F99, false, Paint.Align.LEFT); return; }
            int perCol = rows.size() > 22 ? 13 : 11;
            boolean two = rows.size() > perCol;
            float colW = two ? (w - 180 - 60) / 2 : w - 180;
            float rowH = rows.size() > 22 ? 58 : 70;
            for (int i = 0; i < rows.size(); i++) {
                Row r = rows.get(i);
                int col = i / perCol;
                int idx = two ? i % perCol : i;
                float x0 = 90 + col * (colW + 60);
                float y0 = 235 + idx * rowH;
                p.setShader(null);
                p.setColor(0x14FFFFFF);
                cv.drawRoundRect(x0 * s, y0 * s, (x0 + colW) * s, (y0 + rowH - 8) * s, 12 * s, 12 * s, p);
                p.setColor(r.color);
                cv.drawRoundRect((x0 + 62) * s, (y0 + 10) * s, (x0 + 68) * s, (y0 + rowH - 18) * s, 3 * s, 3 * s, p);
                boolean podium = r.pos.equals("1") || r.pos.equals("2") || r.pos.equals("3");
                text(cv, r.pos, x0 + 44, y0 + rowH * 0.66f, 34, podium ? 0xFFFFD34E : Color.WHITE, true, Paint.Align.RIGHT);
                if (showCode && !r.code.isEmpty()) {
                    text(cv, r.code, x0 + 90, y0 + rowH * 0.66f, 34, Color.WHITE, true, Paint.Align.LEFT);
                    text(cv, shorten(r.name, two ? 17 : 30), x0 + 190, y0 + rowH * 0.65f, 28, 0xFFB0B5BF, false, Paint.Align.LEFT);
                } else {
                    text(cv, r.name, x0 + 90, y0 + rowH * 0.66f, 34, Color.WHITE, true, Paint.Align.LEFT);
                }
                text(cv, r.right1, x0 + colW - (r.right2.isEmpty() ? 24 : 130), y0 + rowH * 0.66f, 32, Color.WHITE, true, Paint.Align.RIGHT);
                if (!r.right2.isEmpty())
                    text(cv, r.right2, x0 + colW - 24, y0 + rowH * 0.66f, 28, 0xFF8A8F99, false, Paint.Align.RIGHT);
            }
        }

        private String shorten(String t, int n) { return t.length() <= n ? t : t.substring(0, n - 1) + "…"; }

        private void next(Canvas cv, float w) {
            if (seasonOver || nextRace == null) {
                text(cv, error != null ? error : (seasonOver ? "That's the 2026 season. See you in the next one." : "Loading..."),
                        90, 400, 44, 0xFFB0B5BF, false, Paint.Align.LEFT);
                return;
            }
            Instant now = Instant.now();
            text(cv, "ROUND " + nextRound + " · " + nextPlace.toUpperCase(Locale.ROOT), 90, 230, 30, 0xFFE10600, true, Paint.Align.LEFT);
            text(cv, nextRace, 90, 330, 84, Color.WHITE, false, Paint.Align.LEFT);
            text(cv, nextCircuit, 90, 385, 34, 0xFF8A8F99, false, Paint.Align.LEFT);

            Sess nxt = null, race = null;
            for (Sess x : nextSessions) {
                if (x.name.equals("Race")) race = x;
                if (nxt == null && x.at.isAfter(now.minusSeconds(x.name.equals("Race") ? 7200 : 3600))) nxt = x;
            }
            if (nxt != null) {
                Duration d = Duration.between(now, nxt.at);
                String label;
                if (d.isNegative()) label = nxt.name + " · LIVE NOW";
                else label = nxt.name + " in";
                text(cv, label.toUpperCase(Locale.ROOT), 90, 500, 30, 0xFF8A8F99, true, Paint.Align.LEFT);
                if (!d.isNegative()) {
                    long sec = d.getSeconds();
                    String cd = String.format(Locale.US, "%dd %02dh %02dm %02ds", sec / 86400, (sec / 3600) % 24, (sec / 60) % 60, sec % 60);
                    if (sec < 86400) cd = String.format(Locale.US, "%02dh %02dm %02ds", sec / 3600, (sec / 60) % 60, sec % 60);
                    text(cv, cd, 90, 620, 120, Color.WHITE, true, Paint.Align.LEFT);
                }
            }
            DateTimeFormatter f = DateTimeFormatter.ofPattern("EEE d MMM  h:mm a", Locale.ENGLISH).withZone(ZoneId.systemDefault());
            float y = 740;
            float colX = 90;
            for (Sess x : nextSessions) {
                boolean done = x.at.plusSeconds(x.name.equals("Race") ? 7200 : 3600).isBefore(now);
                boolean isNext = x == nxt;
                int c = done ? 0xFF555A63 : (isNext ? Color.WHITE : 0xFFB0B5BF);
                p.setShader(null);
                if (isNext) { p.setColor(0xFFE10600); cv.drawRoundRect(colX * s, (y - 36) * s, (colX + 8) * s, (y + 10) * s, 4 * s, 4 * s, p); }
                text(cv, x.name, colX + 24, y, 34, c, isNext, Paint.Align.LEFT);
                text(cv, f.format(x.at), colX + 380, y, 34, c, isNext, Paint.Align.LEFT);
                y += 62;
                if (y > 1040) { y = 740; colX = 1000; }
            }
        }
    }
}
