package com.freedooom.tv;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Freedooom desktop engine entry point.
 *
 * Runs the unmodified version-9 Java engine (BackendResolver, StreamBackend, StreamSniffer, ParallelRangeFetcher,
 * CatalogRecommender, ...) as a loopback-only service for the Electron shell:
 *   - /lib/...   the dynamic library endpoints the TV served from shouldInterceptRequest()
 *   - /cmd       commands (freedooom:// navigations, player events, dialog answers)
 *   - /p/, /h/   the playback proxy that mpv reads through (parallel HTTP ranges, HLS header injection)
 * Events for the shell are written to stdout as one JSON object per line; logs go to stderr.
 */
public final class DesktopMain {
    private static final PrintStream OUT = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, StandardCharsets.UTF_8);
    private static final PrintStream ERR = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.err), true, StandardCharsets.UTF_8);
    private static final Object EMIT_LOCK = new Object();

    static volatile int port;
    static String token;

    public static void main(String[] args) throws Exception {
        String dataDir = null, assetsDir = null;
        for (int i = 0; i + 1 < args.length; i += 2) {
            if ("--data".equals(args[i])) dataDir = args[i + 1];
            else if ("--assets".equals(args[i])) assetsDir = args[i + 1];
        }
        if (dataDir == null || assetsDir == null) {
            ERR.println("usage: DesktopMain --data <dir> --assets <dir>");
            System.exit(2);
        }
        File data = new File(dataDir);
        data.mkdirs();
        byte[] raw = new byte[18];
        new SecureRandom().nextBytes(raw);
        token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        Prefs prefs = new Prefs(new File(data, "playback.json"));
        DesktopController controller = new DesktopController(prefs, new File(assetsDir), new File(data, "cache"));
        StreamProxy proxy = new StreamProxy();
        controller.attachProxy(proxy);

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 64);
        AtomicInteger seq = new AtomicInteger(1);
        ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "freedooom-http-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(pool);
        server.createContext("/lib/", ex -> guarded(ex, () -> handleLibrary(ex, controller)));
        server.createContext("/cmd", ex -> guarded(ex, () -> handleCommand(ex, controller)));
        server.createContext("/p/", proxy::handleProgressive);
        server.createContext("/h/", proxy::handleHls);
        server.start();
        port = server.getAddress().getPort();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { controller.shutdown(); } catch (Throwable ignored) {}
            prefs.flush();
        }));

        Map<String, Object> ready = new LinkedHashMap<>();
        ready.put("event", "ready");
        ready.put("port", port);
        ready.put("token", token);
        emit(ready);
        log("Engine ready on 127.0.0.1:" + port + " (v9 2.0-4k-turbo engine)");
        controller.startInit();

        // Exit when the shell goes away (stdin closes).
        Thread watchdog = new Thread(() -> {
            try {
                InputStream in = System.in;
                byte[] buf = new byte[256];
                while (in.read(buf) >= 0) { /* ignore */ }
            } catch (IOException ignored) {}
            log("Shell closed stdin; shutting down");
            try { controller.shutdown(); } catch (Throwable ignored) {}
            prefs.flush();
            Runtime.getRuntime().halt(0);
        }, "freedooom-stdin");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    interface IoAction { void run() throws IOException; }

    private static void guarded(HttpExchange ex, IoAction action) throws IOException {
        try {
            String supplied = ex.getRequestHeaders().getFirst("X-Fd-Token");
            if (supplied == null || !constantTimeEquals(supplied, token)) {
                ex.sendResponseHeaders(403, -1);
                return;
            }
            action.run();
        } catch (Throwable t) {
            log("HTTP handler error " + ex.getRequestURI().getPath() + ": " + t);
            try { ex.sendResponseHeaders(500, -1); } catch (IOException ignored) {}
        } finally {
            ex.close();
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) return false;
        int r = 0;
        for (int i = 0; i < a.length(); i++) r |= a.charAt(i) ^ b.charAt(i);
        return r == 0;
    }

    static Map<String, String> query(String rawQuery) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return out;
        for (String part : rawQuery.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            String v = eq < 0 ? "" : part.substring(eq + 1);
            try {
                k = URLDecoder.decode(k, "UTF-8");
                v = URLDecoder.decode(v, "UTF-8");
            } catch (Exception ignored) {}
            if (!out.containsKey(k)) out.put(k, v);
        }
        return out;
    }

    private static void handleLibrary(HttpExchange ex, DesktopController c) throws IOException {
        String path = ex.getRequestURI().getRawPath().substring("/lib/".length());
        Map<String, String> q = query(ex.getRequestURI().getRawQuery());
        String body = c.libraryRequest(path, q);
        if (body == null) {
            ex.sendResponseHeaders(404, -1);
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String type = path.endsWith(".json") || "recommendations".equals(path) || "similar".equals(path)
            || "providers".equals(path) || "progress".equals(path) || "sites".equals(path)
            ? "application/json; charset=utf-8" : "text/plain; charset=utf-8";
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
        }
    }

    private static void handleCommand(HttpExchange ex, DesktopController c) throws IOException {
        byte[] in = readAll(ex.getRequestBody(), 4 * 1024 * 1024);
        Map<String, Object> cmd = MiniJson.asObject(MiniJson.parse(new String(in, StandardCharsets.UTF_8)));
        String reply = cmd == null ? "{}" : c.command(cmd);
        byte[] bytes = (reply != null ? reply : "{}").getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > max) throw new IOException("body too large");
        }
        return out.toByteArray();
    }

    static String readText(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** Sends one event object to the Electron shell. */
    static void emit(Map<String, Object> event) {
        String line = MiniJson.stringify(event);
        synchronized (EMIT_LOCK) {
            OUT.print(line);
            OUT.print('\n');
            OUT.flush();
        }
    }

    static Map<String, Object> event(String name, Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event", name);
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    /** One entry for the activity log, which the shell keeps and uploads (electron/activity.js). */
    static void activity(String kind, String message, Object... kv) {
        Map<String, Object> data = event("", kv);
        data.remove("event");
        emit(event("activity", "kind", kind, "message", message, "data", data));
    }

    static String stack(Throwable t) {
        java.io.StringWriter out = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

    static void log(String msg) {
        ERR.println("[engine " + java.time.LocalTime.now().withNano(0) + "] " + msg);
    }
}
