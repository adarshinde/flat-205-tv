package com.adarsh.f1hub;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "What's on" feed for the launcher's card in the F1 slot (shown when there is no race weekend): Bengaluru concerts
 * and shows from District, and the big Bollywood, Hollywood and OTT films of the next four weeks from Wikipedia's
 * release lists, ranked by their Wikipedia pageviews over the last 30 days.
 *
 *   - Events within six weeks. A big-artist show (arena, grounds or a tour) is shown as soon as it is listed, up to
 *     six months out, with its ticket sale date when sales have not opened yet.
 *   - Films within four weeks of release. OTT films are the Hollywood ones a streaming service distributes.
 *
 * One row per page: label, title, sub, three label/value stats and an accent colour. Cached 12 hours.
 */
public class WhatsOnProvider extends TileProvider {
    private static final String[] COLS = {"label", "title", "sub", "s1l", "s1v", "s2l", "s2v", "s3l", "s3v", "accent"};
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final String[] DISTRICT = {
            "https://www.district.in/events/music-in-bengaluru-book-tickets",
            "https://www.district.in/events/comedy-shows-in-bengaluru-book-tickets"};
    private static final Pattern BIG_VENUE = Pattern.compile("(?i)arena|grounds|stadium|ktpo|trade promotion|palace|nice ground|terraform");
    private static final String[] OTT = {"Netflix", "Amazon MGM", "Prime Video", "Apple TV", "Disney+", "Hulu", "JioHotstar", "Peacock", "HBO Max"};
    private static final int EVENT = 0xFFB49CFF, BOLLY = 0xFFFF9F45, HOLLY = 0xFF5AC8FA, STREAM = 0xFFFF375F;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private TileCache tile;

    @Override public boolean onCreate() {
        tile = new TileCache(getContext(), "whatson", WhatsOnProvider::build, () -> 12L * 3600_000L, "com.adarsh.f1hub.whatson");
        return true;
    }

    @Override String[] columns() { return COLS; }

    @Override List<Object[]> rows() { return tile.get(); }

    private static List<Object[]> build() throws Exception {
        LocalDate today = LocalDate.now(IST);
        List<Item> items = new ArrayList<>();
        try { items.addAll(events(today)); } catch (Exception ignored) { /* films still show */ }
        try { items.addAll(films(today)); } catch (Exception ignored) { /* events still show */ }
        if (items.isEmpty()) throw new Exception("nothing upcoming");
        items.sort((a, b) -> a.date.compareTo(b.date));
        List<Object[]> out = new ArrayList<>();
        for (Item i : items) out.add(i.row);
        return out;
    }

    static final class Item {
        LocalDate date;
        Object[] row;
    }

    // ----- events (District, schema.org Event JSON-LD in the listing pages)

    private static final Pattern LD = Pattern.compile("<script[^>]*application/ld\\+json[^>]*>(.*?)</script>", Pattern.DOTALL);

    private static List<Item> events(LocalDate today) throws Exception {
        Map<String, Item> byName = new HashMap<>();
        Instant now = Instant.now();
        for (String url : DISTRICT) {
            String html = Http.get(url, 1_000_000);
            Matcher m = LD.matcher(html);
            while (m.find()) {
                Object parsed;
                try { parsed = new org.json.JSONTokener(m.group(1).trim()).nextValue(); } catch (Exception e) { continue; }
                JSONArray list = parsed instanceof JSONArray ? (JSONArray) parsed
                        : ((JSONObject) parsed).optJSONArray("itemListElement") != null ? ((JSONObject) parsed).getJSONArray("itemListElement")
                        : new JSONArray().put(parsed);
                for (int i = 0; i < list.length(); i++) {
                    JSONObject e = list.optJSONObject(i);
                    if (e == null) continue;
                    if (e.has("item")) e = e.optJSONObject("item");
                    if (e == null || !e.optString("@type").contains("Event")) continue;
                    Item it = event(e, today, now);
                    if (it != null) byName.putIfAbsent((String) it.row[1], it);
                }
            }
        }
        // Every big show, and at most three smaller ones (the soonest).
        List<Item> big = new ArrayList<>(), small = new ArrayList<>();
        for (Item it : byName.values()) (((String) it.row[0]).startsWith("BIG") ? big : small).add(it);
        small.sort((a, b) -> a.date.compareTo(b.date));
        big.addAll(small.subList(0, Math.min(3, small.size())));
        return big;
    }

