package com.adarsh.f1hub;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** The one place that talks HTTP: short timeouts, a size cap, redirects followed, any non-200 an exception. */
final class Http {
    private static final String USER_AGENT = "Mozilla/5.0 (Android TV) F1Hub/1.0 (personal TV home screen)";
    private static final int DEFAULT_CAP = 2_000_000;

    private Http() {}

    static String get(String url) throws Exception {
        return get(url, DEFAULT_CAP);
    }

    /** Reads at most maxBytes: an RSS feed or a 500 KB page only needs its first part. */
    static String get(String url, int maxBytes) throws Exception {
        return read(open(url), maxBytes);
    }

    static String post(String url, String json) throws Exception {
        HttpURLConnection c = open(url);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = c.getOutputStream()) { out.write(json.getBytes("UTF-8")); }
        return read(c, DEFAULT_CAP);
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", USER_AGENT);
        return c;
    }

    private static String read(HttpURLConnection c, int max) throws Exception {
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < max) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
