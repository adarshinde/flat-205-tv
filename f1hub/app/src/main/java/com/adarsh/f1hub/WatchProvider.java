package com.adarsh.f1hub;


import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Year;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Read-only feed for the launcher's "watch next" strip: recent, well-rated titles that are streaming now on the
 * apps on this TV in India, in three lists: English movies, anime, and English dramas for adults. Data from
 * JustWatch's public GraphQL endpoint (no key). The filters are deliberately simple (v1): IMDb score and vote
 * floors, genre/age-rating rules. Cached for 6 hours. The launcher itself stays offline.
 */
public class WatchProvider extends TileProvider {
    private static final String[] COLS = {"tag", "tag_color", "title", "source", "meta"};
    private static final int PER_LIST = 4;
    // Netflix, Prime Video, JioHotstar, Apple TV+, Crunchyroll, Sony Liv, Zee5
    private static final String[] PACKAGES = {"nfx", "amp", "hst", "atp", "cru", "sns", "zee5"};
    private static final String[] ENGLISH_COUNTRIES = {"US", "GB", "CA", "AU", "IE"};
    private static final String[] PLATFORM_ORDER = {"Netflix", "JioHotstar", "Amazon Prime Video", "Apple TV", "Crunchyroll", "Sony Liv", "Zee5"};

    private static final String QUERY = "query Q($country: Country!, $language: Language!, $filter: TitleFilter, $first: Int!) "
            + "{ popularTitles(country: $country, filter: $filter, first: $first, sortBy: POPULAR, sortRandomSeed: 0) { edges { node "
            + "{ objectType content(country: $country, language: $language) { title originalReleaseYear genres { shortName } "
            + "scoring { imdbScore imdbVotes } ageCertification } offers(country: $country, platform: WEB) "
            + "{ monetizationType package { clearName } } } } } }";

    private TileCache tile;

    @Override public boolean onCreate() {
        // What is popular on streaming apps changes by the day: 12 hours.
        tile = new TileCache(getContext(), "watch", WatchProvider::build, () -> 12L * 3600_000L, "com.adarsh.f1hub.watch");
        return true;
    }

    @Override String[] columns() { return COLS; }

    @Override List<Object[]> rows() {
        return tile.get();
    }

    private static List<Object[]> build() throws Exception {
        int year = Year.now().getValue();
        List<Object[]> movies = pick("MOVIE", 0xFFFFB020, new String[]{"MOVIE"}, null, ENGLISH_COUNTRIES, null, year - 1, 7.0, 20000, false);
        List<Object[]> anime = pick("ANIME", 0xFFFF5C8A, new String[]{"SHOW", "MOVIE"}, new String[]{"ani"}, new String[]{"JP"}, null, year - 2, 7.5, 3000, false);
        List<Object[]> drama = pick("DRAMA", 0xFF2EC4B6, new String[]{"SHOW"}, new String[]{"drm"}, ENGLISH_COUNTRIES,
                new String[]{"fml", "ani", "rly"}, year - 1, 7.2, 5000, true);
        // Interleave so each turn of the strip changes category.
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < PER_LIST; i++) {
            if (i < movies.size()) out.add(movies.get(i));
            if (i < anime.size()) out.add(anime.get(i));
            if (i < drama.size()) out.add(drama.get(i));
        }
        return out;
    }

    /**
     * One category: JustWatch's popular titles on our apps, then the score/votes floors, then (for adult drama) an
     * age-rating rule that leaves out everything rated for kids and teens. Best IMDb score first.
     */
    private static List<Object[]> pick(String tag, int tagColor, String[] types, String[] genres, String[] countries,
                                       String[] excludeGenres, int minYear, double minScore, int minVotes, boolean adultOnly) throws Exception {
        JSONObject filter = new JSONObject();
        filter.put("objectTypes", new JSONArray(types));
        filter.put("packages", new JSONArray(PACKAGES));
        filter.put("productionCountries", new JSONArray(countries));
        filter.put("releaseYear", new JSONObject().put("min", minYear));
        if (genres != null) filter.put("genres", new JSONArray(genres));
        if (excludeGenres != null) filter.put("excludeGenres", new JSONArray(excludeGenres));
        JSONObject vars = new JSONObject().put("country", "IN").put("language", "en").put("first", 40).put("filter", filter);
        JSONObject body = new JSONObject().put("query", QUERY).put("variables", vars);
        JSONArray edges = new JSONObject(Http.post("https://apis.justwatch.com/graphql", body.toString()))
                .getJSONObject("data").getJSONObject("popularTitles").getJSONArray("edges");

        class Hit { double score; Object[] row; }
        List<Hit> hits = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < edges.length(); i++) {
            JSONObject node = edges.getJSONObject(i).getJSONObject("node");
            JSONObject c = node.getJSONObject("content");
            JSONObject sc = c.optJSONObject("scoring");
            if (sc == null || sc.isNull("imdbScore") || sc.isNull("imdbVotes")) continue;
            double score = sc.getDouble("imdbScore");
            if (score < minScore || sc.getInt("imdbVotes") < minVotes) continue;
            String cert = c.isNull("ageCertification") ? "" : c.optString("ageCertification", "");
            if (adultOnly && !(cert.isEmpty() || cert.equals("A") || cert.startsWith("UA16") || cert.startsWith("UA18"))) continue;
            String platform = platform(node.getJSONArray("offers"));
            if (platform == null) continue;                       // not streaming on one of our apps
            String title = c.getString("title");
            if (!seen.add(title.toLowerCase(Locale.ROOT))) continue;
            Hit h = new Hit();
            h.score = score;
            h.row = new Object[]{tag, tagColor, title + " (" + c.optInt("originalReleaseYear") + ")",
                    platform + "  ·  ★" + String.format(Locale.US, "%.1f", score), meta(c.getJSONArray("genres"), cert)};
            hits.add(h);
        }
        hits.sort((x, y) -> Double.compare(y.score, x.score));
        List<Object[]> out = new ArrayList<>();
        for (Hit h : hits) if (out.size() < PER_LIST) out.add(h.row);
        return out;
    }

    private static String platform(JSONArray offers) throws Exception {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < offers.length(); i++) {
            JSONObject o = offers.getJSONObject(i);
            String type = o.optString("monetizationType");
            if (type.equals("FLATRATE") || type.equals("FREE")) names.add(o.getJSONObject("package").getString("clearName"));
        }
        for (String p : PLATFORM_ORDER) if (names.contains(p)) return p.equals("Amazon Prime Video") ? "Prime Video" : p;
        return null;
    }

    private static String meta(JSONArray genres, String cert) throws Exception {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (int i = 0; i < genres.length() && n < 2; i++) {
            String g = genreName(genres.getJSONObject(i).getString("shortName"));
            if (g == null) continue;
            if (n++ > 0) sb.append(" · ");
            sb.append(g);
        }
        if (!cert.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(cert);
        return sb.toString();
    }

    private static String genreName(String s) {
        switch (s) {
            case "act": return "Action";
            case "scf": return "Sci-Fi";
            case "drm": return "Drama";
            case "crm": return "Crime";
            case "trl": return "Thriller";
            case "hrr": return "Horror";
            case "cmy": return "Comedy";
            case "rma": return "Romance";
            case "fnt": return "Fantasy";
            case "ani": return "Animation";
            case "wsn": return "Western";
            case "hst": return "History";
            case "spt": return "Sport";
            case "war": return "War";
            case "mus": return "Music";
            case "doc": return "Documentary";
            default: return null;
        }
    }


}
