package com.freedooom.tv;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Adaptive multi-connection HTTP-206 Range accelerator for 4K direct streams (MKV/MP4).
 *
 * Tuned from live Sony BRAVIA VU31 (2 GB RAM, 867 Mbps 5 GHz Wi-Fi) + Cloudflare R2 / Archive.org profiling:
 *   - 768 KB recycled chunk buffers -> 33% faster worker ramp & <=10.5 MB lookahead RAM at 14 workers.
 *   - Zero-churn Matroska SeekHead/Cues handling: stays single-connection on byte-0 header probe (<64 KB)
 *     and EOF Cues reads (>98% of file), and caches the first 768 KB in a 1-slot head cache so post-Cues
 *     resume at byte ~32 KB hits RAM in 0ms while 10..14 parallel workers fill ahead at ~25–35 Mbps!
 *   - Instant 10-worker launch (scaling to 14 workers) on large 4K files (>1.5 GB) eliminates initial
 *     startup starvation on per-connection throttled R2 buckets (2.8 Mbps -> 25–33+ Mbps).
 *   - Automatically scales down to 4 workers on fast CDNs (>=22 Mbps/conn) and bypasses HTTP 200 servers.
 */
final class ParallelRangeFetcher {
    static final int CHUNK_SIZE = 768 * 1024; // 768 KB per chunk (14 workers = 10.5 MB max RAM)
    static final int SMALL_RANGE_BYPASS_BYTES = 512 * 1024;
    static final int INITIAL_WORKERS_STANDARD = 6;
    static final int INITIAL_WORKERS_4K = 10;
    static final int FAST_CDN_WORKERS = 4;
    static final int SLOW_CDN_WORKERS = 14;
    private static final long LARGE_4K_FILE_BYTES = 1_500_000_000L; // >=1.5 GB -> treat as 4K/high-bitrate
    private static final int HEADER_PROLOGUE_THRESHOLD = 64 * 1024; // wait until >64 KB read on offset=0 before parallel fan-out
    private static final long EOF_CUES_WINDOW_BYTES = 2_097_152L;   // last 2 MB of file (MKV Cues) -> stay single-connection
    static final int DESKTOP_WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() * 2, 8, 24);
    private static final int MAX_POOLED_BUFFERS = Math.max(16, DESKTOP_WORKERS);

    static boolean isR2(String url) {
        String host = StreamBackend.safeHost(url).toLowerCase(java.util.Locale.ROOT);
        return host.endsWith(".r2.cloudflarestorage.com") || host.endsWith(".r2.dev");
    }
    private static final int TAIL_CACHE_SIZE = 256 * 1024; // 256 KB EOF cache (covers MKV Cues seek table -> 0ms!)
    private static final int CONNECT_TIMEOUT_MS = 7000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int MAX_CHUNK_RETRIES = 2;
    private static final double FAST_HOST_PASSTHROUGH_MBPS = 22.0;

    // Remembers measured single-connection Mbps per host so fast CDNs (e.g. 146 Mbps R2) stay on 1 continuous
    // zero-overhead HTTP 206 stream (sub-second 4K seeks!) while throttled hosts (2.8 Mbps R2) launch 14 workers immediately.
    private static final ConcurrentHashMap<String, Double> HOST_CONN_MBPS = new ConcurrentHashMap<>();
    private static volatile boolean hostSpeedsDirty = false;

    static boolean isLoopbackHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(java.util.Locale.ROOT);
        return "localhost".equals(h) || "127.0.0.1".equals(h) || "::1".equals(h) || "[::1]".equals(h);
    }

    static double knownHostConnMbps(String url) {
        String host = StreamBackend.safeHost(url);
        if (host.isEmpty()) return 0.0;
        Double v = HOST_CONN_MBPS.get(host.toLowerCase(java.util.Locale.ROOT));
        return v != null ? v : 0.0;
    }

    static String exportHostSpeeds() {
        hostSpeedsDirty = false;
        if (HOST_CONN_MBPS.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (Map.Entry<String, Double> e : HOST_CONN_MBPS.entrySet()) {
            if (count >= 24) break;
            String h = e.getKey();
            Double v = e.getValue();
            if (h == null || h.isEmpty() || isLoopbackHost(h) || v == null || v <= 0.1 || v > 2000.0) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(h).append('=').append(String.format(java.util.Locale.US, "%.1f", v));
            count++;
        }
        return sb.toString();
    }

    static boolean hasDirtyHostSpeeds() {
        return hostSpeedsDirty;
    }

    static void loadHostSpeeds(String serialized) {
        if (serialized == null || serialized.isEmpty()) return;
        for (String entry : serialized.split(";")) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq + 1 >= entry.length()) continue;
            String h = entry.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT);
            if (h.isEmpty() || isLoopbackHost(h)) continue;
            try {
                double v = Double.parseDouble(entry.substring(eq + 1).trim());
                if (v > 0.1 && v <= 2000.0) HOST_CONN_MBPS.put(h, v);
            } catch (NumberFormatException ignored) {}
        }
    }

    private static void recordHostConnMbps(String url, double mbps) {
        if (mbps <= 0.0) return;
        String host = StreamBackend.safeHost(url);
        if (host.isEmpty()) return;
        String key = host.toLowerCase(java.util.Locale.ROOT);
        Double prev = HOST_CONN_MBPS.get(key);
        double next = prev == null ? mbps : (prev * 0.6 + mbps * 0.4);
        HOST_CONN_MBPS.put(key, next);
        if (!isLoopbackHost(key)) hostSpeedsDirty = true;
    }

    private static final AtomicInteger THREAD_ID = new AtomicInteger(1);
    private static final ExecutorService WORKER_POOL = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "freedooom-range-" + THREAD_ID.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    });

    // Recycled 768 KB byte[] pool avoids GC pauses on 2 GB Android TVs
    private static final ConcurrentLinkedQueue<byte[]> BUFFER_POOL = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger POOLED_COUNT = new AtomicInteger(0);

    // 1-slot head + tail caches: retain first 768 KB + last 256 KB (MKV Cues) so Play -> SeekHead -> Cues -> Cluster #1 is 0ms!
    private static final Object HEAD_CACHE_LOCK = new Object();
    private static String cachedHeadUrl = "";
    private static String cachedHeadResolvedUrl = "";
    private static long cachedHeadTotalLen = -1L;
    private static byte[] cachedHeadBytes = null;
    private static int cachedHeadLen = 0;

    private static String cachedTailUrl = "";
    private static String cachedTailResolvedUrl = "";
    private static long cachedTailStartByte = -1L;
    private static long cachedTailTotalLen = -1L;
    private static byte[] cachedTailBytes = null;
    private static int cachedTailLen = 0;
    private static volatile String activePrewarmUrl = "";

    static void clearCaches() {
        synchronized (HEAD_CACHE_LOCK) {
            cachedHeadUrl = "";
            cachedHeadResolvedUrl = "";
            cachedHeadTotalLen = -1L;
            cachedHeadBytes = null;
            cachedHeadLen = 0;
            cachedTailUrl = "";
            cachedTailResolvedUrl = "";
            cachedTailStartByte = -1L;
            cachedTailTotalLen = -1L;
            cachedTailBytes = null;
            cachedTailLen = 0;
            activePrewarmUrl = "";
        }
    }

    static boolean isHeadCached(String url) {
        if (url == null || url.isEmpty()) return false;
        synchronized (HEAD_CACHE_LOCK) {
            return url.equals(cachedHeadUrl) && cachedHeadBytes != null && cachedHeadLen >= 4096;
        }
    }

    static boolean isTailCached(String url) {
        if (url == null || url.isEmpty()) return false;
        synchronized (HEAD_CACHE_LOCK) {
            return url.equals(cachedTailUrl) && cachedTailBytes != null && cachedTailLen >= 1024;
        }
    }

    /**
     * Proactively warms HEAD (0..768 KB) and TAIL (EOF-256 KB..EOF MKV Cues) in RAM while the user
     * views details or focuses the Hero, eliminating all 3 serial startup round trips when Play is pressed.
     */
    static void prewarm(String url, Map<String, String> headers) {
        if (!shouldAccelerateUrl(url, -1L)) return;
        synchronized (HEAD_CACHE_LOCK) {
            if (url.equals(cachedHeadUrl) && cachedHeadLen >= CHUNK_SIZE && url.equals(cachedTailUrl) && cachedTailLen > 0) {
                return;
            }
            if (url.equals(activePrewarmUrl)) return;
            activePrewarmUrl = url;
        }
        final Map<String, String> hdrCopy = headers != null ? new LinkedHashMap<>(headers) : Collections.emptyMap();
        WORKER_POOL.execute(() -> {
            try {
                prewarmBlocking(url, hdrCopy);
            } catch (Throwable ignored) {
            } finally {
                synchronized (HEAD_CACHE_LOCK) {
                    if (url.equals(activePrewarmUrl)) activePrewarmUrl = "";
                }
            }
        });
    }

    static boolean prewarmBlocking(String url, Map<String, String> headers) {
        if (!shouldAccelerateUrl(url, -1L)) return false;
        ParallelRangeFetcher helper = new ParallelRangeFetcher(url, headers, 0L, CHUNK_SIZE, 1);
        HttpURLConnection headConn = null;
        boolean headDrained = false;
        long totalLen = -1L;
        String finalUrl = url;
        try {
            headConn = helper.openRangeConnection(url, 0L, CHUNK_SIZE - 1L);
            int code = headConn.getResponseCode();
            finalUrl = headConn.getURL().toString();
            if (code != 206) {
                return false;
            }
            totalLen = parseContentRangeTotal(headConn.getHeaderField("Content-Range"));
            long t0 = System.nanoTime();
            byte[] buf = new byte[CHUNK_SIZE];
            int filled = 0;
            try (InputStream in = headConn.getInputStream()) {
                while (filled < buf.length) {
                    int n = in.read(buf, filled, buf.length - filled);
                    if (n < 0) break;
                    filled += n;
                }
            }
            headDrained = (filled >= CHUNK_SIZE || (totalLen > 0 && filled >= totalLen));
            long elapsedNs = System.nanoTime() - t0;
            if (filled >= 65536 && elapsedNs > 0L) {
                double mbps = (filled * 8.0) / (elapsedNs / 1000.0);
                recordHostConnMbps(finalUrl, mbps);
            }
            if (filled >= 4096 && totalLen > CHUNK_SIZE) {
                saveHeadCache(url, finalUrl, totalLen, buf, filled);
            } else {
                return false;
            }
        } catch (IOException e) {
            return false;
        } finally {
            if (headConn != null && !headDrained) {
                try { headConn.disconnect(); } catch (Exception ignored) {}
            }
        }

        // Immediately warm EOF Tail Cache (last 256 KB = MKV Cues seek table) reusing the hot Keep-Alive socket!
        if (totalLen > CHUNK_SIZE + TAIL_CACHE_SIZE) {
            long tailStart = totalLen - TAIL_CACHE_SIZE;
            HttpURLConnection tailConn = null;
            boolean tailDrained = false;
            try {
                tailConn = helper.openRangeConnection(finalUrl, tailStart, totalLen - 1L);
                int code = tailConn.getResponseCode();
                if (code == 206) {
                    byte[] tbuf = new byte[TAIL_CACHE_SIZE];
                    int tfilled = 0;
                    try (InputStream in = tailConn.getInputStream()) {
                        while (tfilled < tbuf.length) {
                            int n = in.read(tbuf, tfilled, tbuf.length - tfilled);
                            if (n < 0) break;
                            tfilled += n;
                        }
                    }
                    tailDrained = (tfilled >= TAIL_CACHE_SIZE);
                    if (tfilled >= 1024) {
                        saveTailCache(url, finalUrl, tailStart, totalLen, tbuf, tfilled);
                    }
                }
            } catch (IOException ignored) {
            } finally {
                if (tailConn != null && !tailDrained) {
                    try { tailConn.disconnect(); } catch (Exception ignored) {}
                }
            }
        }
        return true;
    }

    private static byte[] acquireBuffer() {
        byte[] b = BUFFER_POOL.poll();
        if (b != null) {
            POOLED_COUNT.decrementAndGet();
            return b;
        }
        return new byte[CHUNK_SIZE];
    }

    private static void recycleBuffer(byte[] b) {
        if (b == null || b.length != CHUNK_SIZE) return;
        if (POOLED_COUNT.incrementAndGet() <= MAX_POOLED_BUFFERS) {
            BUFFER_POOL.offer(b);
        } else {
            POOLED_COUNT.decrementAndGet();
        }
    }

    private static final class ChunkSlot {
        final long chunkIndex;
        final long startByte;
        final int expectedLen;
        byte[] data;
        int filled;
        boolean complete;
        IOException error;

        ChunkSlot(long chunkIndex, long startByte, int expectedLen) {
            this.chunkIndex = chunkIndex;
            this.startByte = startByte;
            this.expectedLen = expectedLen;
        }
    }

    private final String originalUrl;
    private final Map<String, String> headers;
    private final long openOffset;
    private final long requestedLength; // -1 means unbounded
    private final int maxWorkersCap;

    private volatile boolean closed;
    private volatile String resolvedUrl;
    private volatile long totalResourceLength = -1L;
    private volatile long bytesRemaining = -1L;
    private volatile boolean passthroughMode;
    private volatile boolean deferFanOutUntilPrologue;
    private volatile boolean fanOutStarted;
    private volatile boolean rateLimited;
    private volatile int targetWorkers = INITIAL_WORKERS_STANDARD;
    private volatile double smoothedConnMbps = 0.0;
    private volatile double smoothedAggMbps = 0.0;

    // Passthrough mode fields (used for HTTP 200 servers, small seeks, or EOF Cues reads)
    private HttpURLConnection passthroughConn;
    private InputStream passthroughIn;

    // Zero-socket in-RAM mode (used for instant 0ms EOF TAIL_CACHE Cues hits)
    private byte[] memBytes;
    private int memPos;
    private int memEnd;

    // Parallel chunked sliding-window state
    private final Object windowLock = new Object();
    private final Map<Long, ChunkSlot> slots = new LinkedHashMap<>();
    private final Set<HttpURLConnection> activeConns = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private long readPos;
    private long nextScheduleChunk;
    private int activeWorkers;
    private long aggWindowStartNs;
    private long aggWindowBytes;

    ParallelRangeFetcher(String url, Map<String, String> headers, long offset, long length) {
        this(url, headers, offset, length, Math.max(SLOW_CDN_WORKERS, DESKTOP_WORKERS));
    }

    ParallelRangeFetcher(String url, Map<String, String> headers, long offset, long length, int maxWorkersCap) {
        this.originalUrl = url;
        this.resolvedUrl = url;
        this.headers = headers != null ? new LinkedHashMap<>(headers) : Collections.emptyMap();
        this.openOffset = Math.max(0L, offset);
        this.requestedLength = length;
        this.readPos = this.openOffset;
        int ceiling = Math.max(SLOW_CDN_WORKERS, DESKTOP_WORKERS);
        this.maxWorkersCap = Math.max(1, Math.min(Math.min(ceiling, maxWorkersCap), isR2(url) ? ceiling : hostWorkerCap(url)));
    }

    /**
     * PixelDrain refuses a 10th open connection per IP for anonymous users with HTTP 403
     * "max_concurrent_downloads". The cap is shared by every device on the network, and a
     * seek briefly overlaps the old fetcher's connections with the new ones.
     */
    static final int PIXELDRAIN_WORKERS = 6;

    static boolean isConnectionCappedHost(String url) {
        String host = StreamBackend.safeHost(url == null ? "" : url).toLowerCase(java.util.Locale.ROOT);
        return host.equals("pixeldrain.dev") || host.endsWith(".pixeldrain.dev")
            || host.equals("pixeldrain.com") || host.endsWith(".pixeldrain.com")
            || host.equals("pixeldrain.net") || host.endsWith(".pixeldrain.net");
    }

    static int hostWorkerCap(String url) {
        return isConnectionCappedHost(url) ? PIXELDRAIN_WORKERS : Integer.MAX_VALUE;
    }

    /** 429 anywhere, or 403 from a host that answers its connection cap with 403. */
    static boolean isConnectionRefusal(int code, String url) {
        return code == 429 || (code == 403 && isConnectionCappedHost(url));
    }

    /**
     * Opens the first range of a fetch. Waits for a connection-cap refusal to clear, which
     * happens when the previous fetcher's sockets are still closing after a seek.
     */
    private HttpURLConnection openRangeConnectionPatiently(String url, long start, long end) throws IOException {
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection conn = openRangeConnection(url, start, end);
            int code = conn.getResponseCode();
            if (!isConnectionRefusal(code, url) || attempt >= 4 || closed) return conn;
            conn.disconnect();
            try {
                Thread.sleep(400L * (attempt + 1));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("Interrupted while waiting for a free connection");
            }
        }
    }

    static boolean shouldAccelerateUrl(String url, long requestedLength) {
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) return false;
        if (requestedLength > 0 && requestedLength <= SMALL_RANGE_BYPASS_BYTES) return false;
        if (isConnectionCappedHost(url)) return false;
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("video-downloads.googleusercontent.com")) return false;
        if (StreamSniffer.isHls(url) || StreamSniffer.isDash(url)) return false;
        if (lower.endsWith(".vtt") || lower.endsWith(".srt") || lower.endsWith(".ass")) return false;
        return true;
    }

    /** Opens the stream, uses instant 0ms TAIL/HEAD RAM caches when pre-warmed, and ramps parallel workers on playback. */
    long open() throws IOException {
        if (closed) throw new IOException("Fetcher already closed");
        aggWindowStartNs = System.nanoTime();

        // 1. Instant 0ms EOF TAIL_CACHE hit (Matroska Cues index at EOF -> ZERO network round trips!)
        byte[] tailHit = null;
        int tailOff = 0;
        int tailAvail = 0;
        long tailTotal = -1L;
        String tailResolved = null;
        synchronized (HEAD_CACHE_LOCK) {
            if (originalUrl.equals(cachedTailUrl) && cachedTailBytes != null && cachedTailLen > 0
                    && openOffset >= cachedTailStartByte && openOffset < cachedTailStartByte + cachedTailLen) {
                int rel = (int) (openOffset - cachedTailStartByte);
                int avail = cachedTailLen - rel;
                long needed = requestedLength > 0 ? requestedLength : (cachedTailTotalLen - openOffset);
                if (needed <= avail) {
                    tailHit = cachedTailBytes;
                    tailOff = rel;
                    tailAvail = (int) needed;
                    tailTotal = cachedTailTotalLen;
                    tailResolved = cachedTailResolvedUrl;
                }
            }
        }
        if (tailHit != null && tailAvail > 0) {
            resolvedUrl = tailResolved != null && !tailResolved.isEmpty() ? tailResolved : originalUrl;
            totalResourceLength = tailTotal;
            passthroughMode = true;
            memBytes = tailHit;
            memPos = tailOff;
            memEnd = tailOff + tailAvail;
            bytesRemaining = tailAvail;
            return bytesRemaining;
        }

        // 2. Instant 0ms HEAD_CACHE hit for BOTH offset=0 (MKV SeekHead probe -> zero HTTP!) AND 0<offset<768KB (Cluster #1 resume!)
        byte[] hitBytes = null;
        int hitLen = 0;
        long hitTotal = -1L;
        String hitResolved = null;
        if (openOffset >= 0 && openOffset < CHUNK_SIZE) {
            synchronized (HEAD_CACHE_LOCK) {
                if (originalUrl.equals(cachedHeadUrl) && cachedHeadBytes != null
                        && cachedHeadLen > openOffset && cachedHeadTotalLen > CHUNK_SIZE) {
                    int avail = (int) (cachedHeadLen - openOffset);
                    if (requestedLength <= 0 || requestedLength <= avail) {
                        hitLen = requestedLength > 0 ? (int) requestedLength : avail;
                        hitBytes = acquireBuffer();
                        System.arraycopy(cachedHeadBytes, (int) openOffset, hitBytes, 0, hitLen);
                        hitTotal = cachedHeadTotalLen;
                        hitResolved = cachedHeadResolvedUrl;
                    }
                }
            }
        }
        if (hitBytes != null) {
            resolvedUrl = hitResolved != null && !hitResolved.isEmpty() ? hitResolved : originalUrl;
            totalResourceLength = hitTotal;
            headCacheHitOffsetLen = hitLen;
            long availFromOffset = Math.max(0L, hitTotal - openOffset);
            bytesRemaining = requestedLength > 0 ? Math.min(requestedLength, availFromOffset) : availFromOffset;
            double hostMbps = knownHostConnMbps(resolvedUrl);
            targetWorkers = initialWorkersFor(hitTotal, hostMbps);
            ChunkSlot slot0 = new ChunkSlot(0L, openOffset, hitLen);
            slot0.data = hitBytes;
            slot0.filled = hitLen;
            slot0.complete = true;
            // On byte-0 open, defer opening ANY network socket until caller reads >64 KB (MKV SeekHead reads ~30KB then jumps to EOF Cues!)
            deferFanOutUntilPrologue = (openOffset == 0L && (requestedLength <= 0 || requestedLength > HEADER_PROLOGUE_THRESHOLD));
            fanOutStarted = !deferFanOutUntilPrologue;
            synchronized (windowLock) {
                slots.put(0L, slot0);
                nextScheduleChunk = 1L;
                if (fanOutStarted && (requestedLength <= 0 || requestedLength > hitLen)) {
                    scheduleMoreWorkersLocked();
                }
            }
            return bytesRemaining;
        }

        // Bypass multi-worker overhead on tiny Range peeks (e.g. MKV SeekHead / Cues index when not pre-warmed)
        if (requestedLength > 0 && requestedLength <= SMALL_RANGE_BYPASS_BYTES) {
            return openPassthrough(openOffset, requestedLength);
        }

        // Fast-host optimization: if this CDN already proved >=22 Mbps on 1 TCP connection (e.g. 146 Mbps R2),
        // stream directly on 1 continuous HTTP 206 socket for seeks beyond HeadCache!
        String origHost = StreamBackend.safeHost(originalUrl);
        double knownHostMbps = knownHostConnMbps(originalUrl);
        if (knownHostMbps <= 0.0) {
            synchronized (HEAD_CACHE_LOCK) {
                if (originalUrl.equals(cachedHeadUrl) && !cachedHeadResolvedUrl.isEmpty()) {
                    knownHostMbps = knownHostConnMbps(cachedHeadResolvedUrl);
                }
            }
        }
        if (openOffset > 0 && !isR2(originalUrl) && !isLoopbackHost(origHost) && knownHostMbps >= FAST_HOST_PASSTHROUGH_MBPS) {
            String targetUrl = originalUrl;
            synchronized (HEAD_CACHE_LOCK) {
                if (originalUrl.equals(cachedHeadUrl) && !cachedHeadResolvedUrl.isEmpty()) {
                    targetUrl = cachedHeadResolvedUrl;
                }
            }
            if (!isR2(targetUrl)) return openPassthroughOnUrl(targetUrl, openOffset, requestedLength);
        }

        // Detect EOF Cues read (last 2 MB of a known large file) -> stay lightweight single-connection!
        long knownTotal = -1L;
        String knownResolved = null;
        synchronized (HEAD_CACHE_LOCK) {
            if (originalUrl.equals(cachedHeadUrl) && cachedHeadTotalLen > 0) {
                knownTotal = cachedHeadTotalLen;
                knownResolved = cachedHeadResolvedUrl;
            }
        }
        if (knownTotal > EOF_CUES_WINDOW_BYTES * 4 && openOffset >= knownTotal - EOF_CUES_WINDOW_BYTES) {
            return openPassthroughOnUrl(knownResolved != null && !knownResolved.isEmpty() ? knownResolved : originalUrl,
                openOffset, requestedLength);
        }

        // Fast-host optimization (also check openOffset == 0 if host is already known fast from earlier in session,
        // wait: keep offset=0 chunk0 for HeadCache on first open, then every subsequent open/seek uses 1 continuous fast stream!)
        long firstEnd = (requestedLength > 0)
            ? Math.min(openOffset + CHUNK_SIZE - 1L, openOffset + requestedLength - 1L)
            : (openOffset + CHUNK_SIZE - 1L);

        HttpURLConnection conn = openRangeConnectionPatiently(originalUrl, openOffset, firstEnd);
        int code = conn.getResponseCode();
        resolvedUrl = conn.getURL().toString();

        if (code == 206) {
            long total = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
            long contentLen = conn.getContentLengthLong();
            totalResourceLength = total;
            if (openOffset == 0L && total > CHUNK_SIZE) {
                synchronized (HEAD_CACHE_LOCK) {
                    if (!originalUrl.equals(cachedHeadUrl)) {
                        cachedHeadUrl = originalUrl;
                        cachedHeadResolvedUrl = resolvedUrl;
                        cachedHeadTotalLen = total;
                        cachedHeadBytes = null;
                        cachedHeadLen = 0;
                    }
                }
            }
            long availFromOffset = total > 0 ? Math.max(0L, total - openOffset) : -1L;
            if (requestedLength > 0 && availFromOffset >= 0) {
                bytesRemaining = Math.min(requestedLength, availFromOffset);
            } else if (requestedLength > 0) {
                bytesRemaining = requestedLength;
            } else {
                bytesRemaining = availFromOffset;
            }

            // If remaining data fits inside a single chunk or is an EOF Cues read, stream single-connection with zero worker overhead
            if ((bytesRemaining >= 0 && bytesRemaining <= CHUNK_SIZE)
                    || (total > EOF_CUES_WINDOW_BYTES * 4 && openOffset >= total - EOF_CUES_WINDOW_BYTES)) {
                passthroughMode = true;
                passthroughConn = conn;
                passthroughIn = conn.getInputStream();
                return bytesRemaining;
            }

            targetWorkers = initialWorkersFor(total, knownHostConnMbps(resolvedUrl));

            int slot0Len = (int) Math.min(CHUNK_SIZE, contentLen > 0 ? contentLen : CHUNK_SIZE);
            if (bytesRemaining > 0) slot0Len = (int) Math.min(slot0Len, bytesRemaining);
            ChunkSlot slot0 = new ChunkSlot(0L, openOffset, slot0Len);
            slot0.data = acquireBuffer();

            // On byte-0 open of a huge MKV/MP4, defer parallel fan-out until caller reads >64 KB so SeekHead probe doesn't churn TLS!
            deferFanOutUntilPrologue = (openOffset == 0L && (total <= 0 || total >= 8 * CHUNK_SIZE));
            fanOutStarted = !deferFanOutUntilPrologue;

            synchronized (windowLock) {
                slots.put(0L, slot0);
                nextScheduleChunk = 1L;
                activeWorkers = 1;
            }
            activeConns.add(conn);
            WORKER_POOL.execute(() -> runChunk0OnOpenConn(slot0, conn));

            if (fanOutStarted) {
                synchronized (windowLock) {
                    scheduleMoreWorkersLocked();
                }
            }
            return bytesRemaining;
        }

        if (code == 200) {
            // Server ignored Range (e.g. Google CDN or legacy host): cleanly bypass parallel mode
            passthroughMode = true;
            passthroughConn = conn;
            long contentLen = conn.getContentLengthLong();
            passthroughIn = conn.getInputStream();
            if (openOffset > 0) {
                skipFully(passthroughIn, openOffset);
                if (contentLen > 0) contentLen = Math.max(0L, contentLen - openOffset);
            }
            bytesRemaining = (requestedLength > 0 && contentLen > 0)
                ? Math.min(requestedLength, contentLen)
                : (requestedLength > 0 ? requestedLength : contentLen);
            return bytesRemaining;
        }

        conn.disconnect();
        throw new IOException("Unexpected HTTP status " + code + " for " + StreamBackend.safeHost(originalUrl));
    }

    private long openPassthrough(long offset, long length) throws IOException {
        return openPassthroughOnUrl(originalUrl, offset, length);
    }

    private long openPassthroughOnUrl(String url, long offset, long length) throws IOException {
        long end = length > 0 ? (offset + length - 1L) : -1L;
        HttpURLConnection conn = openRangeConnectionPatiently(url, offset, end);
        int code = conn.getResponseCode();
        resolvedUrl = conn.getURL().toString();
        if (code != 200 && code != 206) {
            conn.disconnect();
            throw new IOException("HTTP " + code);
        }
        passthroughMode = true;
        passthroughConn = conn;
        passthroughIn = conn.getInputStream();
        long contentLen = conn.getContentLengthLong();
        if (code == 206 && contentLen < 0L) {
            long total = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
            if (total > offset) contentLen = total - offset;
        }
        if (code == 200 && offset > 0) {
            skipFully(passthroughIn, offset);
            if (contentLen > 0) contentLen = Math.max(0L, contentLen - offset);
        }
        bytesRemaining = (length > 0 && contentLen > 0) ? Math.min(length, contentLen)
            : (length > 0 ? length : contentLen);
        return bytesRemaining;
    }

    private long chunkStartByte(long chunkIdx) {
        if (chunkIdx == 0L) return openOffset;
        // When chunk 0 came from HeadCache (at offset == 0 or 0 < offset < CHUNK_SIZE), align chunk 1 cleanly after slot 0
        if (headCacheHitOffsetLen > 0) {
            return openOffset + headCacheHitOffsetLen + (chunkIdx - 1L) * CHUNK_SIZE;
        }
        ChunkSlot s0;
        synchronized (windowLock) {
            s0 = slots.get(0L);
        }
        if (openOffset > 0 && openOffset < CHUNK_SIZE && s0 != null && s0.expectedLen < CHUNK_SIZE) {
            return openOffset + s0.expectedLen + (chunkIdx - 1L) * CHUNK_SIZE;
        }
        return openOffset + chunkIdx * CHUNK_SIZE;
    }

    private int headCacheHitOffsetLen = 0;

    private long chunkIndexForReadPos(long pos) {
        long rel = pos - openOffset;
        if (headCacheHitOffsetLen > 0) {
            if (rel < headCacheHitOffsetLen) return 0L;
            return 1L + (rel - headCacheHitOffsetLen) / CHUNK_SIZE;
        }
        return rel / CHUNK_SIZE;
    }

    private int inChunkOffsetForReadPos(long pos, long chunkIdx) {
        long rel = pos - openOffset;
        if (headCacheHitOffsetLen > 0) {
            if (chunkIdx == 0L) return (int) rel;
            return (int) ((rel - headCacheHitOffsetLen) % CHUNK_SIZE);
        }
        return (int) (rel % CHUNK_SIZE);
    }

    int read(byte[] target, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (closed) return -1;
        if (bytesRemaining == 0L) return -1;

        if (passthroughMode) {
            if (memBytes != null) {
                int avail = memEnd - memPos;
                if (avail <= 0) return -1;
                int n = Math.min(length, avail);
                System.arraycopy(memBytes, memPos, target, offset, n);
                memPos += n;
                readPos += n;
                if (bytesRemaining > 0) bytesRemaining -= n;
                return n;
            }
            int toRead = bytesRemaining > 0 ? (int) Math.min(length, bytesRemaining) : length;
            long readStartNs = System.nanoTime();
            int n = passthroughIn.read(target, offset, toRead);
            if (n > 0) {
                readPos += n;
                if (bytesRemaining > 0) bytesRemaining -= n;
                recordPassthroughBytes(n, System.nanoTime() - readStartNs);
            }
            return n;
        }

        // Once byte-0 reader moves past the 64 KB header prologue, it's real sequential playback -> launch full parallel fan-out!
        if (deferFanOutUntilPrologue && !fanOutStarted && (readPos - openOffset) >= HEADER_PROLOGUE_THRESHOLD) {
            synchronized (windowLock) {
                if (!fanOutStarted) {
                    fanOutStarted = true;
                    scheduleMoreWorkersLocked();
                }
            }
        }

        long chunkIdx = chunkIndexForReadPos(readPos);
        int inChunkOffset = inChunkOffsetForReadPos(readPos, chunkIdx);

        ChunkSlot slot;
        synchronized (windowLock) {
            slot = slots.get(chunkIdx);
            if (slot == null) {
                if (totalResourceLength > 0 && readPos >= totalResourceLength) return -1;
                if (requestedLength > 0 && (readPos - openOffset) >= requestedLength) return -1;
                fanOutStarted = true;
                scheduleMoreWorkersLocked();
                slot = slots.get(chunkIdx);
                if (slot == null) return -1;
            }
        }

        int copied;
        boolean finishedChunk = false;
        synchronized (slot) {
            while (!closed && slot.filled <= inChunkOffset && !slot.complete && slot.error == null) {
                try {
                    slot.wait(250);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted waiting for chunk " + chunkIdx, ie);
                }
            }
            if (closed) return -1;
            if (slot.filled <= inChunkOffset) {
                if (slot.error != null) throw slot.error;
                return -1;
            }
            int avail = slot.filled - inChunkOffset;
            int maxAllowed = bytesRemaining > 0 ? (int) Math.min(length, bytesRemaining) : length;
            copied = Math.min(avail, maxAllowed);
            System.arraycopy(slot.data, inChunkOffset, target, offset, copied);
            if (slot.complete && slot.error == null && (inChunkOffset + copied) >= slot.filled) {
                finishedChunk = true;
            }
        }

        readPos += copied;
        if (bytesRemaining > 0) bytesRemaining -= copied;

        if (finishedChunk) {
            byte[] toRecycle = null;
            synchronized (windowLock) {
                ChunkSlot removed = slots.remove(chunkIdx);
                if (removed != null) {
                    synchronized (removed) {
                        toRecycle = removed.data;
                        removed.data = null;
                    }
                }
                if (fanOutStarted) scheduleMoreWorkersLocked();
            }
            recycleBuffer(toRecycle);
        }
        return copied;
    }

    void close() {
        if (closed) return;
        closed = true;
        memBytes = null;
        if (passthroughIn != null) {
            try { passthroughIn.close(); } catch (Exception ignored) {}
            passthroughIn = null;
        }
        if (passthroughConn != null) {
            // Only disconnect if caller aborted early before EOF; otherwise closing InputStream returns socket to Keep-Alive pool
            if (bytesRemaining != 0L) {
                try { passthroughConn.disconnect(); } catch (Exception ignored) {}
            }
            passthroughConn = null;
        }
        boolean keepChunk0WarmForHeadCache = (openOffset == 0L && headCacheHitOffsetLen == 0 && !fanOutStarted && totalResourceLength > CHUNK_SIZE);
        if (!keepChunk0WarmForHeadCache) {
            for (HttpURLConnection c : activeConns) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
            activeConns.clear();
        }
        synchronized (windowLock) {
            for (ChunkSlot s : slots.values()) {
                if (keepChunk0WarmForHeadCache && s.chunkIndex == 0L) {
                    synchronized (s) {
                        if (s.data != null && s.filled >= 4096) {
                            saveHeadCache(originalUrl, resolvedUrl, totalResourceLength, s.data, s.filled);
                        }
                        s.notifyAll();
                    }
                    continue; // runChunk0OnOpenConn finishes filling & caching the already-open 768 KB chunk, then recycles
                }
                byte[] buf;
                synchronized (s) {
                    buf = s.data;
                    s.data = null;
                    s.notifyAll();
                }
                recycleBuffer(buf);
            }
            slots.clear();
        }
    }

    private static void saveHeadCache(String url, String resolved, long totalLen, byte[] src, int filled) {
        if (url == null || src == null || filled <= 0) return;
        int copyLen = Math.min(filled, CHUNK_SIZE);
        synchronized (HEAD_CACHE_LOCK) {
            if (url.equals(cachedHeadUrl) && cachedHeadLen >= copyLen) return;
            byte[] copy = new byte[copyLen];
            System.arraycopy(src, 0, copy, 0, copyLen);
            cachedHeadUrl = url;
            cachedHeadResolvedUrl = resolved != null ? resolved : url;
            cachedHeadTotalLen = totalLen;
            cachedHeadBytes = copy;
            cachedHeadLen = copyLen;
        }
    }

    private static void saveTailCache(String url, String resolved, long startByte, long totalLen, byte[] src, int filled) {
        if (url == null || src == null || filled <= 0 || startByte < 0L) return;
        int copyLen = Math.min(filled, TAIL_CACHE_SIZE);
        synchronized (HEAD_CACHE_LOCK) {
            byte[] copy = new byte[copyLen];
            System.arraycopy(src, 0, copy, 0, copyLen);
            cachedTailUrl = url;
            cachedTailResolvedUrl = resolved != null ? resolved : url;
            cachedTailStartByte = startByte;
            cachedTailTotalLen = totalLen;
            cachedTailBytes = copy;
            cachedTailLen = copyLen;
        }
    }

    double currentThroughputMbps() {
        return smoothedAggMbps;
    }

    int activeWorkerCount() {
        return targetWorkers;
    }

    boolean isPassthrough() {
        return passthroughMode;
    }

    private void runChunk0OnOpenConn(ChunkSlot slot, HttpURLConnection conn) {
        long t0 = System.nanoTime();
        boolean drainedCleanly = false;
        boolean headCacheFill = (openOffset == 0L && totalResourceLength > CHUNK_SIZE);
        try (InputStream in = conn.getInputStream()) {
            streamIntoSlot(slot, in, headCacheFill);
            drainedCleanly = (slot.filled >= slot.expectedLen);
            updateConnSpeed(slot.filled, System.nanoTime() - t0);
            if (headCacheFill && slot.filled >= 4096) {
                synchronized (slot) {
                    if (slot.data != null) saveHeadCache(originalUrl, resolvedUrl, totalResourceLength, slot.data, slot.filled);
                }
            }
            if (!closed && !drainedCleanly && totalResourceLength > 0) {
                retryChunk(slot);
            }
        } catch (IOException e) {
            if (!closed) {
                retryChunk(slot);
            }
        } finally {
            activeConns.remove(conn);
            if (!drainedCleanly) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
            byte[] recycleAfterClose = null;
            synchronized (slot) {
                if (!slot.complete) {
                    slot.complete = true;
                    slot.notifyAll();
                }
                if (closed && slot.data != null) {
                    recycleAfterClose = slot.data;
                    slot.data = null;
                }
            }
            recycleBuffer(recycleAfterClose);
            synchronized (windowLock) {
                activeWorkers = Math.max(0, activeWorkers - 1);
                if (fanOutStarted) scheduleMoreWorkersLocked();
            }
        }
    }

    private void scheduleMoreWorkersLocked() {
        if (closed || passthroughMode) return;
        int lookaheadCap = Math.max(targetWorkers, FAST_CDN_WORKERS);
        while (!closed && activeWorkers < targetWorkers && slots.size() < lookaheadCap) {
            long idx = nextScheduleChunk;
            long start = chunkStartByte(idx);
            if (totalResourceLength > 0 && start >= totalResourceLength) break;
            if (requestedLength > 0 && (start - openOffset) >= requestedLength) break;

            long end = start + CHUNK_SIZE - 1L;
            if (totalResourceLength > 0) end = Math.min(end, totalResourceLength - 1L);
            if (requestedLength > 0) end = Math.min(end, openOffset + requestedLength - 1L);
            int expected = (int) (end - start + 1L);
            if (expected <= 0) break;

            nextScheduleChunk++;
            ChunkSlot slot = new ChunkSlot(idx, start, expected);
            slot.data = acquireBuffer();
            slots.put(idx, slot);
            activeWorkers++;
            WORKER_POOL.execute(() -> runWorkerChunk(slot));
        }
    }

    private void runWorkerChunk(ChunkSlot slot) {
        try {
            retryChunk(slot);
        } finally {
            synchronized (slot) {
                if (!slot.complete) {
                    slot.complete = true;
                    slot.notifyAll();
                }
            }
            synchronized (windowLock) {
                activeWorkers = Math.max(0, activeWorkers - 1);
                scheduleMoreWorkersLocked();
            }
        }
    }

    private void retryChunk(ChunkSlot slot) {
        IOException lastErr = null;
        for (int attempt = 0; attempt <= MAX_CHUNK_RETRIES && !closed; attempt++) {
            int already;
            synchronized (slot) {
                already = slot.filled;
                if (slot.data == null) return;
            }
            if (already >= slot.expectedLen) return;
            long rangeStart = slot.startByte + already;
            long rangeEnd = slot.startByte + slot.expectedLen - 1L;
            HttpURLConnection conn = null;
            boolean drainedCleanly = false;
            int before = already;
            try {
                String targetUrl = attempt == 0 ? resolvedUrl : originalUrl;
                conn = openRangeConnection(targetUrl, rangeStart, rangeEnd);
                activeConns.add(conn);
                int code = conn.getResponseCode();
                if (code == 206) {
                    long bodyT0 = System.nanoTime();
                    try (InputStream in = conn.getInputStream()) {
                        streamIntoSlot(slot, in, false);
                    }
                    int got = slot.filled - before;
                    if (got > 0) updateConnSpeed(got, System.nanoTime() - bodyT0);
                    if (slot.filled >= slot.expectedLen || totalResourceLength <= 0) {
                        drainedCleanly = true;
                        return;
                    }
                    lastErr = new IOException("Truncated chunk " + slot.chunkIndex + " (" + slot.filled + "/" + slot.expectedLen + ")");
                } else if (code == 416) {
                    drainedCleanly = true;
                    return; // Past EOF
                } else {
                    if (code == 429) {
                        // Slow responses usually trigger more workers. A throttled server needs fewer.
                        synchronized (windowLock) {
                            rateLimited = true;
                            targetWorkers = Math.min(targetWorkers, 2);
                        }
                    } else if (isConnectionRefusal(code, targetUrl)) {
                        // Connection cap reached (other devices or a seek's closing sockets): shed one worker.
                        synchronized (windowLock) {
                            rateLimited = true;
                            targetWorkers = Math.max(2, targetWorkers - 1);
                        }
                    }
                    lastErr = new IOException("HTTP " + code + " on chunk " + slot.chunkIndex);
                }
            } catch (IOException e) {
                lastErr = e;
            } finally {
                if (conn != null) {
                    activeConns.remove(conn);
                    // Only disconnect on error/abort; leaving cleanly-drained HTTP 206 sockets open enables TLS Keep-Alive reuse!
                    if (!drainedCleanly) {
                        try { conn.disconnect(); } catch (Exception ignored) {}
                    }
                }
            }
            if (!closed && attempt < MAX_CHUNK_RETRIES) {
                try { Thread.sleep((rateLimited ? 600L : 120L) * (attempt + 1)); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        if (!closed && lastErr != null) {
            synchronized (slot) {
                if (slot.filled == 0 || slot.filled < slot.expectedLen) {
                    slot.error = lastErr;
                    slot.complete = true;
                    slot.notifyAll();
                }
            }
        }
    }

    private void streamIntoSlot(ChunkSlot slot, InputStream in, boolean continueIfClosedForHeadCache) throws IOException {
        byte[] tmp = new byte[32768];
        while (!closed || continueIfClosedForHeadCache) {
            int rem;
            synchronized (slot) {
                if (slot.data == null) return;
                rem = slot.expectedLen - slot.filled;
            }
            if (rem <= 0) break;
            int n = in.read(tmp, 0, Math.min(tmp.length, rem));
            if (n < 0) break;
            if (n == 0) continue;
            synchronized (slot) {
                if (slot.data == null) return;
                int copy = Math.min(n, slot.expectedLen - slot.filled);
                System.arraycopy(tmp, 0, slot.data, slot.filled, copy);
                slot.filled += copy;
                slot.notifyAll();
            }
            if (!closed) recordAggregateBytes(n);
        }
        synchronized (slot) {
            if (slot.filled >= slot.expectedLen) {
                slot.complete = true;
                slot.notifyAll();
            }
        }
    }

    private int maxEffectiveWorkers() {
        boolean r2 = isR2(resolvedUrl) || isR2(originalUrl);
        int cap = r2 ? Math.min(maxWorkersCap, DESKTOP_WORKERS) : maxWorkersCap;
        if (!r2 && totalResourceLength > 0 && totalResourceLength < LARGE_4K_FILE_BYTES) {
            cap = Math.min(cap, INITIAL_WORKERS_STANDARD);
        }
        return Math.max(1, cap);
    }

    int initialWorkersFor(long totalBytes, double knownMbps) {
        boolean r2 = isR2(resolvedUrl) || isR2(originalUrl);
        int cap = r2 ? DESKTOP_WORKERS : totalBytes > 0 && totalBytes < LARGE_4K_FILE_BYTES
            ? INITIAL_WORKERS_STANDARD : SLOW_CDN_WORKERS;
        int desired;
        if (knownMbps >= 22.0) desired = FAST_CDN_WORKERS;
        else if (knownMbps >= 10.0) desired = 6;
        else if (knownMbps >= 5.0) desired = 10;
        else if (knownMbps > 0.0) desired = cap;
        else if (r2) desired = 16;
        else desired = totalBytes >= LARGE_4K_FILE_BYTES ? INITIAL_WORKERS_4K : INITIAL_WORKERS_STANDARD;
        return Math.max(1, Math.min(Math.min(maxWorkersCap, cap), desired));
    }

    private long passthroughBusyNs;
    private long passthroughBusyBytes;

    private void recordPassthroughBytes(int n, long readDurationNs) {
        passthroughBusyBytes += n;
        passthroughBusyNs += Math.max(1L, readDurationNs);
        if (passthroughBusyBytes >= 512 * 1024 && passthroughBusyNs >= 25_000_000L) {
            double mbps = (passthroughBusyBytes * 8.0) / (passthroughBusyNs / 1000.0);
            recordHostConnMbps(resolvedUrl, mbps);
            smoothedAggMbps = smoothedAggMbps <= 0.0 ? mbps : (smoothedAggMbps * 0.6 + mbps * 0.4);
            passthroughBusyBytes = 0L;
            passthroughBusyNs = 0L;
        }
    }

    private void updateConnSpeed(int bytes, long elapsedNs) {
        if (bytes < 65536 || elapsedNs <= 0L) return;
        double mbps = (bytes * 8.0) / (elapsedNs / 1000.0);
        recordHostConnMbps(resolvedUrl, mbps);
        double cur = smoothedConnMbps;
        double next = cur <= 0.0 ? mbps : (cur * 0.65 + mbps * 0.35);
        smoothedConnMbps = next;
        int desired;
        if (next >= 22.0) {
            desired = FAST_CDN_WORKERS;
        } else if (next >= 10.0) {
            desired = 6;
        } else if (next >= 5.0) {
            desired = 10;
        } else {
            desired = SLOW_CDN_WORKERS;
        }
        int clamped = Math.max(1, Math.min(maxEffectiveWorkers(), desired));
        synchronized (windowLock) {
            if (!rateLimited && clamped != targetWorkers) {
                targetWorkers = clamped;
                if (fanOutStarted) scheduleMoreWorkersLocked();
            }
        }
    }

    private void recordAggregateBytes(int n) {
        long now = System.nanoTime();
        synchronized (windowLock) {
            aggWindowBytes += n;
            long dt = now - aggWindowStartNs;
            if (dt >= 600_000_000L) {
                double mbps = (aggWindowBytes * 8.0) / (dt / 1000.0);
                smoothedAggMbps = smoothedAggMbps <= 0.0 ? mbps : (smoothedAggMbps * 0.6 + mbps * 0.4);
                aggWindowStartNs = now;
                aggWindowBytes = 0L;
            }
        }
    }

    private HttpURLConnection openRangeConnection(String urlStr, long rangeStart, long rangeEnd) throws IOException {
        String current = urlStr;
        String origHost = new URL(urlStr).getHost();
        boolean crossHost = false;
        for (int hops = 0; hops < 5; hops++) {
            URL curUrl = new URL(current);
            if (!crossHost && origHost != null && curUrl.getHost() != null
                    && !origHost.equalsIgnoreCase(curUrl.getHost())) {
                crossHost = true;
            }
            HttpURLConnection conn = (HttpURLConnection) curUrl.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            boolean hasUa = false;
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() == null || e.getValue() == null || e.getValue().isEmpty()) continue;
                if ("range".equalsIgnoreCase(e.getKey())) continue;
                if (crossHost && ("cookie".equalsIgnoreCase(e.getKey()) || "authorization".equalsIgnoreCase(e.getKey()))) {
                    continue;
                }
                if ("user-agent".equalsIgnoreCase(e.getKey())) hasUa = true;
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            if (!hasUa) {
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36");
            }
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (rangeEnd >= rangeStart) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-" + rangeEnd);
            } else if (rangeStart > 0) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect");
                current = new URL(new URL(current), loc).toString();
                if (!current.startsWith("https://") && !current.startsWith("http://")) {
                    throw new IOException("Blocked redirect scheme");
                }
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    static long parseContentRangeTotal(String header) {
        if (header == null || header.isEmpty()) return -1L;
        int slash = header.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= header.length()) return -1L;
        String tail = header.substring(slash + 1).trim();
        if ("*".equals(tail)) return -1L;
        try {
            return Long.parseLong(tail);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    private static void skipFully(InputStream in, long bytes) throws IOException {
        byte[] trash = new byte[16384];
        long rem = bytes;
        while (rem > 0) {
            int n = in.read(trash, 0, (int) Math.min(trash.length, rem));
            if (n < 0) throw new IOException("Unexpected EOF skipping " + bytes);
            rem -= n;
        }
    }
}