    /** "KARNATAKA TRADE PROMOTION ORGANISATION" -> "KTPO"; other all-caps names in title case. */
    private static String tidy(String venue) {
        if (venue.toUpperCase(Locale.ROOT).contains("TRADE PROMOTION")) return "KTPO";
        if (!venue.equals(venue.toUpperCase(Locale.ROOT))) return venue;
        StringBuilder out = new StringBuilder();
        for (String w : venue.toLowerCase(Locale.ROOT).split(" ")) {
            if (w.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return out.toString();
    }

    private static Item event(JSONObject e, LocalDate today, Instant now) {
        try {
            Instant start = Instant.parse(e.getString("startDate"));
            Instant end = e.has("endDate") ? Instant.parse(e.getString("endDate")) : start;
            if (end.toEpochMilli() - start.toEpochMilli() > 2L * 86400_000L) return null;   // a weekly bar night, not an event
            ZonedDateTime when = start.atZone(IST);
            LocalDate date = when.toLocalDate();
            if (date.isBefore(today)) return null;
            String name = e.getString("name").replaceAll("\\s*\\|.*$", "").replaceAll("\\s+", " ").trim();   // "Artist | City" -> "Artist"
            JSONObject loc = e.optJSONObject("location");
            String venue = tidy(loc == null ? "" : loc.optString("name").replaceAll("\\s*[|,].*$", "").trim());
            String locality = loc == null || loc.optJSONObject("address") == null ? "" : loc.optJSONObject("address").optString("addressLocality");
            if (!locality.isEmpty() && !locality.toLowerCase(Locale.ROOT).startsWith("beng") && !locality.toLowerCase(Locale.ROOT).startsWith("bang")) return null;
            JSONObject offer = e.optJSONObject("offers");
            if (offer == null && e.optJSONArray("offers") != null) offer = e.getJSONArray("offers").optJSONObject(0);
            double price = offer == null ? 0 : offer.optDouble("price", 0);
            boolean big = BIG_VENUE.matcher(venue).find() || name.toLowerCase(Locale.ROOT).contains("tour") || price >= 2500;
            long days = java.time.temporal.ChronoUnit.DAYS.between(today, date);
            if (days > (big ? 183 : 42)) return null;
            if (!big && (days > 14 || price < 999)) return null;   // small club nights would crowd the card

            String ticketsL = "TICKETS", ticketsV = price > 0 ? "From ₹" + String.format(Locale.US, "%,.0f", price) : "Free";
            String availability = offer == null ? "" : offer.optString("availability");
            if (availability.endsWith("SoldOut")) ticketsV = "Sold out";
            String validFrom = offer == null ? "" : offer.optString("validFrom");
            if (!validFrom.isEmpty()) {
                Instant sale = Instant.parse(validFrom);
                // District stamps validFrom with the page's own time; only a sale hours away is a real ticket launch.
                if (sale.isAfter(now.plusSeconds(6 * 3600))) {
                    ticketsL = "ON SALE";
                    ticketsV = DAY.format(sale.atZone(IST)) + " " + TIME.format(sale.atZone(IST));
                }
            }
            Item it = new Item();
            it.date = date;
            // The time goes up into the label, so the stats stay short: WHEN / WHERE / TICKETS.
            String label = (big ? "BIG SHOW" : "LIVE") + " · " + in(days).toUpperCase(Locale.ROOT) + " · "
                    + TIME.format(when).replace(":00", "");
            it.row = new Object[]{label, name, "", "WHEN", DAY.format(when), "WHERE", venue, ticketsL, ticketsV, EVENT};
            return it;
        } catch (Exception ex) {
            return null;
        }
    }

    // ----- films (Wikipedia "List of Hindi/American films of <year>", ranked by pageviews)

    private static final Map<String, Integer> MON = new HashMap<>();
    static {
        String[] m = {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
        for (int i = 0; i < m.length; i++) MON.put(m[i], i + 1);
    }
    private static final Pattern CELL = Pattern.compile("<t[dh]([^>]*)>(.*?)</t[dh]>", Pattern.DOTALL);
    private static final Pattern ROWSPAN = Pattern.compile("rowspan=\"?(\\d+)");
    private static final Pattern TITLE = Pattern.compile("<i>\\s*<a href=\"/wiki/([^\"#]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);

    static final class Film {
        LocalDate date;
        String article, title, studio;
        long views;
    }

    private static List<Item> films(LocalDate today) throws Exception {
        LocalDate end = today.plusDays(28);
        List<Item> out = new ArrayList<>();
        // Bollywood: the top 3 with 50k+ views. Hollywood in cinemas: the top 4 with 150k+. OTT: the top 2 with 50k+.
        List<Film> hindi = rank(list("List of Hindi films of %d", today, end));
        List<Film> american = rank(list("List of American films of %d", today, end));
        int b = 0, h = 0, o = 0;
        for (Film f : hindi) if (b < 3 && f.views >= 50_000) { out.add(film(f, "BOLLYWOOD", "IN CINEMAS", BOLLY, today)); b++; }
        for (Film f : american) {
            String ott = null;
            for (String s : OTT) if (f.studio.contains(s)) { ott = s.equals("Amazon MGM") ? "Prime Video" : s; break; }
            if (ott == null && h < 3 && f.views >= 150_000) { out.add(film(f, "HOLLYWOOD", "IN CINEMAS", HOLLY, today)); h++; }
            else if (ott != null && o < 2 && f.views >= 50_000) { out.add(film(f, "OTT · " + ott.toUpperCase(Locale.ROOT), "STREAMING", STREAM, today)); o++; }
        }
        return out;
    }

    private static Item film(Film f, String label, String whereL, int accent, LocalDate today) {
        Item it = new Item();
        it.date = f.date;
        long days = java.time.temporal.ChronoUnit.DAYS.between(today, f.date);
        String buzz = f.views >= 1_000_000 ? String.format(Locale.US, "%.1fM", f.views / 1e6) : (f.views / 1000) + "K";
        it.row = new Object[]{label, f.title, "", "RELEASE", DAY.format(f.date), whereL, in(days), "BUZZ", buzz + " views", accent};
        return it;
    }

    private static List<Film> list(String pageFormat, LocalDate from, LocalDate to) throws Exception {
        List<Film> out = new ArrayList<>();
        for (int year = from.getYear(); year <= to.getYear(); year++) {
            String page = String.format(Locale.US, pageFormat, year);
            String url = "https://en.wikipedia.org/w/api.php?action=parse&prop=text&format=json&formatversion=2&page="
                    + URLEncoder.encode(page, "UTF-8");
            String html = new JSONObject(Http.get(url, 4_000_000)).getJSONObject("parse").getString("text");
            for (Film f : parse(html, year)) if (!f.date.isBefore(from) && !f.date.isAfter(to)) out.add(f);
        }
        return out;
    }

    /** The release tables: month and day cells span several rows, so rowspans are carried down. */
    static List<Film> parse(String html, int year) throws Exception {
        List<Film> out = new ArrayList<>();
        int at = 0;
        while ((at = html.indexOf("<table class=\"wikitable", at)) >= 0) {
            int close = html.indexOf("</table>", at);
            if (close < 0) break;
            String table = html.substring(at, close);
            at = close;
            Map<Integer, Object[]> carry = new HashMap<>();   // column -> {cell html, rows left}
            for (String row : table.split("<tr")) {
                List<String> line = new ArrayList<>();
                Matcher c = CELL.matcher(row);
                int col = 0;
                boolean more = c.find();
                while (true) {
                    Object[] held = carry.get(col);
                    if (held != null && (int) held[1] > 0) {
                        line.add((String) held[0]);
                        held[1] = (int) held[1] - 1;
                        col++;
                        continue;
                    }
                    if (!more) break;
                    Matcher rs = ROWSPAN.matcher(c.group(1));
                    int span = rs.find() ? Integer.parseInt(rs.group(1)) : 1;
                    line.add(c.group(2));
                    if (span > 1) carry.put(col, new Object[]{c.group(2), span - 1});
                    col++;
                    more = c.find();
                }
                if (line.size() < 3) continue;
                String mon = text(line.get(0)).toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
                String day = text(line.get(1)).replaceAll("\\D", "");
                if (mon.length() < 3 || !MON.containsKey(mon.substring(0, 3)) || day.isEmpty()) continue;
                Matcher t = TITLE.matcher(line.get(2));
                if (!t.find()) continue;   // no article of its own: not a film anyone is waiting for
                Film f = new Film();
                f.date = LocalDate.of(year, MON.get(mon.substring(0, 3)), Integer.parseInt(day));
                f.article = URLDecoder.decode(t.group(1), "UTF-8");
                f.title = text(t.group(2));
                f.studio = line.size() > 3 ? text(line.get(3)) : "";
                out.add(f);
            }
        }
        return out;
    }

    /** Wikipedia pageviews over the last 30 days, paced, most viewed first. */
    private static List<Film> rank(List<Film> films) {
        LocalDate end = LocalDate.now(IST).minusDays(1), start = end.minusDays(29);
        DateTimeFormatter f = DateTimeFormatter.BASIC_ISO_DATE;
        for (Film film : films) {
            for (long wait : new long[]{300, 4000, 12000}) {
                try {
                    Thread.sleep(wait);
                    String url = "https://wikimedia.org/api/rest_v1/metrics/pageviews/per-article/en.wikipedia.org/all-access/user/"
                            + URLEncoder.encode(film.article, "UTF-8").replace("+", "%20") + "/daily/" + f.format(start) + "/" + f.format(end);
                    JSONArray items = new JSONObject(Http.get(url)).getJSONArray("items");
                    long sum = 0;
                    for (int i = 0; i < items.length(); i++) sum += items.getJSONObject(i).optLong("views");
                    film.views = sum;
                    break;
                } catch (Exception e) {
                    if (e.getMessage() != null && e.getMessage().contains("404")) break;   // no views yet
                }
            }
        }
        films.sort((a, b) -> Long.compare(b.views, a.views));
        return films;
    }

    private static String text(String html) {
        return html.replaceAll("<sup.*?</sup>", "").replaceAll("<[^>]+>", " ").replace("&amp;", "&").replace("&#39;", "'")
                .replace("&nbsp;", " ").replaceAll("\\s+", " ").trim();
    }

    private static String in(long days) {
        if (days <= 0) return "Today";
        if (days == 1) return "Tomorrow";
        if (days < 14) return "in " + days + " days";
        return "in " + (days / 7) + " weeks";
    }
}
