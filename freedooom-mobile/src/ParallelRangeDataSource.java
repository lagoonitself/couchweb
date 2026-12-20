package com.freedooom.tv;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Media3 DataSource wrapper over ParallelRangeFetcher.
 * Accelerates HTTP-206 direct 4K MKV/MP4 streams via adaptive multi-connection chunk prefetching,
 * while transparently delegating HLS/DASH/subtitles/tiny seeks/non-Range hosts to the fallback DataSource.
 */
final class ParallelRangeDataSource extends BaseDataSource {
    interface SpeedObserver {
        void onSample(double mbps, int workers, boolean parallel);
    }

    static final class Factory implements DataSource.Factory {
        private final DataSource.Factory fallbackFactory;
        private final Map<String, String> defaultHeaders;
        private final int maxWorkers;
        private final SpeedObserver observer;

        Factory(DataSource.Factory fallbackFactory, Map<String, String> defaultHeaders,
                int maxWorkers, SpeedObserver observer) {
            this.fallbackFactory = fallbackFactory;
            this.defaultHeaders = defaultHeaders != null
                ? new LinkedHashMap<>(defaultHeaders) : Collections.emptyMap();
            this.maxWorkers = maxWorkers;
            this.observer = observer;
        }

        @Override public DataSource createDataSource() {
            return new ParallelRangeDataSource(
                fallbackFactory.createDataSource(), defaultHeaders, maxWorkers, observer);
        }
    }

    private final DataSource fallback;
    private final Map<String, String> defaultHeaders;
    private final int maxWorkers;
    private final SpeedObserver observer;

    private ParallelRangeFetcher fetcher;
    private boolean usingFallback;
    /** transferStarted() ran, so close() owes exactly one transferEnded(). */
    private boolean transferOpen;
    private Uri currentUri;
    private long lastReportNs;
    private long fallbackWindowBytes;
    private long fallbackWindowNs;

    private ParallelRangeDataSource(DataSource fallback, Map<String, String> defaultHeaders,
                                    int maxWorkers, SpeedObserver observer) {
        super(true);
        this.fallback = fallback;
        this.defaultHeaders = defaultHeaders;
        this.maxWorkers = maxWorkers;
        this.observer = observer;
    }

    @Override public long open(DataSpec dataSpec) throws IOException {
        currentUri = dataSpec.uri;
        String url = currentUri != null ? currentUri.toString() : "";
        long reqLen = dataSpec.length == C.LENGTH_UNSET ? -1L : dataSpec.length;
        if (!ParallelRangeFetcher.shouldAccelerateUrl(url, reqLen)) {
            usingFallback = true;
            fallbackWindowBytes = 0L;
            fallbackWindowNs = 0L;
            lastReportNs = System.nanoTime();
            return fallback.open(dataSpec);
        }
        usingFallback = false;
        transferInitializing(dataSpec);
        Map<String, String> mergedHeaders = new LinkedHashMap<>(defaultHeaders);
        if (dataSpec.httpRequestHeaders != null && !dataSpec.httpRequestHeaders.isEmpty()) {
            mergedHeaders.putAll(dataSpec.httpRequestHeaders);
        }
        fetcher = new ParallelRangeFetcher(url, mergedHeaders, dataSpec.position, reqLen, maxWorkers);
        long len;
        try {
            len = fetcher.open();
        } catch (IOException | RuntimeException e) {
            // Close here and let the real error reach the player, which retries
            // IOExceptions. close() must not report a transfer that never started.
            android.util.Log.w("Freedooom", "Range open failed at " + dataSpec.position + " ("
                + StreamBackend.safeHost(url) + "): " + e);
            ParallelRangeFetcher failed = fetcher;
            fetcher = null;
            try { failed.close(); } catch (Exception ignored) {}
            throw e;
        }
        transferStarted(dataSpec);
        transferOpen = true;
        lastReportNs = System.nanoTime();
        return len < 0L ? C.LENGTH_UNSET : len;
    }

    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
        if (usingFallback) {
            long t0 = System.nanoTime();
            int n = fallback.read(buffer, offset, length);
            if (n > 0 && observer != null) {
                fallbackWindowBytes += n;
                fallbackWindowNs += Math.max(1L, System.nanoTime() - t0);
                long now = System.nanoTime();
                if (now - lastReportNs >= 1_500_000_000L && fallbackWindowBytes >= 65536) {
                    double mbps = (fallbackWindowBytes * 8.0) / (fallbackWindowNs / 1000.0);
                    observer.onSample(mbps, 1, false);
                    lastReportNs = now;
                    fallbackWindowBytes = 0L;
                    fallbackWindowNs = 0L;
                }
            }
            return n;
        }
        if (fetcher == null) return C.RESULT_END_OF_INPUT;
        int n = fetcher.read(buffer, offset, length);
        if (n < 0) return C.RESULT_END_OF_INPUT;
        if (n > 0) {
            bytesTransferred(n);
            if (observer != null) {
                long now = System.nanoTime();
                if (now - lastReportNs >= 1_500_000_000L) {
                    lastReportNs = now;
                    observer.onSample(fetcher.currentThroughputMbps(), fetcher.activeWorkerCount(), !fetcher.isPassthrough());
                }
            }
        }
        return n;
    }

    @Override public Uri getUri() {
        return usingFallback ? fallback.getUri() : currentUri;
    }

    @Override public void close() throws IOException {
        currentUri = null;
        if (usingFallback) {
            usingFallback = false;
            fallback.close();
            return;
        }
        ParallelRangeFetcher current = fetcher;
        fetcher = null;
        try {
            if (current != null) current.close();
        } finally {
            if (transferOpen) {
                transferOpen = false;
                transferEnded();
            }
        }
    }
}
