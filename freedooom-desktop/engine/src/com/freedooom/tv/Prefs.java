package com.freedooom.tv;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Desktop stand-in for Android's SharedPreferences("playback"): a flat string map persisted as JSON.
 * Writes are debounced and atomic (temp file + rename) like SharedPreferences.apply().
 */
final class Prefs {
    private final File file;
    private final Map<String, String> values = new LinkedHashMap<>();
    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "freedooom-prefs");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pending;

    Prefs(File file) {
        this.file = file;
        load();
    }

    private void load() {
        if (!file.isFile()) return;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(text));
            if (obj == null) return;
            synchronized (values) {
                for (Map.Entry<String, Object> e : obj.entrySet()) {
                    if (e.getValue() instanceof String) values.put(e.getKey(), (String) e.getValue());
                }
            }
        } catch (Exception e) {
            DesktopMain.log("Prefs: unreadable " + file + " (" + e + "), starting fresh");
        }
    }

    String getString(String key, String def) {
        synchronized (values) {
            String v = values.get(key);
            return v != null ? v : def;
        }
    }

    Editor edit() {
        return new Editor();
    }

    final class Editor {
        private final Map<String, String> puts = new LinkedHashMap<>();

        Editor putString(String key, String value) {
            puts.put(key, value);
            return this;
        }

        void apply() {
            synchronized (values) {
                for (Map.Entry<String, String> e : puts.entrySet()) {
                    if (e.getValue() == null) values.remove(e.getKey());
                    else values.put(e.getKey(), e.getValue());
                }
            }
            scheduleWrite();
        }
    }

    private synchronized void scheduleWrite() {
        if (pending != null && !pending.isDone()) return;
        pending = writer.schedule(this::writeNow, 250, TimeUnit.MILLISECONDS);
    }

    void flush() {
        writeNow();
    }

    private void writeNow() {
        String json;
        synchronized (values) {
            json = MiniJson.stringify(new LinkedHashMap<String, Object>(values));
        }
        synchronized (file) {
            try {
                File dir = file.getParentFile();
                if (dir != null) dir.mkdirs();
                File tmp = new File(file.getPath() + ".tmp");
                Files.write(tmp.toPath(), json.getBytes(StandardCharsets.UTF_8));
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicUnsupported) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                DesktopMain.log("Prefs: write failed " + e);
            }
        }
    }

    static List<Object> list(Object o) {
        return MiniJson.asArray(o);
    }
}
