package com.adarsh.f1hub;


import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only feed for the launcher's AI news strip: only what is likely to matter. Two signals, nothing else:
 *   1. official announcements from the labs (OpenAI, Google DeepMind) in the last 3 days;
 *   2. AI stories on Hacker News with at least MIN_POINTS points in the last 48 hours, whose title is about AI.
 * Cached for 20 minutes. The launcher itself stays offline.
 */
public class NewsProvider extends TileProvider {
    private static final int MIN_POINTS = 200;
    private static final int MAX_ITEMS = 8;
    private static final String[] COLS = {"title", "source", "age", "url"};
    private static final String[] TERMS = {"OpenAI", "Anthropic", "Claude", "Gemini", "DeepMind", "LLM", "GPT", "DeepSeek",
            "Nvidia AI", "AI model", "AI agent", "Llama", "Mistral"};
    private static final Pattern AI_TITLE = Pattern.compile(
            "(?i)\\b(ai|a\\.i\\.|llms?|gpt\\S*|openai|anthropic|claude|gemini|deepmind|deepseek|llama|mistral|chatgpt|copilot|"
                    + "agents?|neural|transformer|model|models|nvidia|gpu|inference|reasoning|robot\\w*|alphafold|sora)\\b");
    private TileCache tile;

    @Override public boolean onCreate() {
        // Headlines move all day but nobody needs them to the minute: 30 minutes.
        tile = new TileCache(getContext(), "news", NewsProvider::build, () -> 30 * 60_000L, "com.adarsh.f1hub.news");
        return true;
    }

    @Override String[] columns() { return COLS; }

    @Override List<Object[]> rows() {
        return tile.get();
    }

    private static List<Object[]> build() {
        List<Item> official = new ArrayList<>();
        official.addAll(rss("https://openai.com/news/rss.xml", "OpenAI", 200000));
        official.addAll(rss("https://deepmind.google/blog/rss.xml", "DeepMind", 120000));
        official.sort((x, y) -> Long.compare(y.when, x.when));

        List<Item> hn = hackerNews();
        hn.sort((x, y) -> Integer.compare(y.points, x.points));

        List<Object[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Item i : official) if (out.size() < 3 && seen.add(key(i.title))) out.add(i.row(false));   // at most 3 official
        for (Item i : hn) if (out.size() < MAX_ITEMS && seen.add(key(i.title))) out.add(i.row(true));
        return out;
    }

    static class Item {
        String title, source, url;
        long when;
        int points;
        Object[] row(boolean hn) {
            String src = hn ? "HN ▲" + points : source;
            return new Object[]{title, src, ago(when), url};
        }
    }

    private static String key(String t) { return t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    private static String ago(long whenMs) {
        long m = Math.max(0, (System.currentTimeMillis() - whenMs) / 60000);
        if (m < 60) return m + "m ago";
        if (m < 60 * 24) return (m / 60) + "h ago";
        return (m / (60 * 24)) + "d ago";
    }

    private static List<Item> hackerNews() {
        List<Item> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        long since = System.currentTimeMillis() / 1000 - 48 * 3600;
        for (String term : TERMS) {
            try {
                String url = "https://hn.algolia.com/api/v1/search?tags=story&hitsPerPage=10&query=" + URLEncoder.encode(term, "UTF-8")
                        + "&numericFilters=" + URLEncoder.encode("points>" + MIN_POINTS + ",created_at_i>" + since, "UTF-8");
                JSONArray hits = new JSONObject(Http.get(url, 400000)).getJSONArray("hits");
                for (int i = 0; i < hits.length(); i++) {
                    JSONObject h = hits.getJSONObject(i);
                    String title = h.optString("title", "");
                    if (!AI_TITLE.matcher(title).find()) continue;            // matched only in the body: skip
                    if (!ids.add(h.getString("objectID"))) continue;
                    Item it = new Item();
                    it.title = title;
                    it.points = h.optInt("points");
                    it.when = h.optLong("created_at_i") * 1000;
                    it.url = h.optString("url", "https://news.ycombinator.com/item?id=" + h.getString("objectID"));
                    out.add(it);
                }
            } catch (Exception ignored) { /* one term failing leaves the rest */ }
        }
        return out;
    }

    private static final Pattern ITEM = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL);

    private static List<Item> rss(String url, String source, int maxBytes) {
        List<Item> out = new ArrayList<>();
        try {
            String xml = Http.get(url, maxBytes);
            Matcher m = ITEM.matcher(xml);
            long limit = System.currentTimeMillis() - 72L * 3600 * 1000;
            while (m.find() && out.size() < 6) {
                String body = m.group(1);
                String title = tag(body, "title");
                String date = tag(body, "pubDate");
                if (title.isEmpty() || date.isEmpty()) continue;
                long when = ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                if (when < limit) continue;
                Item it = new Item();
                it.title = title;
                it.source = source;
                it.when = when;
                it.url = tag(body, "link");
                out.add(it);
            }
        } catch (Exception ignored) { /* the other sources still show */ }
        return out;
    }

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("<" + name + "[^>]*>(.*?)</" + name + ">", Pattern.DOTALL).matcher(xml);
        if (!m.find()) return "";
        String v = m.group(1).trim();
        if (v.startsWith("<![CDATA[")) v = v.substring(9, v.length() - 3);
        return v.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").trim();
    }


}
