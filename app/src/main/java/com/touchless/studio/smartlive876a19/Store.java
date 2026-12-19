package com.touchless.studio.smartlive876a19;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Meetings on disk: one JSON file each, with its audio beside it, in the app's private storage. */
final class Store {

    /** What a list row needs. */
    static final class Meta {
        String id = "", title = "";
        long startedAt, durationMs;
        int insights, checks;
        boolean hasAudio;
    }

    interface ListCallback {
        void onList(ArrayList<Meta> metas);
    }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedHashMap<String, Meeting> CACHE = new LinkedHashMap<>();

    private Store() {}

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "meetings");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File file(Context c, String id) {
        return new File(dir(c), id + ".json");
    }

    static File audioFile(Context c, String id) {
        return new File(dir(c), id + ".m4a");
    }

    /** Main thread. The file is written in the background, whole, then swapped in. */
    static void save(Context c, Meeting m) {
        final String json;
        try {
            json = m.toJson().toString();
        } catch (Exception e) {
            return;
        }
        m.dirty = false;
        remember(m);
        final File target = file(c, m.id);
        final File tmp = new File(dir(c), m.id + ".tmp");
        IO.execute(() -> {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } catch (IOException e) {
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(target)) tmp.delete();
        });
    }

    private static void remember(Meeting m) {
        CACHE.remove(m.id);
        CACHE.put(m.id, m);
        while (CACHE.size() > 4) CACHE.remove(CACHE.keySet().iterator().next());
    }

    /** Main thread. The same object comes back while it is in memory, so screens and background jobs share it. */
    static Meeting get(Context c, String id) {
        if (id == null || id.isEmpty()) return null;
        Meeting m = CACHE.get(id);
        if (m != null) return m;
        flush();
        m = read(file(c, id));
        if (m != null) remember(m);
        return m;
    }

    static Meeting read(File f) {
        try {
            return Meeting.fromJson(new JSONObject(readText(f)));
        } catch (Exception e) {
            return null;
        }
    }

    private static String readText(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Every saved meeting except skipId, newest first; the answer comes on the main thread. */
    static void list(Context c, final String skipId, final ListCallback callback) {
        final File d = dir(c);
        IO.execute(() -> {
            final ArrayList<Meta> out = new ArrayList<>();
            File[] files = d.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.getName().endsWith(".json")) continue;
                    Meeting m = read(f);
                    if (m == null || m.id.isEmpty() || m.id.equals(skipId)) continue;
                    Meta x = new Meta();
                    x.id = m.id;
                    x.title = m.title;
                    x.startedAt = m.startedAt;
                    x.durationMs = m.durationMs;
                    x.insights = m.insightTotal();
                    x.checks = m.checkTotal();
                    x.hasAudio = m.hasAudio;
                    out.add(x);
                }
            }
            Collections.sort(out, (a, b) -> Long.compare(b.startedAt, a.startedAt));
            MAIN.post(() -> callback.onList(out));
        });
    }

    static void delete(Context c, String id) {
        CACHE.remove(id);
        final File json = file(c, id), audio = audioFile(c, id);
        IO.execute(() -> {
            json.delete();
            audio.delete();
        });
    }

    /** Waits until everything queued so far is on disk. */
    static void flush() {
        try {
            IO.submit(() -> { }).get(5, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }
}
