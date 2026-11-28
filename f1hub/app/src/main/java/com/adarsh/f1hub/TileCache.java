package com.adarsh.f1hub;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The cache behind every Home tile. Its job is to keep Home fast and the network quiet:
 *
 *   - Stale-while-revalidate: a read always answers at once from memory, or from disk after a restart. If the data is
 *     older than its TTL, one background refresh is started and the old data is served meanwhile. Only the very
 *     first read on a fresh install waits for the network.
 *   - A TTL per tile, chosen by how fast the data really changes (the caller passes a supplier, so it can follow
 *     market hours).
 *   - One refresh at a time across all tiles, on a single low-priority thread, so a cold start does not fire five
 *     parsers and five connections at once on a 1 GB TV.
 *   - No refresh while the TV is offline, and after a failure the next try waits RETRY_MS instead of hammering.
 *   - When a refresh brings new data, the tile's launcher box is told (ContentResolver.notifyChange) and updates
 *     at once, so the launcher does not need to poll.
 *
 * Rows are Object[] of String and Integer, saved as JSON under cacheDir/tiles.
 */
final class TileCache {
    interface Fetch { List<Object[]> run() throws Exception; }

    private static final long RETRY_MS = 5 * 60 * 1000;
    private static final long FIRST_LOAD_WAIT_S = 45;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "tile-refresh"));

    private final Context ctx;
    private final String key;
    private final Fetch fetch;
    private final LongSupplier ttlMs;
    private final Uri notifyUri;

    private List<Object[]> rows;       // guarded by this
    private long fetchedAt;
    private long failedAt;
    private boolean inFlight;

    TileCache(Context ctx, String key, Fetch fetch, LongSupplier ttlMs, String authority) {
        this.ctx = ctx.getApplicationContext();
        this.key = key;
        this.fetch = fetch;
        this.ttlMs = ttlMs;
        this.notifyUri = Uri.parse("content://" + authority + "/now");
    }

    /** The rows to show now: never blocks after the first successful fetch. */
    List<Object[]> get() {
        boolean firstLoad;
        synchronized (this) {
            if (rows == null) loadDisk();
            firstLoad = rows == null;
            if (!firstLoad) {
                long now = System.currentTimeMillis();
                if (now - fetchedAt > ttlMs.getAsLong() && !inFlight && now - failedAt > RETRY_MS && online()) refreshAsync();
                return rows;
            }
            if (inFlight || !online()) return new ArrayList<>();
            inFlight = true;
        }
        // Nothing cached anywhere: this one read waits for the network.
        Future<?> f = IO.submit(this::refreshNow);
        try { f.get(FIRST_LOAD_WAIT_S, TimeUnit.SECONDS); } catch (Exception ignored) { /* answers empty below */ }
        synchronized (this) { return rows == null ? new ArrayList<>() : rows; }
    }

    private void refreshAsync() {
        inFlight = true;
        IO.execute(this::refreshNow);
    }

    private void refreshNow() {
        try {
            List<Object[]> fresh = fetch.run();
            if (fresh == null || fresh.isEmpty()) throw new Exception("empty");
            synchronized (this) {
                rows = fresh;
                fetchedAt = System.currentTimeMillis();
                failedAt = 0;
                saveDisk();
            }
            ctx.getContentResolver().notifyChange(notifyUri, null);
        } catch (Exception e) {
            synchronized (this) { failedAt = System.currentTimeMillis(); }   // keep serving what we have
        } finally {
            synchronized (this) { inFlight = false; }
        }
    }

    private boolean online() {
        try {
            ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
            return cm != null && cm.getActiveNetwork() != null;
        } catch (RuntimeException e) {
            return true;
        }
    }

    // ----- disk

    private File file() {
        File dir = new File(ctx.getCacheDir(), "tiles");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, key + ".json");
    }

    private void loadDisk() {
        File f = file();
        if (!f.exists()) return;
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            JSONObject o = new JSONObject(out.toString("UTF-8"));
            JSONArray arr = o.getJSONArray("rows");
            List<Object[]> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONArray r = arr.getJSONArray(i);
                Object[] row = new Object[r.length()];
                for (int j = 0; j < row.length; j++) row[j] = r.get(j);
                list.add(row);
            }
            if (!list.isEmpty()) { rows = list; fetchedAt = o.getLong("t"); }
        } catch (Exception ignored) { /* a bad file is just a cache miss */ }
    }

    private void saveDisk() {
        try {
            JSONArray arr = new JSONArray();
            for (Object[] r : rows) {
                JSONArray row = new JSONArray();
                for (Object v : r) row.put(v);
                arr.put(row);
            }
            File tmp = new File(file().getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(new JSONObject().put("t", fetchedAt).put("rows", arr).toString().getBytes("UTF-8"));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file());
        } catch (Exception ignored) { /* memory still has it */ }
    }
}
