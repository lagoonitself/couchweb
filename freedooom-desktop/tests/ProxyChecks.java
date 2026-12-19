package com.freedooom.tv;

import com.sun.net.httpserver.HttpServer;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.List;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercise range ordering, seek offsets and HLS rewrites with no external hosts. Run with -ea. */
public class ProxyChecks {
    private static byte[] read(String url, String range, int code) throws Exception {
        var c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setRequestProperty("Range", range);
        c.setReadTimeout(12000);
        assert c.getResponseCode() == code : c.getResponseCode();
        try (var in = c.getInputStream()) {
            return in.readAllBytes();
        } finally {
            c.disconnect();
        }
    }

    public static void main(String[] args) throws Exception {
        assert !ParallelRangeFetcher.shouldAccelerateUrl("https://pixeldrain.dev/api/file/example", -1L);
        assert !ParallelRangeFetcher.shouldAccelerateUrl("https://pixeldrain.com/api/file/example", -1L);
        // Route an R2-shaped hostname to this JVM's test origin only.
        var hosts = Files.createTempFile("proxy-hosts", ".txt");
        hosts.toFile().deleteOnExit();
        Files.writeString(hosts, "127.0.0.1 localhost fixture.r2.dev\n");
        if (System.getProperty("jdk.net.hosts.file") == null) System.setProperty("jdk.net.hosts.file", hosts.toString());
        if (!java.net.InetAddress.getByName("fixture.r2.dev").isLoopbackAddress()) throw new AssertionError("Fixture must resolve to loopback");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 32);
        var pool = Executors.newCachedThreadPool();
        var proxy = new StreamProxy();
        byte[] bytes = new byte[28 * 1024 * 1024 + 117];
        new Random(9).nextBytes(bytes);
        var requests = new AtomicInteger();
        var overlap = new CountDownLatch(2);
        var simultaneous = new AtomicInteger();
        server.setExecutor(pool);
        server.createContext("/p/", proxy::handleProgressive);
        server.createContext("/h/", proxy::handleHls);
        server.createContext("/video.mkv", ex -> {
            requests.incrementAndGet();
            long[] r = StreamProxy.parseRange(ex.getRequestHeaders().getFirst("Range"));
            int start = (int)r[0];
            int end = (int)(r[1] < 0 ? bytes.length - 1 : Math.min(bytes.length - 1, r[1]));
            if (start > 0 && overlap.getCount() > 0) {
                overlap.countDown();
                try {
                    if (overlap.await(3, TimeUnit.SECONDS)) simultaneous.incrementAndGet();
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + bytes.length);
            ex.sendResponseHeaders(206, end - start + 1);
            try (var out = ex.getResponseBody()) { out.write(bytes, start, end - start + 1); }
        });
        server.createContext("/index.m3u8", ex -> {
            byte[] data = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"secret.key\"\n#EXTINF:5,\nvideo.ts\n".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, data.length);
            try (var out = ex.getResponseBody()) { out.write(data); }
        });
        server.start();
        try {
            DesktopMain.port = server.getAddress().getPort();
            String base = "http://127.0.0.1:" + DesktopMain.port;
            String origin = "http://fixture.r2.dev:" + DesktopMain.port + "/video.mkv";
            assert ParallelRangeFetcher.isR2("https://bucket.account.r2.cloudflarestorage.com/a");
            assert !ParallelRangeFetcher.isR2("https://example.com/?host=fixture.r2.dev");
            var fetcher = new ParallelRangeFetcher(origin, Map.of(), 0, -1);
            assert fetcher.initialWorkersFor(bytes.length, 2) == ParallelRangeFetcher.DESKTOP_WORKERS;
            assert fetcher.initialWorkersFor(bytes.length, 90) == 4;
            var r2 = new StreamSniffer.StreamInfo(origin, Map.of(), 2160, 0, false, List.of("English"), List.of());
            var other = new StreamSniffer.StreamInfo("https://example.org/video.mkv", Map.of(), 2160, 0, false, List.of("English"), List.of());
            assert StreamSniffer.rankStreams(List.of(other, r2), "English", "English").streams.get(0) == r2;
            String movie = proxy.register(origin, Map.of(), false, false);
            assert Arrays.equals(read(movie, "bytes=0-", 206), bytes);
            assert simultaneous.get() >= 2 : "No overlapping HTTP ranges";
            int beforeSeek = requests.get();
            assert Arrays.equals(read(movie, "bytes=799993-5123456", 206), Arrays.copyOfRange(bytes, 799993, 5123457));
            assert requests.get() - beforeSeek > 1 : "Seek fell back to one socket";
            System.out.println("R2 fixture passed with concurrent ranges and cap " + ParallelRangeFetcher.DESKTOP_WORKERS);
            String hls = proxy.register(base + "/index.m3u8", Map.of(), true, false);
            String playlist = new String(read(hls, "bytes=0-", 200), StandardCharsets.UTF_8);
            String prefix = base + "/h/" + StreamProxy.sidOf(hls) + "/";
            assert playlist.contains("URI=\"" + prefix + StreamProxy.encodeUrl(base + "/secret.key") + ".key\"");
            assert playlist.contains(prefix + StreamProxy.encodeUrl(base + "/video.ts") + ".ts");
            System.out.println("Full and partial ranges matched byte for byte. Playlist key and segment URLs passed.");
        } finally {
            server.stop(0);
            pool.shutdownNow();
        }
    }
}
